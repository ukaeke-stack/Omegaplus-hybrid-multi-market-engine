# OMEGAPLUS HYBRID — Google Cloud Production Architecture & Cost Guide

> **Deployment Status:** Configuration complete; **not yet deployed** because no `gcloud` CLI, billing-enabled GCP project, or paid-resource approval is present in this environment.

## 1. Recommended Architecture

```
Android App (OMEGAPLUS HYBRID, HTTPS only, cleartext disabled)
   │  Bearer: OMEGA_BACKEND_TOKEN (stored locally in Android Keystore)
   ▼
Google Cloud Run (omegaplus-backend, FastAPI v2.1.0, TLS managed)
   ├── Google Secret Manager
   │     ├── omega-backend-token        (Admin bearer token)
   │     ├── omega-scheduler-token      (Cloud Scheduler token)
   │     ├── omega-credential-enc-key   (Fernet key for vault encryption)
   │     └── omega-database-url         (Cloud SQL Unix-socket DSN)
   ├── Cloud SQL for PostgreSQL 16 (Unix socket /cloudsql/PROJECT:REGION:INSTANCE)
   │     ├── provider_credentials       (Fernet ciphertext ONLY — survives restarts!)
   │     ├── countries / competitions / teams
   │     ├── raw_imports / canonical_matches (5-stage Truth Engine)
   │     ├── predictions_vault (append-only) / settlements
   │     └── model_versions / experiment_runs / background_jobs / job_locks / audit_logs
   ├── Google Cloud Scheduler (HTTPS POST -> /api/v1/admin/scheduler/tick?job=...)
   │     ├── provider_health       (every 6h)
   │     ├── sync_fixtures         (every 6h)
   │     ├── generate_predictions  (every 6h)
   │     ├── settle                (every 3h)
   │     ├── validate              (daily 02:00 UTC)
   │     └── evaluate_retrain      (weekly Sun 03:00 UTC)
   └── API-Football v3 (https://v3.football.api-sports.io — key decrypted in memory only)
```

## 2. Service Evaluation

| Component | Recommended GCP Service | Why It Fits |
|---|---|---|
| Backend hosting | **Cloud Run** | Native HTTPS/TLS, Dockerfile deploy, scales to zero (`min-instances=0`), pay-per-request, built-in Cloud SQL Unix socket & Secret Manager injection. |
| Permanent database | **Cloud SQL PostgreSQL 16** | Managed backups, point-in-time recovery, durable storage for Truth Engine, append-only vault, AND Fernet-encrypted `provider_credentials` (replaces ephemeral files). |
| Scheduled automation | **Cloud Scheduler** | Drives fixture sync, prediction generation, settlement, health checks, validation, and weekly retraining reliably even when Cloud Run scales to zero. |
| Secrets management | **Secret Manager** | Versioned, IAM-scoped injection of DB URL, Fernet key, admin token, and scheduler token — zero secrets in repo, Docker image, or Android APK. |
| Container registry & build | **Artifact Registry + Cloud Build** | Builds `backend/Dockerfile` reproducibly in the cloud without needing local Docker. |

## 3. Estimated Monthly Cost (USD — Starter Low-Traffic Profile)

| Resource | Configuration | Estimated Monthly Cost |
|---|---|---|
| **Cloud Run** | `min-instances=0`, `max-instances=3`, `512Mi`, `1 vCPU`, low traffic | **$0.00 – $2.00** (generous free tier covers ~2M req/mo) |
| **Cloud SQL PostgreSQL 16** | Starter: `db-f1-micro` (shared vCPU, 0.6 GB RAM, 10 GB SSD, Zonal) | **~$9 – $15 / mo** *(no free tier; primary cost)* |
| *(Optional upgrade)* | `db-g1-small` (1.7 GB RAM, better ML query headroom) | *~$27 – $35 / mo* |
| **Cloud Scheduler** | 6 jobs (first 3 free per billing account; 3 extra @ $0.10) | **~$0.30 / mo** |
| **Secret Manager** | 4 active secrets, light access | **$0.00 – $0.20 / mo** (6 active secret versions free) |
| **Artifact Registry + Cloud Build** | 1 small image (~<1 GB), occasional deploys | **$0.00 – $0.50 / mo** |
| **API-Football v3** | External subscription (Free 100 req/day or Pro ~$19+/mo) | **$0 (Free)** or **$19+/mo** |
| **Total GCP Infrastructure (Starter)** | Cloud Run + `db-f1-micro` + Scheduler + Secrets | **~$10 – $18 / mo** *(before optional API-Football Pro)* |

> **Important:** Cloud SQL for PostgreSQL requires an **active Google Cloud Billing Account** and is a **paid resource** (billed hourly while running). Prices are approximate for `europe-west3` and vary slightly by region and egress.

## 4. Required APIs, IAM Roles & Permissions

- **APIs:** `run.googleapis.com`, `sqladmin.googleapis.com`, `secretmanager.googleapis.com`, `cloudscheduler.googleapis.com`, `artifactregistry.googleapis.com`, `cloudbuild.googleapis.com`.
- **Runtime Service Account (`omegaplus-runner`):**
  - `roles/cloudsql.client`
  - `roles/secretmanager.secretAccessor`
- **Owner/Deployer Account:** `roles/owner` or combined `roles/run.admin`, `roles/cloudsql.admin`, `roles/secretmanager.admin`, `roles/cloudscheduler.admin`, `roles/artifactregistry.admin`, `roles/cloudbuild.builds.editor`, `roles/iam.serviceAccountAdmin`.

## 5. Owner Action & Approval Checklist
1. Confirm GCP Project ID & region (default `europe-west3`) and approve **~$10–$18/mo** starter Cloud SQL/Cloud Run billing.
2. Run `chmod +x deploy/gcp/deploy.sh && PROJECT_ID=... DB_PASS=... ./deploy/gcp/deploy.sh` from Google Cloud Shell (or a machine with `gcloud`).
3. Verify live readiness: `curl https://<cloud-run-url>/ready` returns `"engine": "postgresql"` and `"postgres_connected": true`.
4. Copy `omega-backend-token` from Secret Manager (never commit or paste into chat).
5. In the Android app: enter the live Cloud Run HTTPS URL and bearer token under **API-Football Config**, then enter your `API_FOOTBALL_KEY` via **Command Centre → API-Football Backend Configuration**.
6. Enable desired competitions (`sync_enabled=TRUE`) and import real historical CSV/API-Football matches before relying on trained ML evaluations.
