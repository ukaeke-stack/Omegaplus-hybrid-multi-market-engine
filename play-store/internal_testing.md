# Google Play Internal Testing Guide — OMEGAPLUS HYBRID

- **Target Listing:** Existing private Google Play listing for `com.aistudio.omegaplus.enginex` (owner: `ukaeke@gmail.com`) — do **not** create a new Play Store app.
- **Application ID:** `com.aistudio.omegaplus.enginex`
- **Version Name:** `7.0`
- **Version Code:** `7`
- **Target SDK / Min SDK:** `37` / `24`
- **Track:** Google Play Console -> Testing -> **Internal testing**

## Release Notes (Draft)
- Replaced simulated local booking codes with a genuine non-staking **SportyBet Nigeria (`https://www.sportybet.com`)** share-code integration via the authenticated HTTPS backend (`/api/v1/sportybet/status`, `/validate`, `/booking-code`, and `/booking-code/{share_code}` read-back).
- Added live SportyBet fixture matching, Sportradar UOF market validation, AWS WAF challenge detection, timeout non-retry protection (`retryOnConnectionFailure(false)`), PostgreSQL audit persistence (`002_sportybet_bookings.sql`), Copy/Share/Verify controls, and zero fake fallback codes.
- Preserved Secret Manager-backed API-Football v3 credentials, Room v3 append-only History Vault, Analytics settled-only accuracy reporting, WorkManager persisted preferences, and Poisson/Dixon-Coles/Elo predictions.

## Owner Signing & Signed AAB Generation
The owner's existing upload keystore (`my-upload-key.jks`, `keyAlias = "upload"`) is **not** present in this build environment. On a secure owner machine, supply the keystore via environment variables (never generate a replacement key or commit passwords):

```bash
export KEYSTORE_PATH="/secure/path/to/my-upload-key.jks"
export STORE_PASSWORD="<owner-keystore-password>"
export KEY_PASSWORD="<owner-key-password>"
./gradlew :app:bundleRelease --console=plain
jarsigner -verify app/build/outputs/bundle/release/app-release.aab
```

Expected signed output:
`app/build/outputs/bundle/release/app-release.aab`

## Play Console Upload Steps
1. Sign in to Google Play Console (`ukaeke@gmail.com`) -> select your existing **OMEGAPLUS HYBRID** app (`com.aistudio.omegaplus.enginex`).
2. Navigate to **Testing -> Internal testing -> Create new release**.
3. Upload the signed `app-release.aab` (`versionCode = 7`, `versionName = "7.0"`).
4. Confirm Play App Signing matches your existing upload key (`upload`).
5. Paste the release notes above, save, review, and roll out to the Internal testing track without altering tester privacy settings.

## Internal Tester Verification Checklist
1. Install from the Internal testing opt-in URL on a physical Android device.
2. Open the **Command Centre**, type `"Configure API-Football"`, and verify:
   - The dedicated **API-FOOTBALL BACKEND CONFIGURATION** panel opens without saving the prompt to Command Execution History.
   - Enter your HTTPS Cloud Run backend URL + admin bearer token, store your API-Football key in Secret Manager, and run **Test Connection**.
3. Open **Booking Centre**:
   - Tap **Refresh SportyBet Status** and confirm live status (`AVAILABLE` or explicit `WAF_CHALLENGE` if blocked upstream — never produces `LOCAL-OMEGA-*` fake codes).
   - Select supported predictions (`1X2`, `Double Chance`, `Draw No Bet`, `Over/Under 1.5/2.5/3.5`, `BTTS`), tap **Validate Live**, generate a real SportyBet share code, tap **Copy**, **Share**, and **Verify** live read-back.
4. Confirm Competition Discovery, Fixture Sync, Historical CSV/ZIP Import, Append-Only History Vault, Analytics settled metrics, Settlement Pass, and persisted Settings / WorkManager automation.
