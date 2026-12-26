#!/usr/bin/env bash
# Runs the unit tests.
# With a JDK 17 or newer, the Android SDK and the Gradle wrapper jar on the machine, it runs ./gradlew there. When
# GRADLE_LOCK names a lock file, Gradle runs under flock on it, so two builds on one machine never run at once.
# Without them, such as on the pull request CI, it skips the tests and says so.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"

have_jdk() {
  local major
  major=$(javac -version 2>&1 | sed -n 's/^javac \([0-9]*\).*/\1/p') || return 1
  [ "${major:-0}" -ge 17 ]
}

have_sdk() {
  local dir
  for dir in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$(sed -n 's/^sdk\.dir=//p' local.properties 2>/dev/null)"; do
    [ -n "$dir" ] && [ -d "$dir/platforms" ] && return 0
  done
  return 1
}

run() {
  if [ -n "${GRADLE_LOCK:-}" ]; then flock "$GRADLE_LOCK" "$@"; else "$@"; fi
}

local_tests() {
  local status=0
  run ./gradlew --max-workers=4 test || status=$?
  if ! ./gradlew --stop >/dev/null; then
    echo "test.sh: could not stop the Gradle daemon" >&2
  fi
  return "$status"
}

if have_jdk && have_sdk && [ -f gradle/wrapper/gradle-wrapper.jar ]; then
  local_tests
else
  # The pull request CI machine has too little memory for an Android build, so the tests run only on a machine with
  # a JDK and the Android SDK. See docs/testing.md.
  echo "test.sh: no JDK 17, Android SDK and Gradle wrapper jar here, so the Android unit tests are skipped"
fi
