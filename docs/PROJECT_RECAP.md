# OnSite: project recap (written 2026-11-28)

Read this first on any new computer. It lists what the app does, what was changed, how to build and test it,
how to ship updates, and what is still left to do.

## 1. What the app is
- **Owner app** (supervisor): sign in with email + password, add sites and workers, see live status, get alerts.
- **Worker app** (worker's phone): paired with a code like `EMP101-7KQ2MX`. Tracks location in the background and reports to Firebase.
- Same APK for both. The first screen decides the role.
- Backend is **Firebase only** (project `onsite-e70ae`, Spark/free plan): Auth, Firestore, Messaging, Crashlytics. There is no server of our own.

## 2. What was changed in this session (commit `15ce10c`, "v1.1.0")
| Area | Change |
|---|---|
| Owner login | Email + password. Email `voletikethan120@gmail.com` is pre-filled. **No password is stored in the code.** Create the account once with "Create an account"; "Forgot password?" sends a Firebase reset email. |
| Map | Safer camera framing (no crash before layout), zoom limited to 3-19 (street level), + / - buttons, view no longer jumps when new pins arrive. |
| Site editor | Simple view first; L2/L3 zones, tolerance and distances are under **Advanced**. Radius and tolerance typed in **m or km** (radius up to 100 km, tolerance up to 50 km) with quick-size chips. "My location" marks the centre of a new circle in one tap. |
| Alerts | One worker entering **L2 or L3 = notification (yellow)**. **Beyond L3 or leaving = critical**, as before. **Two or more different workers crossing out within 10 min = one RED alert** "Possible escape" (30 min cooldown). |
| Live status | From an alert pop-up, a notification tap, or **Get live location now** on the map, the owner asks the worker's phone for an immediate location (skips the 10-min wait). Silent on the worker's phone. |
| Worker management | Owner can add, edit, re-pair, remove, and **Log out worker's phone** (phone stops tracking, wipes itself, returns to start; same code works again). |
| Safety | Log out / re-pair / remove need a confirmation, and the **Action PIN** (Settings -> Action PIN) if the owner has set one. |
| Shift hours | Removed. Every site is tracked all day. |
| Releases | `scripts/release.sh` and `.github/workflows/release.yml` (see section 5). |

## 3. How the important rules work
- **Sampling:** one location every 10 min (20-30 min when battery < 20%). Forced "live" requests skip the wait.
- **Live request mechanism:** the owner app writes `locateRequestAt` on the worker's Firestore doc. The worker's tracking service watches that doc, takes one fix and uploads it.
- **Logout mechanism:** the owner clears `deviceUid` on the worker doc. Firebase then denies that phone's read, which the phone treats as "unlinked" and resets itself.
- **Group red alert:** runs on the **owner's device** (no server), counting incoming crossing alerts. It works while the owner app is syncing (open or in background), not if fully closed. It is stored on that device only.
- **Worker's own Sign out** (on the tracking screen) still needs the supervisor PIN set during worker setup.

## 4. Build, run and test
```bash
./gradlew :app:testDebugUnitTest          # unit tests (all pass)
./gradlew :app:assembleDebug               # debug APKs
```
- APKs: `app/build/outputs/apk/debug/` (`app-arm64-v8a-debug.apk` fits most phones/tablets, `app-universal-debug.apk` fits all).
- Install on a tablet: either enable USB debugging and `adb install -r <apk>`, or copy the APK to the device and open it
  (allow "Install unknown apps"). Gmail blocks `.apk`, so use Google Drive or a USB cable.
- On the device: allow Location "Allow all the time", Notifications, and set Battery to Unrestricted.
- Emulator: launch `onsite34` with `-gpu host`, otherwise it freezes.
- `google-services.json` (in `app/`) is **not in git**. Without it the build runs in demo mode with no Firebase.

## 5. Shipping updates to phones
Phones check Firestore `appConfig/latest` about every 15 min and self-install a higher `versionCode`
(silent on Android 12+ once "install unknown apps" is granted; this is a mandatory setup step for workers).
- **Easiest:** `git tag -a v1.2.0 -m "What changed" && git push origin main v1.2.0`. GitHub Actions builds the signed APK,
  publishes the release, checks the link and updates Firebase.
- **Or by hand:** `./scripts/release.sh 1.2.0 "notes"` (needs the secrets as environment variables).
- **One-time GitHub secrets:** `ONSITE_KEYSTORE_BASE64`, `ONSITE_KEYSTORE_PASSWORD`, `ONSITE_KEY_ALIAS`, `ONSITE_KEY_PASSWORD`,
  `GOOGLE_SERVICES_JSON` (base64), `FIREBASE_SERVICE_ACCOUNT` (JSON).
- **Rules:** `versionCode` must always go up, and updates must be signed with the **same release key** as the first install.
  Keep the keystore and its passwords safe; losing them means installed phones can never be updated.
- A **debug** APK cannot be updated by a release APK (different signing key). Real devices need a release-signed first install.

## 6. Firebase console checklist (nothing in the code does this for you)
1. Authentication -> Sign-in method: enable **Email/Password** and **Anonymous**.
2. Firestore: create the database, then `firebase deploy --only firestore` to publish [firebase/firestore.rules](../firebase/firestore.rules).
3. Optional: edit the "Password reset" email template (Authentication -> Templates).

## 7. Known limits and open items
- Not tested on real devices yet: live location, remote logout, group alert, and the new site editor were only compiled and unit-tested.
- Lint was not run (needs internet to fetch dependencies).
- The owner email is hardcoded as a pre-fill, so workers (same APK) can read it. Remove it in `OwnerRepository.DEFAULT_OWNER_EMAIL` if that matters.
- Action PIN is stored per owner device (set it again on a new device). There is no "clear PIN" option.
- An end-of-shift mass departure will also trigger the group red alert.
- A few texts still say "during your shift" (tracking notification, uninstall-protection message).
- No release signing key or GitHub secrets exist yet, so the first real release has not been done.
- Nothing is pushed to GitHub yet (commit `15ce10c` is local).

## 8. Where things live
| Thing | File |
|---|---|
| Owner sign-in | `ui/owner/LoginScreen.kt`, `data/remote/OwnerRepository.kt` |
| Map | `ui/map/OnSiteMap.kt`, `ui/owner/MapScreen.kt` |
| Site editor | `ui/owner/SiteEditorScreen.kt` |
| Workers, log out, remove | `ui/owner/WorkersScreen.kt`, `ui/owner/OwnerPin.kt` |
| Alert types and levels | `data/local/Entities.kt` (`AlertType`) |
| Group red alert | `data/remote/MassMovementDetector.kt` |
| Tracking, live request, remote logout | `tracking/TrackingService.kt`, `data/remote/WorkerReset.kt` |
| Auto-update | `update/UpdateChecker.kt`, `update/SilentInstaller.kt` |
| Firestore rules | `firebase/firestore.rules` |
| Release automation | `scripts/`, `.github/workflows/release.yml` |

## 9. Later: fully automatic phones (not built)
On a normal phone Android always shows "Install / Cancel" for the first self-update, and on Android 11 or older for every update. Only company-managed phones (Android "device owner") can update, allow all permissions and block uninstall with no taps. Build this when the phones can be factory-reset: scan a setup QR at the Welcome screen, OnSite becomes device owner, then use `DevicePolicyManager` (`setPermissionGrantState`, `setUninstallBlocked`) and silent `PackageInstaller` sessions. The existing `OnSiteDeviceAdminReceiver` is the starting point.
