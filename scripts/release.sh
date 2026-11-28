#!/usr/bin/env bash
# One-command OnSite release: build a signed APK -> upload to GitHub Releases -> tell Firebase.
# Phones then pick the update up on their own (they poll appConfig/latest every ~15 min).
#
#   ./scripts/release.sh 1.1.0 "Map fixes and live location"
#   ./scripts/release.sh 1.1.0 "notes" --dry-run      # show what would happen, change nothing
#
# One-time setup (secrets stay on this computer, never in git):
#   export ONSITE_KEYSTORE=/path/release.jks ONSITE_KEYSTORE_PASSWORD=... ONSITE_KEY_ALIAS=... ONSITE_KEY_PASSWORD=...
#   export GOOGLE_APPLICATION_CREDENTIALS=/path/firebase-service-account.json
#   (Firebase console -> Project settings -> Service accounts -> Generate new private key)
#   gh auth login            # GitHub CLI, already done if `gh auth status` is green
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION_NAME="${1:-}"; NOTES="${2:-}"; DRY=false
[[ "${3:-}" == "--dry-run" || "${2:-}" == "--dry-run" ]] && DRY=true
[[ "$NOTES" == "--dry-run" ]] && NOTES=""
[[ -n "$VERSION_NAME" ]] || { echo "Usage: $0 <versionName> [\"release notes\"] [--dry-run]"; exit 1; }
[[ "$VERSION_NAME" =~ ^[0-9]+(\.[0-9]+){1,2}$ ]] || { echo "versionName must look like 1.2.0"; exit 1; }

# Always increases (minutes since 2026-01-01), so no counter file to keep in sync and it fits an Int.
VERSION_CODE=$(( ($(date +%s) - 1767225600) / 60 ))
TAG="v${VERSION_NAME}"
REPO="$(gh repo view --json nameWithOwner -q .nameWithOwner)"
APK="app/build/outputs/apk/release/app-universal-release.apk"
URL="https://github.com/${REPO}/releases/download/${TAG}/OnSite-${VERSION_NAME}.apk"

echo "Release  : ${VERSION_NAME} (versionCode ${VERSION_CODE})"
echo "GitHub   : ${REPO} tag ${TAG}"
echo "APK link : ${URL}"
echo "Notes    : ${NOTES:-<none>}"
if $DRY; then echo "(dry run, nothing built, uploaded or changed)"; exit 0; fi

# Phones only accept updates signed with the SAME key as the installed app.
for v in ONSITE_KEYSTORE ONSITE_KEYSTORE_PASSWORD ONSITE_KEY_ALIAS ONSITE_KEY_PASSWORD GOOGLE_APPLICATION_CREDENTIALS; do
  [[ -n "${!v:-}" ]] || { echo "Missing $v (see the setup notes at the top of this script)."; exit 1; }
done
[[ -f "$ONSITE_KEYSTORE" && -f "$GOOGLE_APPLICATION_CREDENTIALS" ]] || { echo "Keystore or service-account file not found."; exit 1; }
git diff --quiet && git diff --cached --quiet || { echo "Uncommitted changes: commit first so the release matches the code."; exit 1; }
gh release view "$TAG" >/dev/null 2>&1 && { echo "Release $TAG already exists. Use a new versionName."; exit 1; }

echo "==> Building signed release"
./gradlew --no-daemon :app:assembleRelease -PversionCode="$VERSION_CODE" -PversionName="$VERSION_NAME"
[[ -f "$APK" ]] || { echo "Build did not produce $APK"; exit 1; }
cp "$APK" "/tmp/OnSite-${VERSION_NAME}.apk"

echo "==> Uploading to GitHub Releases"
gh release create "$TAG" "/tmp/OnSite-${VERSION_NAME}.apk" --title "OnSite ${VERSION_NAME}" --notes "${NOTES:-OnSite ${VERSION_NAME}}"

echo "==> Checking the download link works before telling phones about it"
for i in 1 2 3 4 5; do
  code="$(curl -sIL -o /dev/null -w '%{http_code}' "$URL" || true)"
  [[ "$code" == "200" ]] && break
  echo "  not ready (HTTP $code), retrying..."; sleep 3
done
[[ "$code" == "200" ]] || { echo "Link is not downloadable (HTTP $code). Firebase NOT updated."; exit 1; }

echo "==> Updating Firebase appConfig/latest"
( cd scripts && [[ -d node_modules ]] || npm install --silent --prefix . )
node scripts/publish-config.mjs "$VERSION_CODE" "$VERSION_NAME" "$URL" "${NOTES:-}"
echo "Done. Phones will update within about 15 minutes."
