# Google Play Private Release Checklist — OMEGAPLUS HYBRID

## Completed in Code
- [x] Unique `applicationId`: `com.aistudio.omegaplus.enginex` (`versionCode = 7`, `versionName = "7.0"`)
- [x] Custom adaptive launcher icon (`ic_launcher`, `ic_launcher_round`, monochrome, all densities)
- [x] App title <= 30 chars (`OMEGAPLUS HYBRID`), no emojis or promotional buzzwords
- [x] Debug lint cleaned (`0 errors`, `41 warnings` — zero code, security, manifest, KTX, or unused-resource warnings) and `:app:lintVitalRelease` passed
- [x] HTTPS-only `network_security_config.xml` (`cleartextTrafficPermitted="false"`)
- [x] Sensitive prefs excluded in `backup_rules.xml` and `data_extraction_rules.xml`
- [x] ProGuard/R8 rules configured in `app/proguard-rules.pro`
- [x] Zero ad SDKs and zero prohibited/broad storage permissions (SAF `OpenDocument` used; `239/239` dependencies allowed)
- [x] Play Store docs updated (`listing.md`, `privacy_policy.md`, `data_safety.md`, `internal_testing.md`)
- [x] Backend-first API-Football credential vault code (`Google Secret Manager`) & Command Centre isolated configuration panel implemented
- [x] Genuine non-staking SportyBet Nigeria (`https://www.sportybet.com`) booking-code validation, generation (`POST /api/ng/orders/share`), read-back verification (`GET /api/ng/orders/share/{shareCode}`), and PostgreSQL migration `002_sportybet_bookings.sql` implemented (zero fake/local fallback codes)

## Manual Steps Required by Owner Before Upload
- [ ] Sync all workspace edits to `ukaeke-stack/omegaplus-hybrid-multimarket-engine`.
- [ ] Supply your existing private upload keystore (`my-upload-key.jks`, alias `upload`) via `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD` environment variables (never generate a new keystore or commit passwords to Git).
- [ ] Build & verify signed App Bundle on owner machine: `./gradlew :app:bundleRelease --console=plain && jarsigner -verify app/build/outputs/bundle/release/app-release.aab`.
- [ ] Deploy/upgrade GCP backend (`deploy/gcp/deploy.sh` or `deploy/gcp/cloudbuild.yaml`) so Cloud SQL runs migrations `001` & `002` and Cloud Run serves `/api/v1/sportybet/*` + `/ready`; verify `/api/v1/sportybet/status` from your Cloud Run egress region.
- [ ] Host `privacy_policy.md` at a public HTTPS URL and confirm Play Console Content Rating / Target Audience & Data Safety declarations match non-staking statistical analytics.
- [ ] Upload signed `app-release.aab` to the existing **OMEGAPLUS HYBRID** listing (`com.aistudio.omegaplus.enginex`) on **Testing -> Internal testing** and verify on a physical device via `play-store/internal_testing.md`.
