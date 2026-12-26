# Tests

```
./test.sh
```

It runs the unit tests (`gradle test`). They are JVM tests: no phone or emulator is needed.

## On a machine with a JDK and the Android SDK

With a JDK 17 or newer, the Android SDK and the Gradle wrapper jar, `test.sh` runs `./gradlew` there, with `--max-workers=4`, and stops the Gradle daemon afterwards. When `GRADLE_LOCK` names a lock file, Gradle runs under `flock` on it, so two builds on one machine never run at once.

## Without a JDK

On a machine without a JDK 17, the Android SDK or the wrapper jar, `test.sh` skips the tests, says so and passes. The pull request CI is such a machine: its job has too little memory for an Android build, so the tests do not run there and must pass on a machine that has them before a release.

## Screen tests

The tests in `app/src/test/kotlin/nl/elegast/app/screens` start the real screens and the real activity on the JVM with Robolectric and the Compose test rules. They give the app an in memory `Elegast` (`FakeElegast`), so the speech engine is never loaded. They need the debug app, which holds the test activity of the Compose rules.

Robolectric needs a copy of the Android framework (`android-all`, about 220 MB). It downloads it from Maven Central at the first test run and keeps it in `~/.m2`. So these tests need network access once per machine. The test JVM gets 1 GB of heap and runs one fork.

To run only them: `./gradlew :app:testDebugUnitTest --tests 'nl.elegast.app.screens.*'`.
