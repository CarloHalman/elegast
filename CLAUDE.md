# elegast

Private Android dictation app. Quick notes are recorded, transcribed on the phone and exported as markdown.

## Rules that are easy to break

- Two modules. `:core` (Android library) holds recording, transcription, storage, search, export and model handling. `:app` holds the screens and the widget.
- `:app` only uses the public API in `core/src/main/kotlin/nl/elegast/core/` (`Elegast` and its data classes). Never import from `nl.elegast.core.internal`. Anything the screens need goes into the API first.
- `:app` stays thin and plain. A new design replaces it later, so do not put logic there.
- No Google Play services, Firebase, ML Kit, Google speech APIs or analytics. The only network use is the model download.
- The speech engine (sherpa-onnx) is fetched at build time by the `fetchSherpa` task in `core/build.gradle.kts`, pinned by SHA-256. No binary goes into the repository.
- The model is not in the APK. It is downloaded once into the app's no backup storage. The weights file must stay next to the encoder file.
- The default model archive is pinned by size and SHA-256 in `ModelArchive.PINS`: a new default address needs a new pin. Every archive, also a custom or imported one, is held to `UnpackLimits`.
- The voice detector needs blocks of exactly 512 samples. Bigger blocks make it miss pauses.
- The widget opens a transparent activity that starts or stops the recording. Keep it: it also asks for the microphone permission and, after a stop, hosts the tag sheet (it closes when `tagPrompt` is empty and the recording is idle).
- Meeting mode is not built. `start(NoteMode.MEETING)` returns `NOT_SUPPORTED`; the mode a recording starts in is kept on `RecordingState.Recording` and on the note. A nullable `speaker` per line is in the data, and the internal `Diarizer` is an interface without an implementation.
- Room schema files in `core/schemas/` are generated and kept. A schema change needs a new database version and a migration. The versions so far use automatic migrations; `MigrationTest` runs each on SQLite through the JDBC driver and compares it with the newer schema.
- Paragraph splitting and file naming have tuning constants (`Splitting` in `Transcript.kt`). One `Segment` is one paragraph, one train of thought: a silence under `BREATH_MS` never splits, one of `SHORT_GAP_MS` splits when the word before ends a sentence (. ? !), one of `LONG_GAP_MS` always splits. `LiveTranscript.join` uses the same rule. The database column `paragraph_break` is kept but always true.
- Tags: logic is in `TagService` over the `TagStore` interface, so it is tested without a database. Every label is also an alias, and aliases are unique by `Tags.fold` (NFKC, case fold, NFKC), also enforced by the primary key of `tag_aliases`. Do not write alias rows around `TagService`.
- Audio is deleted only by `QueueRunner.cleanupAudio` (limits in `Retention`). Age counts in recording order (`rowid`) and up to the newest note at most, so a clock set wrong never makes fresh audio old. Only notes with status done and text may lose audio: a note without text keeps it, as the audio is all there is. With `keepNoAudio` every such note loses its audio. The raw PCM is deleted once the transcript is saved and the note has a kept audio file, or, with `keepNoAudio`, has text, whichever is saved last; recovery at start deletes one a stopped process left. A failed note keeps its raw PCM and a retry reads it; only a note without raw PCM is decoded from its kept audio.
- The note pipeline (start, stop, recovery, encoding, transcription, retention, delete) is in `NotePipeline`, tested on the JVM with an in memory `NoteDao`. At start, recovery turns any `<id>.pcm`, `<id>.ogg` or `<id>.wav` in the recordings folder without a row into a pending note, so every file named after a note must go when the note is deleted (`NotePipeline.delete` removes all of them, before the row). Kept audio is written as `<name>.part` and renamed once complete. A note whose transcription was cut off twice is marked failed (`attempts` column).
- Background work never crashes the app, also not on a full storage: the engine scope logs a failure, and a failed queue run, recovery included, runs again at the next kick. That run first puts back the rows a failed write left recording or transcribing, without counting an attempt (`NotePipeline.putBackStuck`). A recording does not start below `MIN_FREE_BYTES` free (`StartResult.STORAGE_FULL`).
- The live transcript (`LiveTranscript`) is a preview only: the saved note is always read from the recorded file. The recorder writes each block to the file before the preview sees it, and a preview that fails or falls behind stops itself, never the recording. Every reader, the queue, the preview and the spoken tags, goes through the one `SpeechEngine` (Parakeet is its only implementation; a second engine implements the same interface); never load a second copy. It holds the model for one piece of speech at a time, so a spoken tag or the preview waits for one piece, not a whole note. Lock order: `recordLock` (`Recorder`), `queueLock` (`QueueRunner`), `recognizerLock` (`ParakeetEngine`).
- Export goes only through the system share sheet (`ShareExporter`): one markdown file for one note, else a zip of markdown files and a JSON index. Notes with the same file name get numbered names, so none overwrites another in the zip.
- The recording service calls `startForeground` only when its type changes (`HostStatus.foregroundType`), otherwise it only updates the notification. A recording always holds the microphone type: without it the microphone records silence once the screen is off. When Android ends the data sync time (`onTimeout`) or refuses the foreground or the service start (`ensureRunning`), background work pauses (`Engine.pauseBackgroundWork`), the note being read goes back to the queue uncounted, and the service stops; a recording, retry or model download lifts the pause.
- `stop(withTagStep = true)` is what the screens call. The notification stop button does not ask for tags.

## Building and tests

- Gradle runs with `--max-workers=4`, and `./gradlew --stop` follows a build session. To run it under `flock`, set `GRADLE_LOCK`, which `test.sh` uses.
- `./gradlew test assembleDebug` must pass. The unit tests are plain JVM tests in `core/src/test`.
- The version is set in `app/build.gradle.kts`.
