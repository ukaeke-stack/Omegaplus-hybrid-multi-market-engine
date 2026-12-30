#!/usr/bin/env bash
# OMEGAPLUS HYBRID — Google Cloud Production Deployment Script
# DO NOT RUN until you have reviewed costs in deploy/gcp/README.md and approved billing.
#
# Required env vars before running:
#   export PROJECT_ID="your-gcp-project-id"
#   export REGION="europe-west3"
#   export DB_PASS="your-strong-postgres-password"

set -euo pipefail

: "${PROJECT_ID:?Set PROJECT_ID}"
REGION="${REGION:-europe-west3}"
SERVICE="omegaplus-backend"
REPO="omegaplus"
INSTANCE="omegaplus-pg"
DB_NAME="omegaplus"
DB_USER="omegaplus_user"
SA_NAME="omegaplus-runner"
SA_EMAIL="${SA_NAME}@${PROJECT_ID}.iam.gserviceaccount.com"
: "${DB_PASS:?Set DB_PASS (strong random password)}"

echo "==> 1. Enabling required Google Cloud APIs (billing must be active)..."
gcloud services enable \
  run.googleapis.com \
  sqladmin.googleapis.com \
  secretmanager.googleapis.com \
  cloudscheduler.googleapis.com \
  artifactregistry.googleapis.com \
  cloudbuild.googleapis.com \
  --project="${PROJECT_ID}"

echo "==> 2. Creating Artifact Registry Docker repository..."
gcloud artifacts repositories create "${REPO}" \
  --repository-format=docker \
  --location="${REGION}" \
  --description="OMEGAPLUS HYBRID backend container images" \
  --project="${PROJECT_ID}" || true

echo "==> 3. Creating Cloud SQL PostgreSQL 16 instance (${INSTANCE}, starter tier db-f1-micro)..."
gcloud sql instances create "${INSTANCE}" \
  --database-version=POSTGRES_16 \
  --tier=db-f1-micro \
  --region="${REGION}" \
  --storage-type=SSD \
  --storage-size=10GB \
  --backup-start-time=01:00 \
  --project="${PROJECT_ID}" || true

gcloud sql databases create "${DB_NAME}" --instance="${INSTANCE}" --project="${PROJECT_ID}" || true
gcloud sql users create "${DB_USER}" --instance="${INSTANCE}" --password="${DB_PASS}" --project="${PROJECT_ID}" || true

CONNECTION_NAME="${PROJECT_ID}:${REGION}:${INSTANCE}"
DB_URL="postgresql://${DB_USER}:${DB_PASS}@/${DB_NAME}?host=/cloudsql/${CONNECTION_NAME}"

echo "==> 4. Creating least-privilege runtime service account..."
gcloud iam service-accounts create "${SA_NAME}" \
  --display-name="OMEGAPLUS Cloud Run Runtime" \
  --project="${PROJECT_ID}" || true

gcloud projects add-iam-policy-binding "${PROJECT_ID}" \
  --member="serviceAccount:${SA_EMAIL}" \
  --role="roles/cloudsql.client" >/dev/null

echo "==> 5. Creating secrets in Google Secret Manager with secret-scoped IAM..."
ADMIN_TOKEN="$(python3 -c 'import secrets; print(secrets.token_urlsafe(32))')"
SCHED_TOKEN="$(python3 -c 'import secrets; print(secrets.token_urlsafe(32))')"
FERNET_KEY="$(python3 -c 'from cryptography.fernet import Fernet; print(Fernet.generate_key().decode())')"

create_secret() {
  local name="$1"
  local value="$2"
  if ! gcloud secrets describe "${name}" --project="${PROJECT_ID}" >/dev/null 2>&1; then
    printf "%s" "${value}" | gcloud secrets create "${name}" --data-file=- --replication-policy=automatic --project="${PROJECT_ID}"
  else
    echo "    Secret ${name} already exists (preserving existing value)."
  fi
}

grant_secret_readonly() {
  local name="$1"
  gcloud secrets add-iam-policy-binding "${name}" \
    --member="serviceAccount:${SA_EMAIL}" \
    --role="roles/secretmanager.secretAccessor" \
    --project="${PROJECT_ID}" >/dev/null
}

create_secret "omega-backend-token" "${ADMIN_TOKEN}"
create_secret "omega-scheduler-token" "${SCHED_TOKEN}"
create_secret "omega-credential-enc-key" "${FERNET_KEY}"
create_secret "omega-database-url" "${DB_URL}"

for s in omega-backend-token omega-scheduler-token omega-credential-enc-key omega-database-url; do
  grant_secret_readonly "${s}"
done

# Dedicated secret for API-Football key (populated ONLY via authenticated backend API)
if ! gcloud secrets describe "omega-api-football-key" --project="${PROJECT_ID}" >/dev/null 2>&1; then
  gcloud secrets create "omega-api-football-key" --replication-policy=automatic --project="${PROJECT_ID}"
fi
for role in roles/secretmanager.secretAccessor roles/secretmanager.secretVersionAdder roles/secretmanager.secretVersionManager; do
  gcloud secrets add-iam-policy-binding "omega-api-football-key" \
    --member="serviceAccount:${SA_EMAIL}" \
    --role="${role}" \
    --project="${PROJECT_ID}" >/dev/null
done

echo "==> 6. Building and deploying backend to Cloud Run..."
gcloud builds submit \
  --config=deploy/gcp/cloudbuild.yaml \
  --substitutions="_REGION=${REGION},_SERVICE=${SERVICE},_REPO=${REPO},_CLOUDSQL_INSTANCE=${CONNECTION_NAME},_SERVICE_ACCOUNT=${SA_EMAIL}" \
  --project="${PROJECT_ID}" \
  .

SERVICE_URL="$(gcloud run services describe "${SERVICE}" --region="${REGION}" --project="${PROJECT_ID}" --format='value(status.url)')"
echo "==> Cloud Run URL: ${SERVICE_URL}"

echo "==> 7. Checking live /ready endpoint..."
curl -fsS "${SERVICE_URL}/ready" && echo ""

echo "==> 8. Creating Cloud Scheduler jobs (reading token from Secret Manager)..."
LIVE_SCHED_TOKEN="$(gcloud secrets versions access latest --secret=omega-scheduler-token --project="${PROJECT_ID}")"
create_job() {
  local job_name="$1" cron="$2" path="$3" deadline="$4"
  gcloud scheduler jobs create http "${job_name}" \
    --location="${REGION}" \
    --schedule="${cron}" \
    --time-zone="UTC" \
    --uri="${SERVICE_URL}${path}" \
    --http-method=POST \
    --headers="Authorization=Bearer ${LIVE_SCHED_TOKEN}" \
    --attempt-deadline="${deadline}" \
    --project="${PROJECT_ID}" || true
}

create_job "omega-provider-health"       "0 */6 * * *" "/api/v1/admin/scheduler/tick?job=provider_health"       "60s"
create_job "omega-sync-fixtures"         "15 */6 * * *" "/api/v1/admin/scheduler/tick?job=sync_fixtures"        "240s"
create_job "omega-generate-predictions"  "30 */6 * * *" "/api/v1/admin/scheduler/tick?job=generate_predictions" "180s"
create_job "omega-settlement-pass"       "45 */3 * * *" "/api/v1/admin/scheduler/tick?job=settle"               "180s"
create_job "omega-validate-truth-engine" "0 2 * * *"    "/api/v1/admin/scheduler/tick?job=validate"             "120s"
create_job "omega-evaluate-retrain"      "0 3 * * 0"    "/api/v1/admin/scheduler/tick?job=evaluate_retrain"     "300s"

echo ""
echo "DONE. Next steps:"
echo "  1. Retrieve your admin token safely (do not paste in chat):"
echo "     gcloud secrets versions access latest --secret=omega-backend-token --project=${PROJECT_ID}"
echo "  2. Enter ${SERVICE_URL} and that token in the Android app (API-Football Config screen)."
echo "  3. Submit your API-Football key via Command Centre -> API-Football Backend Configuration."
