"""Phase 6: Periodic rolling evaluator and Prometheus exporter."""

from __future__ import annotations

import math
import sqlite3
import threading
import time
from pathlib import Path
from typing import Callable

from prometheus_client import CollectorRegistry, Gauge, start_http_server

from telemetry.anchors import (
    APP_ANCHOR_SPECS,
    GLOBAL_ANCHOR_SPECS,
    refresh_app_anchors,
)
from telemetry.db import init_db
from telemetry.metrics import FatigueEvaluation, evaluate_once

__all__ = ["FatigueEvaluation", "FatigueEvaluator", "evaluate_once", "refresh_app_anchors"]


class FatigueEvaluator:
    """Periodic rolling evaluator exporting each peer-reviewed raw metric to Prometheus."""

    def __init__(
        self,
        db_path: str | Path,
        eval_interval_s: float = 60.0,
        window_s: float = 900.0,
        prometheus_port: int = 9105,
        prometheus_host: str = "127.0.0.1",
        registry: CollectorRegistry | None = None,
        observability: object | None = None,
        on_confirm_needed: Callable[[], object] | None = None,
    ) -> None:
        self.db_path = Path(db_path)
        self.eval_interval_s = eval_interval_s
        self.window_s = window_s
        self.prometheus_port = prometheus_port
        self.prometheus_host = prometheus_host
        self.obs = observability
        self.on_confirm_needed = on_confirm_needed

        reg = registry if registry is not None else CollectorRegistry()
        self.registry = reg

        # Peer-reviewed raw window metrics (each as its own Prometheus entity)
        self.g_key_hold_ms = Gauge(
            "telemetry_key_hold_ms",
            "Median keystroke hold time in ms (de Jong et al. 2020; Pimenta et al. 2013)",
            registry=reg,
        )
        self.g_key_flight_ms = Gauge(
            "telemetry_key_flight_ms",
            "Median inter-key flight interval in ms (de Jong et al. 2020; Althoff et al. 2017)",
            registry=reg,
        )
        self.g_backspace_rate = Gauge(
            "telemetry_backspace_rate",
            "Error-correction backspace ratio 0-1 (de Jong et al. 2020)",
            registry=reg,
        )
        self.g_key_pause_rate = Gauge(
            "telemetry_key_pause_rate",
            "Fraction of keystrokes preceded by a >2s typing pause",
            registry=reg,
        )
        self.g_mouse_vel_raw = Gauge(
            "telemetry_mouse_velocity_px_per_sec",
            "Median cursor velocity in px/s (Pimenta et al. 2013; Thorpe et al. 2021)",
            registry=reg,
        )
        self.g_mouse_accel_raw = Gauge(
            "telemetry_mouse_acceleration_px_per_sec2",
            "Median cursor acceleration magnitude in px/s^2 (Pimenta et al. 2013)",
            registry=reg,
        )
        self.g_mouse_clicks = Gauge(
            "telemetry_mouse_clicks_per_min",
            "Mouse clicks per minute in the rolling window",
            registry=reg,
        )
        self.g_mouse_click_lat = Gauge(
            "telemetry_mouse_click_latency_ms",
            "Median pre-click dwell/latency in ms (Althoff et al. 2017)",
            registry=reg,
        )
        self.g_focus_duration = Gauge(
            "telemetry_window_focus_duration_seconds",
            "Median active window focus duration in seconds (Mark et al. CHI 2016)",
            registry=reg,
        )
        self.g_window_switches = Gauge(
            "telemetry_window_switches_per_min",
            "Application window switches per minute (Mark et al. CHI 2016)",
            registry=reg,
        )

        # Per-app context gauges (labeled by active app_hash — no hardcoded categories)
        self.g_app_flight = Gauge(
            "telemetry_app_key_flight_ms",
            "Median keystroke flight time (ms) in the dominant active app",
            ["app"],
            registry=reg,
        )
        self.g_app_backspace = Gauge(
            "telemetry_app_backspace_rate",
            "Backspace rate (0-1) in the dominant active app",
            ["app"],
            registry=reg,
        )
        self.g_app_mouse_vel = Gauge(
            "telemetry_app_mouse_velocity_px_per_sec",
            "Median mouse velocity (px/s) in the dominant active app",
            ["app"],
            registry=reg,
        )

        # Permanent personal-best anchor & IQR gauges (all 17 loaded from SQLite)
        self.g_app_anchors: dict[str, Gauge] = {
            col: Gauge(
                f"telemetry_anchor_{col}",
                f"Personal-best anchor for {col} per app",
                ["app"],
                registry=reg,
            )
            for col, *_ in APP_ANCHOR_SPECS
        }
        self.g_app_iqrs: dict[str, Gauge] = {
            col: Gauge(
                f"telemetry_iqr_{col}",
                f"Personal IQR (P75-P25) for {col} per app",
                ["app"],
                registry=reg,
            )
            for col, *_ in APP_ANCHOR_SPECS
        }
        self.g_global_anchors: dict[str, Gauge] = {}
        self.g_global_iqrs: dict[str, Gauge] = {}
        for col, metric_name, *_ in GLOBAL_ANCHOR_SPECS:
            g = Gauge(metric_name, f"Personal-best anchor for {col}", registry=reg)
            g.set(math.nan)
            self.g_global_anchors[col] = g
            iqr_name = metric_name.replace("telemetry_anchor_", "telemetry_iqr_")
            gi = Gauge(iqr_name, f"Personal IQR (P75-P25) for {col}", registry=reg)
            gi.set(math.nan)
            self.g_global_iqrs[col] = gi
        self._last_anchor_refresh_ts: float = 0.0
        self._known_anchor_apps: set[str] = set()
        self.anchor_refresh_interval_s: float = 86400.0
        self.anchor_warmup_check_s: float = 900.0

        # Section 2: Opt-in webcam oculometrics, facial action & rPPG HR
        self.g_cam_valid = Gauge(
            "telemetry_webcam_valid_frame_ratio",
            "Fraction of usable webcam frames (0-1; <0.5 withholds webcam metrics)",
            registry=reg,
        )
        self.g_warmup_progress = Gauge(
            "telemetry_anchor_warmup_progress",
            "Active app progress toward 60-sample anchor unlock (0-1)",
            registry=reg,
        )
        self.g_baseline_days = Gauge(
            "telemetry_baseline_days_collected",
            "Distinct calendar days in fatigue_log (alerts unlock at >= 7 days)",
            registry=reg,
        )
        self.g_perclos = Gauge("telemetry_webcam_perclos", "PERCLOS eyelid closure ratio 0-1", registry=reg)
        self.g_ear_var = Gauge("telemetry_webcam_ear_variance", "Eye Aspect Ratio variance", registry=reg)
        self.g_blink_dur = Gauge("telemetry_webcam_blink_duration_ms", "Median blink duration in ms", registry=reg)
        self.g_blink_rate = Gauge("telemetry_webcam_blink_rate_per_min", "Blink rate (blinks/min)", registry=reg)
        self.g_microsleeps = Gauge("telemetry_webcam_microsleeps", "Behavioral microsleeps (blinks >500ms)", registry=reg)
        self.g_mar = Gauge("telemetry_webcam_mar", "Median Mouth Aspect Ratio (yawning)", registry=reg)
        self.g_lid_tight = Gauge("telemetry_webcam_lid_tightening", "Normalized brow-to-lid ratio (Kong et al. 2020)", registry=reg)
        self.g_pitch_var = Gauge("telemetry_webcam_head_pitch_variance", "Head pitch variance (nodding)", registry=reg)
        self.g_rppg_hr = Gauge("telemetry_webcam_rppg_hr_bpm", "Webcam rPPG mean heart rate in bpm (30s window)", registry=reg)

        self._last_app_hash: str | None = None
        self._stop_event = threading.Event()
        self._thread: threading.Thread | None = None
        self._conn: sqlite3.Connection | None = None

    def _update_gauges(self, ev: FatigueEvaluation) -> None:
        for gauge, val in (
            (self.g_key_hold_ms, ev.key_hold_ms),
            (self.g_key_flight_ms, ev.key_flight_ms),
            (self.g_backspace_rate, ev.backspace_rate),
            (self.g_key_pause_rate, ev.key_pause_rate),
            (self.g_mouse_vel_raw, ev.mouse_velocity_px_per_sec),
            (self.g_mouse_accel_raw, ev.mouse_acceleration_px_per_sec2),
            (self.g_mouse_clicks, ev.mouse_clicks_per_min),
            (self.g_mouse_click_lat, ev.mouse_click_latency_ms),
            (self.g_focus_duration, ev.window_focus_duration_s),
            (self.g_window_switches, ev.window_switches_per_min),
            (self.g_cam_valid, ev.webcam_valid_frame_ratio),
            (self.g_perclos, ev.webcam_perclos),
            (self.g_ear_var, ev.webcam_ear_variance),
            (self.g_blink_dur, ev.webcam_blink_duration_ms),
            (self.g_blink_rate, ev.webcam_blink_rate_per_min),
            (self.g_microsleeps, ev.webcam_microsleeps),
            (self.g_mar, ev.webcam_mar),
            (self.g_lid_tight, ev.webcam_lid_tightening),
            (self.g_pitch_var, ev.webcam_head_pitch_variance),
            (self.g_rppg_hr, ev.webcam_rppg_hr_bpm),
        ):
            gauge.set(val if val is not None else math.nan)

        if self._last_app_hash is not None and self._last_app_hash != ev.dominant_app_hash:
            for gauge in (self.g_app_flight, self.g_app_backspace, self.g_app_mouse_vel):
                gauge.labels(app=self._last_app_hash).set(math.nan)

        if ev.dominant_app_hash is not None:
            for gauge, val in (
                (self.g_app_flight, ev.app_key_flight_ms),
                (self.g_app_backspace, ev.app_backspace_rate),
                (self.g_app_mouse_vel, ev.app_mouse_velocity_px_per_sec),
            ):
                gauge.labels(app=ev.dominant_app_hash).set(val if val is not None else math.nan)
        self._last_app_hash = ev.dominant_app_hash

    def _needs_webcam_confirmation(self, conn: sqlite3.Connection, ev: FatigueEvaluation) -> bool:
        """Return True if passive data shows drift or is missing during active work."""
        if ev.dominant_app_hash is None:
            return False
        # 1. Silent/inconclusive active work (reading/watching without typing or mousing)
        if ev.key_flight_ms is None and ev.mouse_velocity_px_per_sec is None:
            return True
        # 2. Passive drift vs. stored per-app anchor
        row = conn.execute(
            "SELECT key_flight_ms, backspace_rate, mouse_velocity_px_per_sec "
            "FROM app_anchors WHERE app_hash = ?",
            (ev.dominant_app_hash,),
        ).fetchone()
        if row is None:
            return False
        a_flight, a_bs, a_mvel = row
        if a_flight and ev.app_key_flight_ms and ev.app_key_flight_ms > 1.20 * a_flight:
            return True
        if a_bs and ev.app_backspace_rate and ev.app_backspace_rate > 1.50 * a_bs:
            return True
        if a_mvel and ev.app_mouse_velocity_px_per_sec and ev.app_mouse_velocity_px_per_sec < 0.75 * a_mvel:
            return True
        return False

    def run_once(self, now: float | None = None) -> FatigueEvaluation:
        t0 = time.perf_counter()
        conn = self._conn or init_db(self.db_path)
        try:
            ev = evaluate_once(conn, now=now, window_s=self.window_s)
            self._update_gauges(ev)
            days = conn.execute(
                "SELECT COUNT(DISTINCT date(ts, 'unixepoch', 'localtime')) FROM fatigue_log"
            ).fetchone()[0]
            self.g_baseline_days.set(float(days))
            if ev.dominant_app_hash is not None:
                app_n = conn.execute(
                    "SELECT COUNT(*) FROM fatigue_log WHERE app_hash = ?",
                    (ev.dominant_app_hash,),
                ).fetchone()[0]
                self.g_warmup_progress.set(round(min(1.0, app_n / 60.0), 3))
            else:
                self.g_warmup_progress.set(math.nan)
            if self.on_confirm_needed is not None and self._needs_webcam_confirmation(conn, ev):
                self.on_confirm_needed()
            if self.obs is not None:
                self.obs.eval_duration_s.set(round(time.perf_counter() - t0, 6))
                self.obs.last_eval_ts.set(ev.ts)
                self.obs.refresh_system_gauges(self.db_path)
            return ev
        except Exception:
            if self.obs is not None:
                self.obs.errors_total.labels(component="evaluator").inc()
            raise
        finally:
            if self._conn is None:
                conn.close()

    def start(self, start_http: bool = True) -> None:
        self._conn = init_db(self.db_path)
        if start_http:
            start_http_server(
                self.prometheus_port,
                addr=self.prometheus_host,
                registry=self.registry,
            )
        self._stop_event.clear()
        self._thread = threading.Thread(target=self._run, name="fatigue-evaluator", daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        if self._thread is not None:
            self._thread.join(timeout=5.0)
        if self._conn is not None:
            self._conn.close()
            self._conn = None

    def export_stored_anchors(self, conn: sqlite3.Connection) -> None:
        """Load all 17 permanent anchors from SQLite app_anchors into Prometheus gauges."""
        app_cols = [s[0] for s in APP_ANCHOR_SPECS]
        g_cols = [s[0] for s in GLOBAL_ANCHOR_SPECS]
        all_cols = app_cols + g_cols
        rows = conn.execute(
            f"SELECT app_hash, {', '.join(all_cols)} FROM app_anchors"
        ).fetchall()
        for row in rows:
            app_hash = row[0]
            self._known_anchor_apps.add(app_hash)
            values = dict(zip(all_cols, row[1:]))
            if app_hash == "_global":
                for col in g_cols:
                    if values[col] is not None:
                        self.g_global_anchors[col].set(values[col])
            else:
                for col in app_cols:
                    if values[col] is not None:
                        self.g_app_anchors[col].labels(app=app_hash).set(values[col])

        for app_hash, metric, iqr_val in conn.execute(
            "SELECT app_hash, metric, iqr FROM app_iqrs"
        ).fetchall():
            if app_hash == "_global" and metric in self.g_global_iqrs:
                self.g_global_iqrs[metric].set(iqr_val)
            elif metric in self.g_app_iqrs:
                self.g_app_iqrs[metric].labels(app=app_hash).set(iqr_val)

    def _run(self) -> None:
        if self._conn is not None:
            refresh_app_anchors(self._conn)
            self.export_stored_anchors(self._conn)
            self._last_anchor_refresh_ts = time.time()
        self.run_once()
        while not self._stop_event.wait(self.eval_interval_s):
            ev = self.run_once()
            now = time.time()
            needs_warmup = (
                "_global" not in self._known_anchor_apps
                or (
                    ev.dominant_app_hash is not None
                    and ev.dominant_app_hash not in self._known_anchor_apps
                )
            )
            interval = self.anchor_warmup_check_s if needs_warmup else self.anchor_refresh_interval_s
            if self._conn is not None and (now - self._last_anchor_refresh_ts) >= interval:
                refresh_app_anchors(self._conn, now=now)
                self.export_stored_anchors(self._conn)
                self._last_anchor_refresh_ts = now
