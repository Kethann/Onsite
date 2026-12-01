# OnSite

Two-role Android app for construction/field workforce site attendance:
**Owner** (supervisor dashboard) and **Worker** (locked-down background tracker).
Kotlin · Jetpack Compose (Material 3) · MVVM · Room · WorkManager · Firebase (Spark) · MapLibre + OpenStreetMap.

## Build (terminal only)

### Option A — Docker (recommended, reproducible)
```bash
./docker-build.sh                    # unit tests + debug APK
./docker-build.sh assembleRelease    # any Gradle task
```
The image (`docker/Dockerfile`) pins JDK 17, Android SDK 35 and build-tools 35.0.0.
Gradle dependencies are cached in the `onsite-gradle-cache` Docker volume.

### Option B — local toolchain
Requires JDK 17 and an Android SDK with `platforms;android-35` and `build-tools;35.0.0`.
```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew testDebugUnitTest          # GeofenceMath, PIN hashing, shift window, status logic
./gradlew assembleDebug              # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug && adb shell am start -n com.onsite.app/.MainActivity
adb logcat -s OnSite:*               # app logs
```
VS Code: `Terminal → Run Task…` has the same tasks (`.vscode/tasks.json`).

## Firebase setup (one-time)
1. Create a Firebase project (Spark plan is enough). Add an Android app with package `com.onsite.app`.
2. Download `google-services.json` into `app/`. The build enables Firebase + Crashlytics automatically when this file exists.
3. **Authentication → Sign-in method**: enable **Email/Password** (used behind the scenes for owner codes) and **Anonymous** (worker devices).
4. **Firestore**: create a database, then deploy the rules: `firebase deploy --only firestore` (uses `firebase.json`).
5. (Optional) Update checker: create document `appConfig/latest` with
   `versionCode` (number), `versionName` (string), `apkUrl` (https URL to the APK, e.g. a GitHub Release asset), `notes` (string).
   Build releases with `./gradlew assembleRelease -PversionCode=2 -PversionName=1.1.0`.

Without `google-services.json` the app still runs: **Explore demo dashboard** shows the owner UI with sample data, and debug
builds can link a worker phone to a local demo site to preview tracking.

## Release signing
```bash
export ONSITE_KEYSTORE=/path/release.jks ONSITE_KEYSTORE_PASSWORD=… ONSITE_KEY_ALIAS=… ONSITE_KEY_PASSWORD=…
./gradlew assembleRelease
```
The in-app updater can only install APKs signed with the same key as the installed app.

## Publishing an update (automated)
```bash
./scripts/release.sh 1.1.0 "What changed"            # build -> GitHub Release -> Firebase appConfig/latest
./scripts/release.sh 1.1.0 "What changed" --dry-run  # preview only
```
Needs, once: the release keystore env vars above, `GOOGLE_APPLICATION_CREDENTIALS` (Firebase service-account JSON, kept
outside git), and `gh auth login`. It refuses to run with uncommitted changes, never lowers the live `versionCode`, and
only updates Firebase after the APK link is confirmed downloadable. Phones self-update within ~15 minutes.

### Even simpler: push a tag, GitHub does it all
```bash
git tag -a v1.1.0 -m "What changed" && git push origin main v1.1.0
```
`.github/workflows/release.yml` builds the signed APK, publishes the release and updates Firebase. One-time secrets
(GitHub repo -> Settings -> Secrets and variables -> Actions, or `gh secret set NAME`):
`GOOGLE_SERVICES_JSON` (base64 of app/google-services.json), `ONSITE_KEYSTORE_BASE64` (base64 of release.jks),
`ONSITE_KEYSTORE_PASSWORD`, `ONSITE_KEY_ALIAS`, `ONSITE_KEY_PASSWORD`, `FIREBASE_SERVICE_ACCOUNT` (the service-account JSON).

## How it works
| Concern | Where |
|---|---|
| Geofence maths (haversine, ray casting, distance-to-edge) | `geo/GeofenceMath.kt` + `src/test/.../GeofenceMathTest.kt` |
| 10-min sampling loop (20–30 min on low battery), Doze heartbeat | `tracking/TrackingService.kt`, `tracking/HeartbeatScheduler.kt` |
| Fused → GPS/NETWORK fallback | `tracking/LocationProvider.kt` |
| Outbox (Room) → WorkManager → Firestore, idempotent UUID doc ids | `data/local/Daos.kt` (`OutboxDao`), `sync/SyncWorker.kt` |
| Alerts + SMS fallback (critical list only, no-data-but-cell) | `tracking/AlertManager.kt`, `sms/SmsAlertSender.kt` |
| Reboot restart from cached pairing | `tracking/BootReceiver.kt`, `core/SecurePrefs.kt` |
| Device Admin + salted SHA-256 PIN | `admin/OnSiteDeviceAdminReceiver.kt`, `core/PinHasher.kt`, `ui/worker/PinScreens.kt` |
| Pairing (QR + manual code), anonymous device auth | `data/remote/WorkerRepository.kt`, `ui/worker/PairingScreen.kt` |
| Owner dashboard | `ui/owner/*` |
| Security rules | `firebase/firestore.rules` |
| Update checker | `update/UpdateChecker.kt`, `ui/UpdatePrompt.kt` |

## Access codes
The first screen asks for one code, which decides what the phone becomes (remembered after that, including across reboots):
- `OWN-XXXX-XXXX-XXXX` → owner dashboard. Create one with **New supervisor? Create an owner account**; it is shown once and later under Settings → Account. Internally it maps to a hidden Firebase email/password login (`data/remote/AccessCodes.kt`).
- `EMP101-7KQ2MX` → worker phone; the code is carried into the pairing step after the consent screen.

Supervisor access on a worker phone: **long-press the round logo** on the "Tracking active" screen, then enter the PIN.

## Location switched off

On ordinary Android installations, OnSite cannot silently enable the system location switch, even with
Device Admin or "Allow all the time" location access. A paired worker phone shows a notification after
location has been off for about one minute while the tracking service is running. Android sleep/battery
restrictions can delay it. Notifications must be allowed; worker setup now offers this optional permission.
The reminder opens Android's location settings. The worker screen also updates immediately and offers
**Turn on location**, using the existing Android approval dialog (or Settings when unavailable).
Re-enabling location clears the reminder, re-registers geofences, and requests a fresh check-in within
the configured tracking hours. Existing supervisor GPS-off/on alerts remain in place.

Device checks: turn location off with the worker screen open and with the app in the background; verify
the status/button and delayed reminder. Restore it before one minute to check cancellation; restore it
after the reminder to check dismissal and a fresh check-in. Also check notifications denied, no Google
Play services, a restart while location is off, off-hours, and unlinking before the reminder is due.
