# Tests

```
./test.sh
```

It runs the unit tests (`gradle test`). They are JVM tests: no phone or emulator is needed.

On GitHub, `.github/workflows/tests.yml` runs `./test.sh` on the runner, which has a JDK 21 and the SDK, so it takes the first way below.

## On a machine with a JDK and the Android SDK

With a JDK 21 or newer and the Android SDK, `test.sh` runs `./gradlew` there, with `--max-workers=4`, and stops the Gradle daemon afterwards. When `GRADLE_LOCK` names a lock file, Gradle runs under `flock` on it, so two builds on one machine never run at once.

## In Docker

On any other machine, such as the pull request CI, it needs Docker instead. It builds the image in `docker/test.Dockerfile`: a JDK, the SDK packages for the compile SDK and Gradle at the version of the wrapper, checked against the wrapper's checksum. The build gets only the `docker` folder and the Gradle files, and loads every library of the debug build and its unit tests into the image (`docker/fetch-libraries.gradle`), with the speech engine and the voice model, so a test run downloads nothing.

It copies the files that git knows into a container through stdin, runs the tests there and removes the container. Each run uses the image id its own build gave, so two runs at once never use each other's image. The image stays as a cache for the next run.

It runs two Gradle runs one after another: first all compiling, then the core and the app tests. Each run, the tests of each module and each app test class (`docker/test-progress.gradle`) and each failed test get an output line that starts with `--- `, and the CI job log shows those lines with their time, also when a later run is stopped.

It fails when a test fails, when a file cannot be read for the copy, and when Gradle passes without running a single test. The last line before the result counts the test runs over all variants, so a test that runs for debug and release counts twice.

The first run builds the whole image, so it takes several minutes. Later runs reuse it and download nothing. A change to a Gradle file builds only the library part of the image again, which downloads the libraries once. Set `DOCKER_HOST` when Docker does not sit on the default socket.

## Screen tests

The tests in `app/src/test/kotlin/nl/elegast/app/screens` start the real screens and the real activity on the JVM with Robolectric and the Compose test rules. They give the app an in memory `Elegast` (`FakeElegast`), so the speech engine is never loaded. They need the debug app, which holds the test activity of the Compose rules.

Robolectric needs a copy of the Android framework (`android-all`, about 220 MB). It downloads it from Maven Central at the first test run and keeps it in `~/.m2`. So these tests need network access once per machine. The Docker image holds the version Robolectric asks for already, so a container run does not download it; after a Robolectric update that asks for another version, it downloads that one on each run until `docker/test.Dockerfile` names it. The test JVM gets 1 GB of heap and runs one fork. Robolectric runs the Android of the target SDK 36, and that needs Java 21: on Java 17 every screen test class fails at its start.

To run only them: `./gradlew :app:testDebugUnitTest --tests 'nl.elegast.app.screens.*'`.

## Bench build

The `bench` build type is debug plus `src/bench`, with the same application id and signing. It times every reading and has a bench screen in Settings. Build it with `./gradlew :app:assembleBench`.

Its code is only in `core/src/bench` and `app/src/bench`. Debug and release have an empty `BenchSeam.kt`. The part of `core/src/bench/.../bench` that needs no phone is also compiled into the debug unit tests, because the Android Gradle plugin builds unit tests for debug only.
