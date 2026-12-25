#!/usr/bin/env bash
# Runs the unit tests. Needs a JDK 17 or newer and the Android SDK.
# When GRADLE_LOCK names a lock file, Gradle runs under flock on it, so two builds on one machine never run at once.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"

run() {
  if [ -n "${GRADLE_LOCK:-}" ]; then flock "$GRADLE_LOCK" "$@"; else "$@"; fi
}

status=0
run ./gradlew --max-workers=4 test || status=$?
./gradlew --stop >/dev/null || true
exit $status
