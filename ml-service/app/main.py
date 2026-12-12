from __future__ import annotations

import logging
from fastapi import Depends, FastAPI, Header, HTTPException, status

from .config import MODEL_VERSION, MlSettings, get_model_bundle
from .schemas import (
    AnomalyDetectRequest,
    AnomalyDetectResponse,
    FingerprintInput,
    FingerprintResponse,
    RecurrenceRiskRequest,
    RecurrenceRiskResponse,
    ReleaseRiskRequest,
    ReleaseRiskResponse,
    RemediationRankRequest,
    RemediationRankResponse,
    RootCauseRequest,
    RootCauseResponse,
    SimilarIncidentsRequest,
    SimilarIncidentsResponse,
    TrainModelsRequest,
)
from .services.anomaly import detect_metric_anomaly
from .services.recurrence import estimate_recurrence_risk
from .services.release_risk import score_release_risk
from .services.remediation import rank_remediations
from .services.root_cause import rank_root_causes
from .services.similarity import compute_fingerprint, find_similar_incidents
from .training.train import train_and_persist_all

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s [ml-service] %(message)s")
logger = logging.getLogger("liveops.ml")


def get_settings() -> MlSettings:
    return MlSettings()


def verify_secret(
    x_liveops_ml_secret: str | None = Header(default=None),
    settings: MlSettings = Depends(get_settings),
) -> None:
    if settings.shared_secret and x_liveops_ml_secret != settings.shared_secret:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid ML service secret")


def verify_training_auth(
    x_liveops_ml_secret: str | None = Header(default=None),
    x_liveops_admin_key: str | None = Header(default=None),
    settings: MlSettings = Depends(get_settings),
) -> None:
    verify_secret(x_liveops_ml_secret, settings)
    required_key = settings.admin_secret or settings.shared_secret
    if not required_key:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Training endpoint disabled until LIVEOPS_ML_ADMIN_KEY or LIVEOPS_ML_SHARED_SECRET is configured",
        )
    supplied = x_liveops_admin_key or x_liveops_ml_secret
    if supplied != required_key:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Unauthorized ML training request")


app = FastAPI(
    title="LiveOps ML Intelligence Service",
    version="1.1.0",
    description="Lightweight, lazy-loaded anomaly detection, incident intelligence, and release risk API for LiveOps.",
)


@app.on_event("startup")
def validate_startup_configuration() -> None:
    get_settings().validate_for_startup()


@app.get("/health")
def health() -> dict:
    bundle = get_model_bundle()
    return {
        "status": "UP",
        "modelVersion": MODEL_VERSION,
        "modelsLoaded": bundle._loaded,
    }


@app.get("/ml/v1/models/metadata", dependencies=[Depends(verify_secret)])
def model_metadata() -> dict:
    bundle = get_model_bundle()
    bundle.ensure_loaded()
    return {
        "modelVersion": MODEL_VERSION,
        "models": {
            "anomaly": "IsolationForest (scikit-learn) + series Z-score",
            "similarity": "TfidfVectorizer + SHA-256 normalized signature + AgglomerativeClustering",
            "recurrence": "LogisticRegression (>=5/2 histories) + transparent rule-based heuristic fallback",
            "rootCause": "Topological dependency + anomaly + log + alert + commit evidence ranker",
            "remediation": "TF-IDF runbook similarity + verified historical execution outcomes",
            "releaseRisk": "Hybrid historical similarity + changed-file heuristics + test/policy gate",
        },
        "evaluation": bundle.eval_report,
    }


@app.get("/ml/v1/models/evaluation", dependencies=[Depends(verify_secret)])
def model_evaluation() -> dict:
    bundle = get_model_bundle()
    bundle.ensure_loaded()
    return bundle.eval_report


@app.post("/ml/v1/models/train", dependencies=[Depends(verify_training_auth)])
def train_models(request: TrainModelsRequest | None = None) -> dict:
    req = request or TrainModelsRequest()
    bundle = get_model_bundle()
    report = train_and_persist_all(bundle.model_dir, seed=req.seed, num_episodes=req.numEpisodes)
    bundle.reload_after_train()
    return report


@app.post("/ml/v1/anomaly/detect", response_model=AnomalyDetectResponse, dependencies=[Depends(verify_secret)])
def anomaly_detect(
    request: AnomalyDetectRequest,
    settings: MlSettings = Depends(get_settings),
) -> AnomalyDetectResponse:
    logger.debug("anomaly_detect corr=%s service=%s metric=%s", request.correlationId, request.serviceId, request.metricName)
    return detect_metric_anomaly(request, get_model_bundle(), settings)


@app.post("/ml/v1/fingerprint", response_model=FingerprintResponse, dependencies=[Depends(verify_secret)])
def fingerprint(request: FingerprintInput) -> FingerprintResponse:
    return compute_fingerprint(request, get_model_bundle())


@app.post("/ml/v1/incidents/similar", response_model=SimilarIncidentsResponse, dependencies=[Depends(verify_secret)])
def similar_incidents(request: SimilarIncidentsRequest) -> SimilarIncidentsResponse:
    return find_similar_incidents(request, get_model_bundle())


@app.post("/ml/v1/incidents/root-cause", response_model=RootCauseResponse, dependencies=[Depends(verify_secret)])
def root_cause(request: RootCauseRequest) -> RootCauseResponse:
    return rank_root_causes(request)


@app.post("/ml/v1/incidents/recurrence-risk", response_model=RecurrenceRiskResponse, dependencies=[Depends(verify_secret)])
def recurrence_risk(request: RecurrenceRiskRequest) -> RecurrenceRiskResponse:
    return estimate_recurrence_risk(request, get_model_bundle())


@app.post("/ml/v1/remediation/rank", response_model=RemediationRankResponse, dependencies=[Depends(verify_secret)])
def remediation_rank(request: RemediationRankRequest) -> RemediationRankResponse:
    return rank_remediations(request, get_model_bundle())


@app.post("/ml/v1/deployments/risk-score", response_model=ReleaseRiskResponse, dependencies=[Depends(verify_secret)])
def deployment_risk_score(request: ReleaseRiskRequest) -> ReleaseRiskResponse:
    return score_release_risk(request, get_model_bundle())
