#!/usr/bin/env bash
# Build OnSite inside Docker. Usage:
#   ./docker-build.sh                      -> unit tests + debug APK
#   ./docker-build.sh assembleRelease      -> any Gradle task(s)
set -euo pipefail
cd "$(dirname "$0")"
IMAGE=onsite-android-build:35

if ! docker image inspect "$IMAGE" >/dev/null 2>&1; then
  docker build -t "$IMAGE" docker/
fi

TASKS=("$@")
[ ${#TASKS[@]} -eq 0 ] && TASKS=(testDebugUnitTest assembleDebug)

# Gradle cache lives in a named volume so dependencies download only once.
docker run --rm \
  -u "$(id -u):$(id -g)" \
  -e HOME=/tmp \
  -v onsite-gradle-cache:/gradle-cache \
  -v "$PWD":/workspace \
  "$IMAGE" ./gradlew --no-daemon "${TASKS[@]}"

echo
echo "APK(s):"
find app/build/outputs/apk -name '*.apk' 2>/dev/null || true
