# OMEGAPLUS HYBRID — Backend-First Credential Vault, Proxy & ML Service

> **Status:** Source code provided in this repository; **not deployed** in this build environment. Once deployed behind HTTPS, Android connects strictly as `OMEGAPLUS HYBRID → Authenticated HTTPS Backend → API-Football v3`.

## Environment Variables (never commit real secrets)

```env
OMEGA_BACKEND_TOKEN=<strong-random-admin-bearer-token>
CREDENTIAL_ENC_KEY=<python -c "from cryptography.fernet import Fernet; print(Fernet.generate_key().decode())">
# API_FOOTBALL_KEY is optional fallback only; prefer the encrypted credential vault endpoint.
DATABASE_URL=postgresql://omega:omega@postgres:5432/omegaplus
OMEGA_REGISTRY_DIR=/data/registry
OMEGA_ALLOW_INSECURE_LOCAL=false
```

## Provider credential setup

API-Football access is required for live fixture and result synchronization. The preferred setup is to deploy the backend, then submit the provider key through the authenticated HTTPS credential-vault endpoint below. Do not put the provider key in the Android APK, GitHub, or chat. The vault encrypts it with `CREDENTIAL_ENC_KEY` (or stores it in Google Secret Manager when explicitly configured). `API_FOOTBALL_KEY` is supported only as an optional server-side fallback; the legacy `APIFOOTBALL_KEY` spelling remains accepted for compatibility. If using the fallback, configure it only in the hosting provider secret settings.

`CREDENTIAL_ENC_KEY` is required for Fernet vault storage. Generate it locally with:

```bash
python -c "from cryptography.fernet import Fernet; print(Fernet.generate_key().decode())"
```

Keep this encryption key private and stable: changing it makes previously encrypted credentials unreadable unless the credential is re-entered.

## Admin Credential Vault Endpoints (HTTPS + Bearer Auth Required)
- `POST /api/v1/admin/providers/api-football/credentials` — Validates, encrypts with Fernet (`CREDENTIAL_ENC_KEY`), probes API-Football `/status`, stores ciphertext only, and returns redacted status JSON (never echoes the plaintext key).
- `POST /api/v1/admin/providers/api-football/test` — Decrypts server-side only, tests API-Football `/status`, updates non-secret telemetry (`last_success_iso`, `last_failure_iso`, `subscription_plan`, rate limits).
- `GET /api/v1/admin/providers/api-football/status` — Returns configured flag, masked preview, timestamps, plan, rate-limit counters, and redacted last error.
- `DELETE /api/v1/admin/providers/api-football/credentials` — Removes encrypted API-Football credential from the backend vault.
- `GET /api/v1/proxy/{endpoint_path}` — Authenticated outbound proxy to `https://v3.football.api-sports.io/{endpoint_path}` for allow-listed endpoints.
- `GET /health` — Health check endpoint returning version, ML engines, `encryption_configured`, `api_football_configured`, and `postgres_configured`.

## No-key public fixture fallback

The read-only `GET /api/v1/providers/api-football/fixtures` route is public over HTTPS and requires no user URL, token, or provider key. It uses no-key sources by default: SportScore for live/recent matches, OpenLigaDB for community-maintained fixtures/results, and OpenFootball as a date-only schedule supplement. The optional API-Football source is disabled for public traffic unless `OMEGA_PUBLIC_API_FOOTBALL_ENABLED=true` is set server-side. Canonical ingestion requires the backend bearer token (`ingest=true`).

- **OpenLigaDB** for community-maintained fixtures, exact kickoff times and results where supplied. Coverage is league-dependent; it is not a worldwide live-data guarantee. Polling is cached for 60 seconds to respect live-source fair-use limits.
- **OpenFootball football.json** as a schedule supplement for selected competitions. Its data is updated periodically (currently described by its maintainers as daily), has date-only precision, and is not a live-score feed.

Both providers are normalized into the app's existing fixture response shape. The response includes a `sources` object and `data_freshness` metadata. The backend does not invent kickoff times: date-only OpenFootball fixtures remain visible to Android but are not inserted into the canonical timed-match truth store. Public fallback data is not treated as chronologically eligible model-training evidence.

OpenLigaDB data is licensed under ODbL 1.0 and OpenFootball football.json is dedicated to the public domain (CC0); downstream distribution must retain the applicable attribution/licensing obligations. See the providers' official documentation and repositories before redistributing bulk data.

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
