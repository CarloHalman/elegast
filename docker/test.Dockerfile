# The image test.sh runs the unit tests in when the machine has no JDK or Android SDK of its own (the pull request CI).
# It holds a JDK 21, the Android SDK packages the build needs and Gradle at the version of the wrapper, so the missing
# wrapper jar does not matter. It also holds every library the debug build and its unit tests load, so a test run
# downloads nothing. test.sh reads the build arguments from the Gradle files and passes them in, and sends the build
# the docker folder and the Gradle files, not the sources.

# eclipse-temurin:21-jdk-noble. Robolectric needs Java 21 to run the Android of SDK 36.
ARG JDK_IMAGE=docker.io/library/eclipse-temurin@sha256:94b1944cddd1829ecf6adec6f7b0dd9eb8727320d91309cf053ee9429baf5630

FROM ${JDK_IMAGE} AS fetch
ARG GRADLE_VERSION
ARG GRADLE_SHA256
ARG PLATFORM
ARG BUILD_TOOLS=36.0.0
# Android command line tools 24.0, from the stable channel of the Android repository.
ARG CMDLINE_TOOLS=17093898
ARG CMDLINE_TOOLS_SHA256=c71a5ad028f8cd0ed744b0876beb0007f93d082a7ba3e215685bb2b6420da9d3
RUN set -eux \
 && apt-get update \
 && apt-get install -y --no-install-recommends unzip \
 && curl -fsSL -o /tmp/gradle.zip "https://services.gradle.org/distributions/gradle-${GRADLE_VERSION}-bin.zip" \
 && echo "${GRADLE_SHA256}  /tmp/gradle.zip" | sha256sum -c - \
 && unzip -q /tmp/gradle.zip -d /opt \
 && mv "/opt/gradle-${GRADLE_VERSION}" /opt/gradle \
 && curl -fsSL -o /tmp/cmdline.zip "https://dl.google.com/android/repository/commandlinetools-linux-${CMDLINE_TOOLS}_latest.zip" \
 && echo "${CMDLINE_TOOLS_SHA256}  /tmp/cmdline.zip" | sha256sum -c - \
 && mkdir -p /opt/android-sdk/cmdline-tools \
 && unzip -q /tmp/cmdline.zip -d /opt/android-sdk/cmdline-tools \
 && mv /opt/android-sdk/cmdline-tools/cmdline-tools /opt/android-sdk/cmdline-tools/latest \
 && yes | /opt/android-sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root=/opt/android-sdk --licenses >/dev/null \
 && /opt/android-sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root=/opt/android-sdk "platforms;android-${PLATFORM}" "build-tools;${BUILD_TOOLS}" platform-tools \
 && rm -rf /opt/android-sdk/.temp

# The Android framework that Robolectric runs the screen tests on, as Robolectric 4.18.1 asks for it for SDK 36. Robolectric
# takes it from the local Maven folder when it is there and downloads it (220 MB) otherwise, also after a Robolectric
# update that asks for another version.
FROM ${JDK_IMAGE} AS robolectric
ARG ANDROID_ALL=16-robolectric-13921718-2-i7
ARG ANDROID_ALL_SHA256=1dbb8f78966631f0483b7e625f279c3b33931de573660645fb2c41d130732a9b
RUN set -eux \
 && dir="/m2/repository/org/robolectric/android-all-instrumented/${ANDROID_ALL}" \
 && jar="$dir/android-all-instrumented-${ANDROID_ALL}.jar" \
 && mkdir -p "$dir" \
 && curl -fsSL -o "$jar" "https://maven-central.storage-download.googleapis.com/maven2/org/robolectric/android-all-instrumented/${ANDROID_ALL}/android-all-instrumented-${ANDROID_ALL}.jar" \
 && echo "${ANDROID_ALL_SHA256}  $jar" | sha256sum -c -

FROM ${JDK_IMAGE}
# Not root, and the SDK folder is the user's, so Gradle can fetch a package the build asks for that is not here yet.
RUN useradd --create-home --uid 10001 builder
COPY --from=fetch /opt/gradle /opt/gradle
COPY --from=fetch --chown=builder:builder /opt/android-sdk /opt/android-sdk
COPY --from=robolectric --chown=builder:builder /m2 /home/builder/.m2
ENV ANDROID_HOME=/opt/android-sdk \
    PATH=/opt/gradle/bin:$PATH
USER builder
WORKDIR /home/builder
# The libraries, the Gradle plugins, the speech engine and the voice model, loaded from the Gradle files alone. The
# Gradle cache keeps them and the compiled build scripts; the files themselves go again. This layer is built again only
# when a Gradle file changes. A module added to settings.gradle.kts needs its Gradle file copied here too.
RUN mkdir -p fetch/gradle fetch/app fetch/core
COPY --chown=builder:builder settings.gradle.kts build.gradle.kts gradle.properties docker/fetch-libraries.gradle fetch/
COPY --chown=builder:builder gradle/libs.versions.toml fetch/gradle/
COPY --chown=builder:builder app/build.gradle.kts fetch/app/
COPY --chown=builder:builder core/build.gradle.kts fetch/core/
RUN cd fetch \
 && gradle --console=plain --no-daemon --max-workers=1 -Dorg.gradle.jvmargs=-Xmx1g -I fetch-libraries.gradle \
      fetchLibraries :core:fetchSherpa :core:fetchVad \
 && cd .. && rm -rf fetch
COPY docker/run-tests.sh /usr/local/bin/elegast-run-tests
