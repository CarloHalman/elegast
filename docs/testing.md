# Tests

```
./test.sh
```

It runs the unit tests (`gradle test`). They are JVM tests: no phone or emulator is needed.

## On a machine with a JDK and the Android SDK

With a JDK 21 or newer, the Android SDK and the Gradle wrapper jar, `test.sh` runs `./gradlew` there, with `--max-workers=4`, and stops the Gradle daemon afterwards. When `GRADLE_LOCK` names a lock file, Gradle runs under `flock` on it, so two builds on one machine never run at once.

## In Docker

On any other machine, such as the pull request CI, it needs Docker instead. It builds the image in `docker/test.Dockerfile`: a JDK, the SDK packages for the compile SDK and Gradle at the version of the wrapper, checked against the wrapper's checksum. The wrapper jar is not needed for that.

It copies the files that git knows into a container through stdin, runs the tests there and removes the container. Each run uses the image id its own build gave, so two runs at once never use each other's image. The image stays as a cache for the next run.

It runs three Gradle runs one after another: compile, core tests, app tests. Each run, each app test class (`docker/test-progress.gradle`) and each failed test gets an output line that starts with `--- `, and the CI job log shows those lines with their time, also when a later run is stopped.

It fails when a test fails, when a file cannot be read for the copy, and when Gradle passes without running a single test. The last line before the result counts the test runs over all variants, so a test that runs for debug and release counts twice.

The first run downloads the image parts, the Gradle plugins, the libraries and the speech engine, so it takes a few minutes. Later runs reuse the image and download the libraries again. Set `DOCKER_HOST` when Docker does not sit on the default socket.

## Screen tests

The tests in `app/src/test/kotlin/nl/elegast/app/screens` start the real screens and the real activity on the JVM with Robolectric and the Compose test rules. They give the app an in memory `Elegast` (`FakeElegast`), so the speech engine is never loaded. They need the debug app, which holds the test activity of the Compose rules.

Robolectric needs a copy of the Android framework (`android-all`, about 220 MB). It downloads it from Maven Central at the first test run and keeps it in `~/.m2`. So these tests need network access once per machine. The Docker image holds the version Robolectric asks for already, so a container run does not download it; after a Robolectric update that asks for another version, it downloads that one on each run until `docker/test.Dockerfile` names it. The test JVM gets 1 GB of heap and runs one fork. Robolectric runs the Android of the target SDK 36, and that needs Java 21: on Java 17 every screen test class fails at its start.

To run only them: `./gradlew :app:testDebugUnitTest --tests 'nl.elegast.app.screens.*'`.
