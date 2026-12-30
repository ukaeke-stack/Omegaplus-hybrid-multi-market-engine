# Privacy Policy — OMEGAPLUS HYBRID

**Effective Date:** December 29, 2026

OMEGAPLUS HYBRID uses a privacy-first, backend-first credential architecture.

## Data Stored on Your Device
- Fixtures, competitions, historical match imports, append-only prediction vault entries, selection baskets, command history, and audit logs are stored locally in the app's private Room SQLite database.
- API-Football v3 provider keys entered in the **Command Centre** dedicated configuration panel or **API-Football Configuration** screen are **not** submitted to any AI/LLM conversation, **not** stored in command history, and **not** permanently stored on Android for new configurations.
- Your optional HTTPS backend admin bearer token is encrypted locally using Android Keystore (AES-256-GCM) and excluded from cloud backups and device-to-device transfer (`backup_rules.xml` / `data_extraction_rules.xml`).
- Any legacy local API-Football key previously stored on device can be migrated one-way to the authenticated backend vault (local copy removed only after confirmed backend storage) or deleted manually.

## Network Communications & Backend Processing
- All external requests enforce HTTPS (`cleartextTrafficPermitted="false"`).
- When configured by the operator, the app communicates over HTTPS with:
  - Your authenticated OMEGAPLUS backend service (`/health`, `/api/v1/admin/providers/api-football/*`, `/api/v1/proxy/*`, `/api/v1/models/train`), which owns and encrypts the API-Football v3 credential server-side using Fernet (`CREDENTIAL_ENC_KEY`) and strips plaintext secrets from responses and audit logs.
  - Football-Data.co.uk (`https://www.football-data.co.uk`) when you trigger an open CSV historical import.
- Tactical match scouting summaries may use Firebase AI Logic when enabled; API credentials are never sent to AI models.

## Data We Do Not Collect
- No ad SDKs, behavioral tracking, or advertising identifiers.
- No broad storage permissions (`READ_EXTERNAL_STORAGE` / `READ_MEDIA_IMAGES`). Local imports use Android's zero-permission Storage Access Framework (`OpenDocument`).
- No real-money gambling transactions or payment processing.

## Deleting Your Data
- Remove the server-side API-Football key via **API-Football Configuration → Remove from Backend**.
- Delete any legacy local key via **API-Football Configuration → Delete Local Copy**.
- Clearing app storage or uninstalling removes all local Room records and Keystore-encrypted tokens.
