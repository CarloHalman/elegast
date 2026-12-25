# Elegast

A private Android app for dictation. You tap to record, tap again to stop, and the phone turns the speech into text by itself. Nothing leaves the phone, except the one download of the speech model.

```
home screen widget or app button
        |  tap
        v
  record 16 kHz mono  -->  Opus audio kept in the app
        |  tap to stop
        v
  tag sheet (5 seconds, then it closes)
        v
  find speech (Silero)  -->  read it (Parakeet, on the phone)
        |
        v
  timed paragraphs in a local database  -->  search, filter by tag, export as markdown and JSON
```

## Quick start

On a computer with a JDK 17 or newer and the Android SDK:

```
./gradlew assembleDebug
```

The first build downloads the speech engine library (about 58 MB) and checks its checksum. The debug app is then in `app/build/outputs/apk/debug/`. Install it on a phone, open it, then open Settings and press Download. The model is about 466 MB to download and about 640 MB once unpacked. Until it is there, notes are recorded and wait.

## Features

- Quick note: tap the widget or the big button to start, tap again to stop. No hold to record.
- Transcription on the phone with NVIDIA Parakeet TDT 0.6B v3 (English and Dutch among 25 languages). Each note is one language.
- Live transcript: while you record, each finished sentence appears on the record screen, read by the same model. It is only a preview: the saved note is always read again from the recording.
- Continuous speech is one paragraph, also across short pauses. A pause over 5 seconds starts a new paragraph. Each paragraph has its start time (and later its speaker) as a header.
- Language: the speech model gives none, so a small offline check on the transcript picks English or Dutch, or nothing when unsure.
- Tags: a tag has a label, an about text and aliases. Its label is also an alias. Aliases are unique over all tags, compared case insensitively with accents kept. A word resolves to the tag with that exact label, else to the tag holding it as an alias, else it makes a new tag. Typed, picked and spoken words all resolve the same way.
- Tag step: starting a new quick note while it is open closes it without tags and records at once. When a quick note is stopped, a sheet offers a text box (words split on spaces and commas), the existing tags and a speak button. It closes and saves without tags after 5 seconds without a touch. After a widget stop the sheet shows over the home screen, hosted by the transparent activity.
- Tag page (Settings, Tags): new tags, rename, about text, aliases, merging two tags and deleting a tag. Deleting asks first and takes the tag off its notes; the notes and their text stay.
- Library: full text search, date range, mode and tag filter (a note matches any chosen tag). A failed transcription keeps the raw recording and the audio and can be retried. A note whose transcription stopped the app twice is marked failed, so it cannot block the queue.
- Audio retention: Settings sets the largest total audio size (default 10 GB) and the longest age in whole months (default 6, at least 1), each can be switched off. A "keep no audio" switch deletes the audio of a note as soon as it is transcribed. After every note and once a day the oldest audio is deleted until both hold. Age counts in recording order and never past the newest note, so a phone clock set wrong does not make fresh audio old. Only audio goes: the note, text and tags stay, and the note says its audio is gone. A note that still waits for transcription, failed or has no text keeps its audio. The page shows how much audio is kept, and how much of the size limit that is.
- Export one note, a selection or all notes through the system share sheet, to save them in a folder or send them to an app: one markdown file per note with a YAML front matter block (including `tags`), and for more than one note a zip that also holds one JSON file for other programs, named like `notes-2026-12-25_1432.json`. Each paragraph is a header line such as `##### 00:12` or `##### 00:12 · Speaker 1`, then its text. The note file name looks like `2026-12-25_1407_quick_first-words.md`. Two notes with the same name get a numbered name in the zip. When the file cannot be written, the app says why, and it says when a note in it is not transcribed yet and so has no text.
- Settings: model status, download, delete, import from a file, audio limits, tags.
- No lost notes: the recording is written to the file as it goes and synced every 5 seconds. After a crash, a forced stop or a power loss, the next start queues every recording it finds, also one whose database row was lost. When Android 15 ends the daily time for background work, or does not let the app work in the background, the note being read goes back to the queue and transcription goes on at the next recording, retry or model download. With less than 50 MB of free storage a new recording does not start and the app says so; a full storage never stops the app from opening, and waiting notes go on once space is freed. Cloud backup is off, so notes that are not exported are gone when the app is uninstalled or the phone is lost. Some phones still copy the app data, notes included, in a transfer from the old phone to a new one.

It does not do meeting mode with speakers yet. The data already has the mode and a speaker field per line.

## Configuration

- Model address: Settings, default is the official sherpa-onnx release archive.
- `elegastAbis`: Gradle property, default `arm64-v8a`. Use `arm64-v8a,x86_64` to also run on an x86_64 emulator.

## Layout

- `core`: the library with recording, transcription, storage, search, export and model handling. Its public API is the `Elegast` interface.
- `app`: the screens and the widget. It only uses the `core` API.
- `docker`: the image `test.sh` runs the unit tests in when the machine has no JDK or Android SDK. It is a top level folder so the image build context stays small.

## Tests

```
./test.sh
```

It runs the unit tests (`gradle test`). On a machine with a JDK 17 or newer, the Android SDK and the Gradle wrapper jar it runs `./gradlew` there, under `flock` when `GRADLE_LOCK` names a lock file. On any other machine, such as the pull request CI, it needs Docker instead. It builds the image in `docker/test.Dockerfile` (a JDK, the SDK packages for the compile SDK and Gradle at the version of the wrapper), copies the files that git knows into a container, runs the tests there and removes the container. The wrapper jar is not needed for that. The first run downloads the image parts, the Gradle plugins, the libraries and the speech engine, so it takes a few minutes. Later runs reuse the image and download the libraries again. Set `DOCKER_HOST` when Docker does not sit on the default socket.

## Licence

No licence: all rights reserved.

Written by Claude Sonnet 5.5
