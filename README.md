# <img src="docs/images/icon.svg" width="40" align="center" alt=""> Elegast

[![Tests](https://github.com/CarloHalman/elegast/actions/workflows/tests.yml/badge.svg)](https://github.com/CarloHalman/elegast/actions/workflows/tests.yml)

A private Android app for dictation. You tap to record, tap again to stop, and the phone turns the speech into text by itself. Your recordings and notes stay on the phone unless you export them. The app uses the network only to download its models.

It needs Android 10 or newer and is tested on a Google Pixel 9a.

<p align="center">
  <img src="docs/images/recording.webp" width="300" alt="The record screen while a note is recorded. The words appear as they are spoken, each line with its time, and the oldest lines fade. Below them are the sound bars, the timer and the Stop button.">
</p>

## How it works

```
home screen widget or app button
        |  tap
        v
  record 16 kHz mono  -->  Opus audio kept in the app
        |  tap to stop
        v
  find speech (Silero)  -->  read it (the model you chose, on the phone)
        |
        v
  timed paragraphs in a local database  -->  search, filter, export as markdown and JSON
```

## Quick start

On a computer with a JDK 21 or newer and the Android SDK:

```
./gradlew assembleDebug
```

The first build downloads the speech engine library (about 58 MB) and checks its checksum. The debug app is then in `app/build/outputs/apk/debug/`. Install it on a phone, open it, then open Settings, Transcription models, and download a model. Parakeet, the default, is about 466 MB to download and about 640 MB once unpacked. Until a model is there, notes are recorded and wait.

## Features

More on each is in [docs/features.md](docs/features.md).

- **Record:** tap Note or Meeting to start, and tap Stop to end.
- **Shortcuts:** two home screen widgets and a quick settings tile start and stop a note.
- **Choose your own model:** the phone does the transcription, with the model you pick in Settings. Three are offered, and you can add your own from a link or a file.
  - We use and test with [Parakeet TDT 0.6B v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) by NVIDIA (CC BY 4.0). It is the default and reads 25 languages, English and Dutch among them.
  - Also offered: [Cohere Transcribe 2.0 Nano](https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano) and [Whisper base](https://huggingface.co/openai/whisper-base).
- **Live words:** the words appear while you record. A switch in Settings turns this off.
- **Meeting mode:** a meeting of up to 40 minutes gets a speaker label on each paragraph.
- **Paragraphs:** the timing of your speech is used to split the text into paragraphs, and each one has its start time.
- **Record more:** a new recording can be added to a note that is done.
- **Edit:** the text of a note can be changed by hand.
- **Library:** full text search, with filters on date, mode and language.
- **Export:** one note, a selection or all notes as markdown, audio or both, through the share sheet.
- **Storage limits:** the oldest audio is deleted over a size or an age you set, and the text stays. Limits on whole notes are off by default.
- **Recovery:** a recording that was cut off by a crash or a power loss is found and transcribed at the next start.

It does not sync or back up your notes, and it has no account and no analytics.

## Configuration

In the app, under Settings:

- Transcription models: which model reads your notes. The models come from the official sherpa-onnx releases on GitHub. A link of your own must start with `https://`, such as `https://example.com/model.tar.bz2`.
- Language: the language you speak, for the models that need to be told.
- Live words: show words while you speak.
- Storage: the limits on audio and notes. Audio starts at 10 GB and 6 months.

For a build:

- `elegastAbis`: Gradle property with the processor types to build for, default `arm64-v8a`. To also run on an x86_64 emulator:

```
./gradlew assembleDebug -PelegastAbis=arm64-v8a,x86_64
```

## Tests

```
./test.sh
```

It needs no phone or emulator, only a JDK 21 or newer and the Android SDK (compile SDK 36). When one of those two is missing, it runs the tests in Docker instead. More in [docs/testing.md](docs/testing.md).

GitHub runs the same tests after each publish to `main` and on pull requests. The badge at the top links to the runs.

## Questions and problems

Ask a question or report a problem in the [Issues](https://github.com/CarloHalman/elegast/issues) on GitHub.

## Licence

Apache License 2.0, see [LICENSE](LICENSE).

Written by Claude Opus 5.5 and Claude Sonnet 5.5
