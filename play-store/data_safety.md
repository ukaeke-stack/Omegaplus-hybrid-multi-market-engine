# Google Play Data Safety Form Reference — OMEGAPLUS HYBRID

| Category | Collected / Shared | Purpose | Encrypted in Transit | User Deletion |
| --- | --- | --- | --- | --- |
| Personal Info (Name, Email, Phone) | No | N/A | N/A | N/A |
| Financial Info / Gambling | No | N/A | N/A | N/A |
| Location | No | N/A | N/A | N/A |
| Contacts / Photos / Files | No (SAF user-picked file read locally only) | Historical match import | Local only | Clear app storage |
| App Activity / Analytics SDKs | No | N/A | N/A | N/A |
| Device or Other IDs (Ad ID) | No | N/A | N/A | N/A |
| Admin Bearer Token | Stored locally encrypted (Android Keystore AES-256-GCM), excluded from backup | Authenticate HTTPS requests to operator backend | Yes (HTTPS only) | Clear backend settings / app storage |
| API-Football v3 Credential | Submitted directly to operator's authenticated HTTPS backend vault (not stored on Android for new configs, never sent to AI/chat history) | Server-side live football data sync | Yes (HTTPS only) | API-Football Config → Remove from Backend |
| Prediction History & Audit Logs | Stored locally in private Room SQLite database (redacted logs) | Historical accuracy & troubleshooting | Local only | Clear app storage / uninstall |

## Permissions Declared
- `android.permission.INTERNET` (install-time normal permission for authenticated backend proxy and CSV downloads)
- `android.permission.ACCESS_NETWORK_STATE` (install-time normal permission for WorkManager constraints)
- Zero dangerous runtime permissions requested for media, storage, or location.
