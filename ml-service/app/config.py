from __future__ import annotations

from dataclasses import dataclass
from functools import lru_cache
import json
import os
from pathlib import Path
import warnings
import joblib
import sklearn


APP_DIR = Path(__file__).resolve().parent
MODEL_DIR = APP_DIR / "models" / "v1"
MODEL_VERSION = "ml-v1.1.0"


@dataclass(frozen=True)
class MlSettings:
    environment: str = os.getenv("LIVEOPS_ML_ENV", "local")
    host: str = os.getenv("LIVEOPS_ML_HOST", "127.0.0.1")
    port: int = int(os.getenv("LIVEOPS_ML_PORT", "8090"))
    shared_secret: str = os.getenv("LIVEOPS_ML_SHARED_SECRET", "")
    admin_secret: str = os.getenv("LIVEOPS_ML_ADMIN_KEY", "")
    min_anomaly_samples: int = int(os.getenv("LIVEOPS_ML_MIN_ANOMALY_SAMPLES", "20"))

    def validate_for_startup(self) -> None:
        if self.environment.strip().lower() in {"prod", "production"}:
            s = self.shared_secret.strip()
            if len(s) < 16 or s in {"dev-ml-shared-secret", "replace-with-shared-secret-between-backend-and-ml"}:
                raise RuntimeError(
                    "LIVEOPS_ML_SHARED_SECRET (>= 16 non-placeholder chars) is required in production ML mode."
                )


class LazyModelBundle:
    """Lazy-loads lightweight scikit-learn artifacts on first inference request."""

    def __init__(self, model_dir: Path = MODEL_DIR) -> None:
        self.model_dir = model_dir
        self._loaded = False
        self.anomaly_scaler = None
        self.isolation_forest = None
        self.one_class_svm = None
        self.tfidf_vectorizer = None
        self.recurrence_scaler = None
        self.recurrence_model = None
        self.eval_report: dict = {}

    def _retrain_and_write(self) -> None:
        from .training.train import train_and_persist_all
        train_and_persist_all(self.model_dir)

    def _load_artifacts(self) -> None:
        self.anomaly_scaler = joblib.load(self.model_dir / "anomaly_scaler.joblib")
        self.isolation_forest = joblib.load(self.model_dir / "isolation_forest.joblib")
        self.one_class_svm = joblib.load(self.model_dir / "one_class_svm.joblib")
        self.tfidf_vectorizer = joblib.load(self.model_dir / "tfidf_vectorizer.joblib")
        self.recurrence_scaler = joblib.load(self.model_dir / "recurrence_scaler.joblib")
        self.recurrence_model = joblib.load(self.model_dir / "recurrence_model.joblib")
        report_path = self.model_dir / "eval_report.json"
        self.eval_report = json.loads(report_path.read_text(encoding="utf-8")) if report_path.exists() else {}

    def ensure_loaded(self) -> None:
        if self._loaded:
            return
        report_path = self.model_dir / "eval_report.json"
        missing_artifacts = (
            not (self.model_dir / "isolation_forest.joblib").exists()
            or not (self.model_dir / "one_class_svm.joblib").exists()
            or not report_path.exists()
        )
        version_mismatch = False
        if not missing_artifacts:
            try:
                meta = json.loads(report_path.read_text(encoding="utf-8"))
                version_mismatch = meta.get("sklearnVersion") != sklearn.__version__
            except Exception:
                version_mismatch = True

        if missing_artifacts or version_mismatch:
            self._retrain_and_write()

        try:
            with warnings.catch_warnings():
                warnings.simplefilter("error")
                self._load_artifacts()
        except Exception:
            # Recover automatically when pickled estimators differ from installed scikit-learn ABI
            self._retrain_and_write()
            self._load_artifacts()

        self._loaded = True

    def reload_after_train(self) -> None:
        self._loaded = False
        self.ensure_loaded()


@lru_cache(maxsize=1)
def get_model_bundle() -> LazyModelBundle:
    return LazyModelBundle()
