"""Local privacy-preserving fatigue telemetry package (Phases 1-6)."""

from app.collectors import (
    ActivityTracker,
    KeystrokeCollector,
    MouseCollector,
    WindowFocusCollector,
    hash_app_name,
)
from app.daemon import TelemetryDaemon
from app.db import BatchWriter, init_db, prune_old_data
from app.evaluator import (
    FatigueEvaluation,
    FatigueEvaluator,
    evaluate_once,
    refresh_app_anchors,
)
from app.observability import DaemonObservability
from app.webcam import (
    WebcamOculometricsCollector,
    estimate_rppg_hr_bpm,
    eye_aspect_ratio,
    head_pitch_proxy,
    lid_tightening_ratio,
    mouth_aspect_ratio,
)

__all__ = [
    "ActivityTracker",
    "BatchWriter",
    "FatigueEvaluation",
    "FatigueEvaluator",
    "KeystrokeCollector",
    "MouseCollector",
    "TelemetryDaemon",
    "WebcamOculometricsCollector",
    "WindowFocusCollector",
    "evaluate_once",
    "eye_aspect_ratio",
    "hash_app_name",
    "head_pitch_proxy",
    "init_db",
    "mouth_aspect_ratio",
    "prune_old_data",
]
