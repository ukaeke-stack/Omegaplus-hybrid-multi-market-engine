# Google Play Private Release Checklist — OMEGAPLUS HYBRID

## Completed in Code
- [x] Unique `applicationId`: `com.aistudio.omegaplus.enginex`
- [x] Custom adaptive launcher icon (`ic_launcher`, `ic_launcher_round`, monochrome, all densities)
- [x] App title ≤ 30 chars (`OMEGAPLUS HYBRID`), no emojis or promotional buzzwords
- [x] HTTPS-only `network_security_config.xml` (`cleartextTrafficPermitted="false"`)
- [x] Sensitive prefs excluded in `backup_rules.xml` and `data_extraction_rules.xml`
- [x] ProGuard/R8 rules configured in `app/proguard-rules.pro`
- [x] Zero ad SDKs and zero prohibited/broad storage permissions (SAF `OpenDocument` used)
- [x] Play Store docs created (`listing.md`, `privacy_policy.md`, `data_safety.md`, `internal_testing.md`)
- [x] Backend-first API-Football credential vault code & Command Centre isolated configuration panel implemented

## Manual Steps Required by Owner Before Upload
- [ ] Generate or supply your private upload keystore (`my-upload-key.jks`, alias `upload`) and configure `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD` environment variables (never commit passwords to git).
- [ ] Build signed App Bundle on owner machine: `./gradlew :app:bundleRelease`.
- [ ] Host `privacy_policy.md` at a public HTTPS URL and link it in Google Play Console.
- [ ] Complete Play Console Content Rating & Target Audience questionnaires (confirm statistical analytics utility, no real-money gambling).
- [ ] Upload screenshots and feature graphic captured from the release build.
- [ ] Deploy `/backend` FastAPI credential vault & proxy behind HTTPS (`docker compose -f backend/docker-compose.yml up -d --build`) and verify `/health`.
- [ ] Upload signed `app-release.aab` to the **Internal Testing** track and execute the checklist in `play-store/internal_testing.md`.
