# How the app is built

How notes are kept, limited and exported is in [storage.md](storage.md). The tests and the bench build are in [testing.md](testing.md).

## Modules and folders

- `core`: an Android library with recording, transcription, storage, search, export and model handling. Its public API is in `core/src/main/kotlin/nl/elegast/core/`: the `Elegast` interface and its data classes. Everything in `nl.elegast.core.internal` is private to the module.
- `app`: the screens, the widgets and the tile. It only uses the public API of `core`, so anything a screen needs goes into that API first. It stays thin and plain, without logic, so that a new design can replace it.
- `docker`: the image `test.sh` runs the unit tests in when the machine has no JDK or Android SDK. It is a top level folder so the image build context stays small.
- `docs`: longer notes that the README and CLAUDE.md link to.

The app uses no Google Play services, Firebase, ML Kit, Google speech APIs or analytics. The only network use is the download of the models.

## Speech engine and models

The speech engine (sherpa-onnx) is fetched at build time by the `fetchSherpa` task in `core/build.gradle.kts`, pinned by SHA-256.

The model is not in the APK. It is downloaded once into the app's no backup storage. The weights file must stay next to the encoder file.

Models are described in `ModelRegistry` (`Models.kt`): id, name, languages, address, archive size and hash, files to keep, engine kind. Each installed model has its own folder under `models/`, named after its id, so an installed model stays where it is when another is added. One active id is in the settings and the engine loads the active model. A new model is one registry entry. A new engine kind also needs a branch in `SherpaEngine`.

### Limits on a download

- The archive of a registry model is pinned by size and SHA-256 in its description. A new default address needs a new pin.
- Every archive, also a custom or imported one, is held to `UnpackLimits`.
- A download is held to `DownloadLimits`: the pinned size, or `UnpackLimits.totalBytes` for a custom link. The recording reserve stays free while it runs.
- A speaker model file is held to its pinned size the same way.
- A custom model link must be https. `SettingsStore.setModelUrl` refuses anything else.

### Speech language

`Elegast.setSpeechLanguage(code?)` sets the language, and null means the phone language. A change applies from the next note. `SpeechLanguage.forModel` in `Models.kt` picks what a model is told:

- Cohere gets the setting, else the phone language, else English.
- Whisper gets a language only when one is chosen, and otherwise detects it.
- Parakeet always detects it (`ModelInfo.takesLanguage` is false).

## Recording and hearing speech

The recorder opens `VOICE_RECOGNITION` first and falls back to `MIC`, for a microphone that is far away. `AutoGain` lifts quiet speech before the voice detector and the speech model see it, never in the saved file.

The Silero voice detector needs blocks of exactly 512 samples. Bigger blocks make it miss pauses. `SmoothedCutter` cuts pieces from its raw yes or no, with a pre-roll, an onset and a hangover.

Every value is in `AudioTuning` (`Tuning.kt`), read when a recording or a file reading starts.

## Paragraphs

One `Segment` is one paragraph, one train of thought. The tuning constants are in `Splitting` in `Transcript.kt`:

- A silence under `BREATH_MS` never splits.
- A silence of `SHORT_GAP_MS` splits when the word before it ends a sentence (. ? !).
- A silence of `LONG_GAP_MS` always splits.

`LiveTranscript.join` uses the same rule. The database column `paragraph_break` is kept but always true.

## Reading notes

Every reader, the queue and the live preview, goes through the one `SpeechEngine`. `SherpaEngine` builds the recogniser of the active model, and a different kind of engine implements the same interface. Never load a second copy. The engine holds the model for one piece of speech at a time, so the preview waits for one piece and not for a whole note.

A note is read by the model that was active when its reading started (`NoteModel`). A switch halfway puts the note back in the queue, to be read again from the start. The model load at record start (`warmUp`) does nothing while a note is read, so it never swaps the model or language under it.

### Locks

The order is `queueLock` (`QueueRunner`), then `recordLock` (`Recorder`), then `recognizerLock` (`SherpaEngine`).

`queueLock` is held while notes are read, so nothing that holds `recordLock` may wait for it: a new recording would wait too and lose speech. `retentionLock` (`QueueRunner`) is taken with no other lock held and comes before `recordLock`.

### Failures

Background work never crashes the app, also not on a full storage. The engine scope logs a failure, and a failed queue run, recovery included, runs again at the next kick. That run first puts back the rows a failed write left recording or transcribing, without counting an attempt (`NotePipeline.putBackStuck`).

A recording does not start below `MIN_FREE_BYTES` free (`StartResult.STORAGE_FULL`).

## Live transcript

`LiveTranscript` is a preview only: the saved note is always read from the recorded file. The recorder writes each block to the file before the preview sees it. A preview that fails or falls behind stops itself, never the recording.

While a piece of speech is open, `LiveReader` re-reads its newest seconds about once a second (`transcribeLive`, values in `LiveTuning`, locking in `WordLocker`):

- A word is locked when two reads in a row agree on it and it is old enough. Locked words never change.
- The tail is shown as `liveTentative`.
- After three slow re-reads in a row, or with the Settings switch `liveWords` off, the preview reads at pauses only.
- The reads go through the same engine lock one piece at a time, with a rest between them.

## Meeting mode

There are two note modes, NOTE and MEETING, and no tags. The record screen has two start buttons, Meeting on the left and Note on the right, and one Stop button across both while recording. The widgets, the tile and `QuickNoteActivity` start a note, and the chooser of the 2 wide widget offers both. The mode a recording starts in is kept on `RecordingState.Recording` and on the note.

A meeting is read like any note, but `NotePipeline.transcribe` first asks a `Diarizer` (`SherpaDiarizer` over `SpeakerModels`, files pinned in `SpeakerModelRegistry`) for the speaker turns. `SpeakerMerge` gives each word the turn it overlaps most and starts a paragraph at each change of speaker. Speakers only decide the `speaker` field and where a paragraph ends, never a word.

- A diarizer that fails, is missing its models or meets a meeting over `SpeakerTuning.MAX_MEETING_MS` never holds the text back. The note is saved without labels and its `error` says why.
- The queue leaves a meeting waiting while the speaker models download, and starts the download itself when they are missing.
- A meeting whose earlier reading was cut off (`attempts` above 0) skips the speakers, so a crash in them never stops its words twice.

## Recording service and pauses

The recording service calls `startForeground` only when its type changes (`HostStatus.foregroundType`). Otherwise it only updates the notification. A recording always holds the microphone type: without it the microphone records silence once the screen is off.

The app asks for no notification permission, so the foreground notification and its stop button are not shown.

What happens when Android stops or refuses the work:

| What Android does | What the app does |
|---|---|
| It ends the data sync time (`onTimeout`) or refuses the data sync foreground | `Engine.pauseBackgroundWork` pauses the queue and cancels a speech model download or import. The note being read goes back to the queue uncounted. The service stops, unless a recording runs. |
| It refuses the service start (`ensureRunning`) that a queue run asks for | Only the queue pauses. A download goes on. |
| It refuses the service start (`ensureRunning`) at the start of a download or import | Nothing pauses. The download or import goes on without the service. |
| It refuses the microphone foreground | The start of the recording is cancelled. Nothing pauses. |

A paused queue reads no note, but a queue run still encodes waiting audio. A screen of the app that becomes visible (`QueueRunner.goOnIfPaused`), a recording, a retry or a model download or import lifts the pause. A model download that the pause cancelled stays cancelled, and the next one goes on from its part file.

## Widgets and the tile

The recording state reaches both widgets and the tile through `HomeWidgets.update`. A stopped recording just saves, and the library opens it. A recording never shows only in red: it is orange with a stop square and the time.

### Widgets

- The widgets open a transparent activity (`QuickNoteActivity`, the kind of note in `EXTRA_MODE`) that starts or stops the recording. It also asks for the microphone permission, so it has to stay. After a stop it closes at once.
- `QuickNoteWidget` is the 1 wide note toggle.
- `NoteWidget` is the 2 wide one. Its big part starts a note. Its arrow opens `WidgetChooserActivity`, a floating chooser with Note and Meeting that starts the picked kind at once. No pick is kept.
- The idle `QuickNoteWidget` has no background, so its colours follow the home screen wallpaper and not the phone theme. It has two fixed layouts, `widget_quick_note_on_dark` and `widget_quick_note_on_light`. `HomeWidgets.follow` listens for a new wallpaper while the app runs. Otherwise the 30 minute widget update picks it up.

### Tile

A microphone service may only start from a visible screen. So `QuickNoteTileService` puts its request in the in process holder `TileRequests` and opens `MainActivity` with no extras and the action `TileRequests.ACTION`.

- Only that start takes the request. Any other start drops it.
- A screen made again from its saved state keeps its first intent. So it takes only a request posted after that state was saved, such as a tile tap after Android ended the app. An older one waits for the tile's own start.
- An untaken request expires after 3 seconds. This is counted on `AppClock.elapsed` (time since boot), so a changed phone clock moves neither the expiry nor the saved time.
- `MainActivity` is the only exported activity and reads no extras. Never act on extras an outside app can send.
- While the note screen holds an unsaved edit, a tile request opens on top of it and never clears it.
