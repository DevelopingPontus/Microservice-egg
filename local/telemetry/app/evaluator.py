"""Phase 6: Periodic rolling evaluator and Prometheus exporter."""

from __future__ import annotations

import json
import math
import sqlite3
import threading
import time
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Callable

from prometheus_client import CollectorRegistry, Gauge, start_http_server

from app.anchors import (
    APP_ANCHOR_SPECS,
    GLOBAL_ANCHOR_SPECS,
    refresh_app_anchors,
)
from app.db import init_db
from app.metrics import FatigueEvaluation, evaluate_once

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

        # 90-day personal-best anchor gauges (all 17 loaded from SQLite)
        self.g_app_anchors: dict[str, Gauge] = {
            col: Gauge(
                f"telemetry_anchor_{col}",
                f"Personal-best anchor for {col} per app",
                ["app"],
                registry=reg,
            )
            for col, *_ in APP_ANCHOR_SPECS
        }
        self.g_global_anchors: dict[str, Gauge] = {}
        for col, metric_name, *_ in GLOBAL_ANCHOR_SPECS:
            g = Gauge(metric_name, f"Personal-best anchor for {col}", registry=reg)
            g.set(math.nan)
            self.g_global_anchors[col] = g
        self._last_anchor_refresh_ts: float = 0.0
        self._last_anchor_sample_counts: dict[str, int] = {}
        self.anchor_refresh_interval_s: float = 86400.0
        self.anchor_mature_samples: int = 60
        self.anchor_warmup_step: int = 5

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
            f"SELECT app_hash, sample_count, {', '.join(all_cols)} FROM app_anchors"
        ).fetchall()
        for row in rows:
            app_hash = row[0]
            self._last_anchor_sample_counts[app_hash] = int(row[1])
            values = dict(zip(all_cols, row[2:]))
            if app_hash == "_global":
                for col in g_cols:
                    if values[col] is not None:
                        self.g_global_anchors[col].set(values[col])
            else:
                for col in app_cols:
                    if values[col] is not None:
                        self.g_app_anchors[col].labels(app=app_hash).set(values[col])

    def _should_refresh_anchors(
        self,
        conn: sqlite3.Connection,
        dominant_app_hash: str | None,
        now: float,
    ) -> bool:
        """Refresh every +Y entries while < X samples; once per day once mature."""
        if (now - self._last_anchor_refresh_ts) >= self.anchor_refresh_interval_s:
            return True
        targets = ["_global"] + ([dominant_app_hash] if dominant_app_hash else [])
        for key in targets:
            last_n = self._last_anchor_sample_counts.get(key, 0)
            if last_n >= self.anchor_mature_samples:
                continue
            if key == "_global":
                cur_n = conn.execute("SELECT COUNT(*) FROM fatigue_log").fetchone()[0]
            else:
                cur_n = conn.execute(
                    "SELECT COUNT(*) FROM fatigue_log WHERE app_hash = ?",
                    (key,),
                ).fetchone()[0]
            if (last_n == 0 and cur_n >= 1) or (cur_n - last_n) >= self.anchor_warmup_step:
                return True
        return False

    def sync_weekly_clusters_from_prometheus(
        self,
        conn: sqlite3.Connection,
        now: float | None = None,
        prom_url: str = "http://127.0.0.1:9090",
    ) -> dict[str, float | None]:
        """Pull the 4 weekly cluster averages from Prometheus and archive in SQLite."""
        t = now if now is not None else time.time()
        clusters = ("mental_fatigue", "sleepiness", "acute_stress", "distraction")
        vals: dict[str, float | None] = {}
        for name in clusters:
            metric = f"telemetry:cluster_weekly_avg_{name}"
            url = f"{prom_url}/api/v1/query?{urllib.parse.urlencode({'query': metric})}"
            try:
                with urllib.request.urlopen(url, timeout=2.0) as resp:
                    payload = json.loads(resp.read().decode("utf-8"))
                results = payload.get("data", {}).get("result", [])
                if results:
                    v = float(results[0]["value"][1])
                    vals[name] = round(v, 2) if math.isfinite(v) else None
                else:
                    vals[name] = None
            except Exception:
                vals[name] = None

        if any(v is not None for v in vals.values()):
            week_str = time.strftime("%G-W%V", time.localtime(t))
            with conn:
                conn.execute(
                    "INSERT INTO weekly_cluster_history "
                    "(week, updated_ts, mental_fatigue, sleepiness, acute_stress, distraction) "
                    "VALUES (?, ?, ?, ?, ?, ?) "
                    "ON CONFLICT(week) DO UPDATE SET "
                    "updated_ts=excluded.updated_ts, "
                    "mental_fatigue=COALESCE(excluded.mental_fatigue, weekly_cluster_history.mental_fatigue), "
                    "sleepiness=COALESCE(excluded.sleepiness, weekly_cluster_history.sleepiness), "
                    "acute_stress=COALESCE(excluded.acute_stress, weekly_cluster_history.acute_stress), "
                    "distraction=COALESCE(excluded.distraction, weekly_cluster_history.distraction)",
                    (
                        week_str,
                        t,
                        vals["mental_fatigue"],
                        vals["sleepiness"],
                        vals["acute_stress"],
                        vals["distraction"],
                    ),
                )
        return vals

    def _run(self) -> None:
        if self._conn is not None:
            refresh_app_anchors(self._conn)
            self.export_stored_anchors(self._conn)
            self.sync_weekly_clusters_from_prometheus(self._conn)
            self._last_anchor_refresh_ts = time.time()
        self.run_once()
        while not self._stop_event.wait(self.eval_interval_s):
            ev = self.run_once()
            now = time.time()
            if self._conn is not None and self._should_refresh_anchors(
                self._conn, ev.dominant_app_hash, now
            ):
                refresh_app_anchors(self._conn, now=now)
                self.export_stored_anchors(self._conn)
                self.sync_weekly_clusters_from_prometheus(self._conn, now=now)
                self._last_anchor_refresh_ts = now
