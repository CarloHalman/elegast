# elegast

Private Android dictation app. Notes and meetings are recorded, transcribed on the phone and exported as markdown.

Read before a change: [docs/architecture.md](docs/architecture.md) for the modules, models, queue, locks, service, widgets and tile. [docs/storage.md](docs/storage.md) for recovery, the database, added parts, limits and export.

## Boundaries

- `:app` only uses the public API of `:core` (`Elegast` and its data classes). Never import from `nl.elegast.core.internal`. What a screen needs goes into the API first.
- `:app` stays thin and plain, without logic. A new design replaces it later.
- No Google Play services, Firebase, ML Kit, Google speech APIs or analytics. The only network use is the model download.
- No binary goes into the repository, except the Gradle wrapper jar and the README picture in `docs/images`. A Gradle update replaces the jar too, and its checksum must match the one Gradle publishes.
- A new default model address needs a new size and SHA-256 pin. Custom model links must be https.
- `MainActivity` is the only exported activity. Never act on extras an outside app can send.

## Where a mistake loses a note

- Do not add an index on `append_to`: the automatic migration would rebuild the notes table and lose text.
- A schema change needs a new database version and a migration. Keep the generated files in `core/schemas/`.
- The open helper factory in `Engine` must stay `SetAsideOpenHelperFactory`, so a damaged database is moved aside and not deleted.
- Lock order: `queueLock`, `recordLock`, `recognizerLock`. Nothing that holds `recordLock` may wait for `queueLock`, or a new recording loses speech. Take `retentionLock` with no other lock held.
- A recording always holds the microphone foreground type. Without it the microphone records silence once the screen is off.
- The live transcript is a preview only. The saved note is always read from the recorded file, and a failing preview never stops the recording.
- Never overwrite the text, title or language of a note with `text_edited` set. The audio limits leave its audio too, and only `keepNoAudio` removes it.
- Only a done note with text may lose its audio, and only a finished note with all its parts done may be deleted by a limit.
- A deleted note must lose every file named after it, before its row. Recovery turns leftover audio into a note again.

## Easy to break

- The voice detector needs blocks of exactly 512 samples. Bigger blocks make it miss pauses.
- Never load a second copy of the speech model. Every reader goes through the one `SpeechEngine`.
- The weights file of the model must stay next to its encoder file.
- Speaker labels never change a word and never hold back the text of a meeting.
- A refused service start (`ensureRunning`) pauses only the queue, not a download. `Engine.pauseBackgroundWork` also cancels a speech model download or import.
- Keep `QuickNoteActivity`: the widgets start through it and it asks for the microphone permission.
- Tile requests go through `TileRequests` inside the process, never through intent extras.
- A recording never shows only in red.

## Building and tests

- `./gradlew test assembleDebug` must pass. The tests run on the JVM: `core/src/test`, and the screen tests in `app/src/test` on Robolectric. See [docs/testing.md](docs/testing.md), also for the bench build.
- Gradle runs with `--max-workers=4`, and `./gradlew --stop` follows a build session. To run it under `flock`, set `GRADLE_LOCK`, which `test.sh` uses.
- The version is set in `app/build.gradle.kts`.
