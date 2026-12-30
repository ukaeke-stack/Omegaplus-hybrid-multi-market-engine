# OMEGAPLUS HYBRID — Backend-First Credential Vault, Proxy & ML Service

> **Status:** Source code provided in this repository; **not deployed** in this build environment. Once deployed behind HTTPS, Android connects strictly as `OMEGAPLUS HYBRID → Authenticated HTTPS Backend → API-Football v3`.

## Environment Variables (never commit real secrets)

```env
OMEGA_BACKEND_TOKEN=<strong-random-admin-bearer-token>
CREDENTIAL_ENC_KEY=<python -c "from cryptography.fernet import Fernet; print(Fernet.generate_key().decode())">
API_FOOTBALL_KEY=<optional-server-env-fallback-if-not-uploaded-via-admin-endpoint>
DATABASE_URL=postgresql://omega:omega@postgres:5432/omegaplus
OMEGA_REGISTRY_DIR=/data/registry
OMEGA_ALLOW_INSECURE_LOCAL=false
```

## Admin Credential Vault Endpoints (HTTPS + Bearer Auth Required)
- `POST /api/v1/admin/providers/api-football/credentials` — Validates, encrypts with Fernet (`CREDENTIAL_ENC_KEY`), probes API-Football `/status`, stores ciphertext only, and returns redacted status JSON (never echoes the plaintext key).
- `POST /api/v1/admin/providers/api-football/test` — Decrypts server-side only, tests API-Football `/status`, updates non-secret telemetry (`last_success_iso`, `last_failure_iso`, `subscription_plan`, rate limits).
- `GET /api/v1/admin/providers/api-football/status` — Returns configured flag, masked preview, timestamps, plan, rate-limit counters, and redacted last error.
- `DELETE /api/v1/admin/providers/api-football/credentials` — Removes encrypted API-Football credential from the backend vault.
- `GET /api/v1/proxy/{endpoint_path}` — Authenticated outbound proxy to `https://v3.football.api-sports.io/{endpoint_path}` for allow-listed endpoints.
- `GET /health` — Health check endpoint returning version, ML engines, `encryption_configured`, `api_football_configured`, and `postgres_configured`.

## Android Connection Format
Configure inside **API-Football Configuration → 1. Authenticated HTTPS Backend**:
- **Backend HTTPS Base URL:** `https://your-host.example.com` (no trailing slash, HTTP rejected)
- **Admin Bearer Token:** matches `OMEGA_BACKEND_TOKEN` (stored encrypted in Android Keystore)

## Local Testing

```bash
PYTHONPATH=backend python3 -m unittest discover -s backend/tests -v
```

## Deploy via Docker Compose (behind a TLS reverse proxy such as Caddy / Nginx / Cloud Run)

```bash
docker compose -f backend/docker-compose.yml up -d --build
curl -fsS https://your-host.example.com/health
```
