# The image test.sh runs the unit tests in when the machine has no JDK or Android SDK of its own (the pull request CI).
# It holds a JDK 21, the Android SDK packages the build needs and Gradle at the version of the wrapper, so the missing
# wrapper jar does not matter. test.sh reads the build arguments from the Gradle files and passes them in.
#   docker build -f docker/test.Dockerfile --build-arg GRADLE_VERSION=... --build-arg GRADLE_SHA256=... --build-arg PLATFORM=... docker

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
 && /opt/android-sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root=/opt/android-sdk "platforms;android-${PLATFORM}" "build-tools;${BUILD_TOOLS}" \
 && rm -rf /opt/android-sdk/.temp

FROM ${JDK_IMAGE}
# Not root, and the SDK folder is the user's, so Gradle can fetch a package the build asks for that is not here yet.
RUN useradd --create-home --uid 10001 builder
COPY --from=fetch /opt/gradle /opt/gradle
COPY --from=fetch --chown=builder:builder /opt/android-sdk /opt/android-sdk
COPY run-tests.sh /usr/local/bin/elegast-run-tests
ENV ANDROID_HOME=/opt/android-sdk \
    PATH=/opt/gradle/bin:$PATH
USER builder
WORKDIR /home/builder
