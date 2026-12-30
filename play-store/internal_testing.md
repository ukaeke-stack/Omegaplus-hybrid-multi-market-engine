# Google Play Internal Testing Guide — OMEGAPLUS HYBRID

- **Application ID:** `com.aistudio.omegaplus.enginex`
- **Version Name:** `7.0`
- **Version Code:** `7`
- **Target SDK / Min SDK:** `37` / `24`
- **Track:** Google Play Console → Testing → **Internal testing**

## Release Notes (Draft)
- Moved API-Football v3 credential ownership to an authenticated HTTPS backend vault (`/api/v1/admin/providers/api-football/*`).
- Added a dedicated, secret-safe **API-FOOTBALL BACKEND CONFIGURATION** panel inside the Command Centre (triggered locally by typing `"Configure API-Football"` — never invokes AI or stores secrets in chat history).
- Enforced no local fallback when the backend is unavailable; added safe one-way migration for any legacy local Keystore API-Football keys.
- Preserved Room v3 append-only History Vault, Poisson/Dixon-Coles/Elo engine, SettlementEngine, WorkManager automation, Competition Discovery, and SAF CSV/ZIP Historical Import.

## Owner Signing & Signed AAB Generation
The owner's private upload keystore (`my-upload-key.jks`, `keyAlias = "upload"`) is **not** present in this build environment. On a secure owner machine, supply the keystore via environment variables (never commit passwords):

```bash
export KEYSTORE_PATH="/secure/path/to/my-upload-key.jks"
export STORE_PASSWORD="<owner-keystore-password>"
export KEY_PASSWORD="<owner-key-password>"
./gradlew :app:bundleRelease
```

Expected signed output:
`app/build/outputs/bundle/release/app-release.aab`

## Play Console Upload Steps
1. Open Google Play Console → select **OMEGAPLUS HYBRID** (`com.aistudio.omegaplus.enginex`).
2. Navigate to **Testing → Internal testing → Create new release**.
3. Upload the signed `app-release.aab`.
4. Confirm Play App Signing is active (using your upload key `upload`).
5. Paste the release notes above, save, review, and roll out to the Internal testing track.
6. Add internal testers by email list and share the generated opt-in URL.

## Internal Tester Verification Checklist
1. Install from the Internal testing opt-in URL on a physical Android device.
2. Open the **Command Centre**, type `"Configure API-Football"`, and verify:
   - The dedicated **API-FOOTBALL BACKEND CONFIGURATION** panel appears.
   - The prompt does **not** appear in Command Execution History.
   - With backend unconfigured, saving shows: `"Backend unavailable. Your API key has not been saved. Configure the backend connection and try again."`
3. Deploy `/backend` behind HTTPS, enter the HTTPS Base URL + Admin Bearer Token in **API-Football Configuration**, verify `/health`, submit your API-Football key, and run **Test Connection**.
4. Confirm Competition Discovery, Fixture Sync, Historical CSV/ZIP Import, Append-Only History Vault, Settlement Pass, and WorkManager background jobs.
