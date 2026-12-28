#!/usr/bin/env bash
# Runs the unit tests.
# With a JDK 21 or newer, the Android SDK and the Gradle wrapper jar on the machine, it runs ./gradlew there. When
# GRADLE_LOCK names a lock file, Gradle runs under flock on it, so two builds on one machine never run at once.
# Without them (the pull request CI has none) it runs Gradle in a container from docker/test.Dockerfile instead. The
# container gets a copy of the files that git knows and is removed afterwards.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"

have_jdk() {
  local major
  major=$(javac -version 2>&1 | sed -n 's/^javac \([0-9]*\).*/\1/p') || return 1
  [ "${major:-0}" -ge 21 ]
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

# A container that is already gone is no error, so a failed removal only warns.
remove_container() {
  if ! docker rm -f -v "$name" >/dev/null 2>&1; then
    echo "test.sh: could not remove the container $name" >&2
  fi
}

# Gradle runs in the container at the version and checksum of the wrapper, so the wrapper jar is not needed. The
# files go in through stdin, not a mount: the Docker daemon may sit on another machine or in another container.
container_tests() {
  local props=gradle/wrapper/gradle-wrapper.properties version sha platform
  version=$(sed -n 's/^distributionUrl=.*gradle-\(.*\)-bin\.zip$/\1/p' "$props")
  sha=$(sed -n 's/^distributionSha256Sum=//p' "$props")
  platform=$(sed -n 's/^ *compileSdk = \([0-9]*\)$/\1/p' app/build.gradle.kts core/build.gradle.kts | sort -n | tail -1)
  if [ -z "$version" ] || [ -z "$sha" ] || [ -z "$platform" ]; then
    echo "test.sh: cannot read the Gradle version, its checksum and compileSdk from the Gradle files" >&2
    return 1
  fi

  if ! command -v docker >/dev/null 2>&1; then
    echo "test.sh: no JDK 21 or Android SDK here and no docker either; install one of them" >&2
    return 1
  fi
  # A shell that did not load /etc/environment has no Docker address and no local socket.
  if [ -z "${DOCKER_HOST:-}" ] && [ ! -e /var/run/docker.sock ] && [ -r /etc/environment ]; then
    DOCKER_HOST=$(sed -n 's/^DOCKER_HOST=//p' /etc/environment | tr -d "\"'")
    [ -z "$DOCKER_HOST" ] || export DOCKER_HOST
  fi
  if ! docker info >/dev/null 2>&1; then
    echo "test.sh: cannot reach the docker daemon; set DOCKER_HOST or start docker" >&2
    return 1
  fi

  # The run uses the image id this build gave, so two runs at once never use each other's image. The image stays
  # afterwards as a cache for the next run, under the tag of the newest build. The build gets the docker folder and the
  # Gradle files, so the image can hold the libraries they name.
  local image
  image=$(tar -c docker settings.gradle.kts build.gradle.kts gradle.properties gradle/libs.versions.toml \
      app/build.gradle.kts core/build.gradle.kts \
    | docker build -q -f docker/test.Dockerfile -t elegast-test:ci \
      --build-arg "GRADLE_VERSION=$version" --build-arg "GRADLE_SHA256=$sha" --build-arg "PLATFORM=$platform" -)

  # The trap runs after this function ends, so the name is not local.
  name="elegast-test-$(od -An -N4 -tx1 /dev/urandom | tr -d ' \n')"
  trap remove_container EXIT
  trap 'exit 130' INT TERM
  git ls-files -z --cached --others --exclude-standard | tar --null -T - -c \
    | docker run -i --name "$name" "$image" elegast-run-tests
}

if have_jdk && have_sdk && [ -f gradle/wrapper/gradle-wrapper.jar ]; then
  local_tests
else
  container_tests
fi
