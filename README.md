# Elegast

A private Android app for dictation. You tap to record, tap again to stop, and the phone turns the speech into text by itself. Nothing leaves the phone, except the one download of the speech model.

```
home screen widget or app button
        |  tap
        v
  record 16 kHz mono  -->  Opus audio kept in the app
        |  tap to stop
        v
  find speech (Silero)  -->  read it (Parakeet, on the phone)
        |
        v
  timed paragraphs in a local database  -->  search, filter, export as markdown and JSON
```

## Quick start

On a computer with a JDK 21 or newer and the Android SDK:

```
./gradlew assembleDebug
```

The first build downloads the speech engine library (about 58 MB) and checks its checksum. The debug app is then in `app/build/outputs/apk/debug/`. Install it on a phone, open it, then open Settings and press Download. The model is about 466 MB to download and about 640 MB once unpacked. Until it is there, notes are recorded and wait.

## Features

- Two buttons on the record screen: Meeting on the left, Note on the right where the thumb is. Tap to start, tap Stop to end. No hold to record. A stopped note just saves; open it from the library. Two widgets: a 1 wide note toggle, and a 2 wide one that starts a note (the arrow offers Note or Meeting). A quick settings tile toggles a note.
- Transcription on the phone with NVIDIA Parakeet TDT 0.6B v3 (English and Dutch among 25 languages). Each note is one language.
- Live transcript: while you record, the words appear on the record screen about once a second, read by the same model. Words that may still change are shown lighter and slanted, and a switch in Settings (Live words) turns this off, so words show only after a pause. It is only a preview: the saved note is always read again from the recording.
- Continuous speech is one paragraph, also across short pauses. A pause over 5 seconds starts a new paragraph. Each paragraph has its start time (and later its speaker) as a header.
- Language: the speech model gives none, so a small offline check on the transcript picks English or Dutch, or nothing when unsure.
- Library: full text search, date range, mode and language filter. A failed transcription keeps the raw recording and the audio and can be retried. A note whose transcription stopped the app twice is marked failed, so it cannot block the queue.
- Audio retention: Settings sets the largest total audio size (default 10 GB) and the longest age in whole months (default 6, at least 1), each can be switched off. A "keep no audio" switch deletes the audio of a note as soon as it is transcribed. After every note and at every start of the app the oldest audio is deleted until both hold. Age counts in recording order and never past the newest note, so a phone clock set wrong does not make fresh audio old. Only audio goes: the note and its text stay, and the note says its audio is gone. A note that still waits for transcription, failed or has no text keeps its audio. The page shows how much audio is kept, and how much of the size limit that is.
- Export one note, a selection or all notes through the system share sheet, to save them in a folder or send them to an app: one markdown file per note with a YAML front matter block, and for more than one note a zip that also holds one JSON file for other programs, named like `notes-2026-12-25_1432.json`. Each paragraph is a header line such as `##### 00:12` or `##### 00:12 · Speaker 1`, then its text. The note file name looks like `2026-12-25_1407_note_first-words.md`. Two notes with the same name get a numbered name in the zip. When the file cannot be written, the app says why, and it says when a note in it is not transcribed yet and so has no text.
- Settings: model status, download, delete, import from a file, audio limits.
- No lost notes: the recording is written to the file as it goes and synced every 5 seconds. After a crash, a forced stop or a power loss, the next start queues every recording it finds, also one whose database row was lost. When Android 15 ends the daily time for background work, or does not let the app work in the background, the note being read goes back to the queue and transcription goes on at the next recording, retry or model download. With less than 50 MB of free storage a new recording does not start and the app says so; a full storage never stops the app from opening, and waiting notes go on once space is freed. Cloud backup is off, so notes that are not exported are gone when the app is uninstalled or the phone is lost. Some phones still copy the app data, notes included, in a transfer from the old phone to a new one.

- Meeting mode: the Meeting button on the record screen or the chooser of the 2 wide widget. It records like a note. After it is stopped, the speakers are told apart on the phone (sherpa-onnx: pyannote segmentation and a WeSpeaker voice model, about 34 MB, fetched at the first meeting) and each paragraph gets a header such as `##### 00:12 · Speaker 2`. A change of speaker starts a paragraph; the words never change. Speakers are numbered in the order they first speak. Meetings up to 40 minutes get labels; a longer one, or one the models failed on, is saved without labels and the note says why.

## Configuration

- Model address: Settings, default is the official sherpa-onnx release archive.
- `elegastAbis`: Gradle property, default `arm64-v8a`. Use `arm64-v8a,x86_64` to also run on an x86_64 emulator.

## Layout

- `core`: the library with recording, transcription, storage, search, export and model handling. Its public API is the `Elegast` interface.
- `app`: the screens, the widgets and the tile. It only uses the `core` API.
- `docker`: the image `test.sh` runs the unit tests in when the machine has no JDK or Android SDK. It is a top level folder so the image build context stays small.
- `docs`: longer notes that this README links to.

## Tests

```
./test.sh
```

It needs a JDK 21 or newer, the Android SDK and the Gradle wrapper jar, or else Docker.

Without one of those three it runs the tests in Docker, as the pull request CI does. More in [docs/testing.md](docs/testing.md).

## Licence

No licence: all rights reserved.

Written by Claude Opus 5.5 and Claude Sonnet 5.5
