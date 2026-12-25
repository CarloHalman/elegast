# Tests

```
./test.sh
```

It runs the unit tests (`gradle test`). They are plain JVM tests: no phone or emulator is needed.

## On a machine with a JDK and the Android SDK

With a JDK 17 or newer, the Android SDK and the Gradle wrapper jar, `test.sh` runs `./gradlew` there, with `--max-workers=4`, and stops the Gradle daemon afterwards. When `GRADLE_LOCK` names a lock file, Gradle runs under `flock` on it, so two builds on one machine never run at once.

## In Docker

On any other machine, such as the pull request CI, it needs Docker instead. It builds the image in `docker/test.Dockerfile`: a JDK, the SDK packages for the compile SDK and Gradle at the version of the wrapper, checked against the wrapper's checksum. The wrapper jar is not needed for that.

It copies the files that git knows into a container through stdin, runs the tests there and removes the container. Each run uses the image id its own build gave, so two runs at once never use each other's image. The image stays as a cache for the next run.

It fails when a test fails, when a file cannot be read for the copy, and when Gradle passes without running a single test. The last line before the result counts the test runs over all variants, so a test that runs for debug and release counts twice.

The first run downloads the image parts, the Gradle plugins, the libraries and the speech engine, so it takes a few minutes. Later runs reuse the image and download the libraries again. Set `DOCKER_HOST` when Docker does not sit on the default socket.
