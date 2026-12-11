# LiveOps ML Service (`ml-service/`)

Python 3.12 + FastAPI + scikit-learn inference and training microservice for LiveOps.

## Planned Capabilities
1. Anomaly Detection (Isolation Forest + feature contribution explanation + insufficient-data guard)
2. Incident Fingerprinting (structured features + TF-IDF vectorization)
3. Historical Incident Retrieval (cosine similarity search with evidence)
4. Root-Cause Candidate Ranking (dependency graph + timing + anomaly + history)
5. Recurrence Risk Prediction (calibrated probability + uncertainty interval)
6. Failure Scenario Proposal Generation (structured experiment templates from evidence)
7. Deployment Risk Scoring (change impact + history + experiment outcomes)
8. Remediation Action Ranking (evidence + prior outcome ranking over allowlisted actions)

## Setup (Low-RAM Local Python Venv)
```powershell
cd D:\liveops\ml-service
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements.txt
```
