# Features in detail

The short list is in the [README](../README.md). How the app is built is in [architecture.md](architecture.md) and [storage.md](storage.md).

## Recording

The record screen has two buttons: Meeting on the left, Note on the right where the thumb is. Tap to start and tap Stop to end. There is no hold to record. A stopped note just saves, and you open it from the library.

There are two home screen widgets. The 1 wide one starts and stops a note. The 2 wide one starts a note, and its arrow offers Note or Meeting. A quick settings tile starts and stops a note.

An open note can take more: Record more adds a new recording, and its words appear at the end of the note once they are read.

## Transcription

The default model is NVIDIA Parakeet TDT 0.6B v3, which reads 25 languages, English and Dutch among them. Settings also offers Cohere Transcribe 2.0 Nano and Whisper base, or your own link or file. Each note is one language.

Parakeet does not say which language it heard. So a small offline check on the transcript picks English or Dutch, or nothing when unsure.

### Paragraphs

Continuous speech is one paragraph, also across short pauses. A pause of 1.5 seconds starts a new paragraph when the sentence before it has ended, and a pause of 3 seconds always does. Each paragraph has its start time as a header, and in a meeting its speaker.

### Live words

While you record, the words appear on the record screen about once a second, read by the same model. Words that may still change are shown lighter and slanted. With Live words off in Settings, words show only after a pause. This is only a preview: the saved note is always read again from the recording.

### When a transcription fails

A failed transcription keeps the raw recording and the audio, and can be retried. A note whose transcription stopped the app twice is marked failed, so it cannot block the queue.

## Meeting mode

A meeting records like a note. Start it with the Meeting button on the record screen or from the chooser of the 2 wide widget.

After it is stopped, the speakers are told apart on the phone (sherpa-onnx: pyannote segmentation and a WeSpeaker voice model, about 34 MB, fetched at the first meeting). Each paragraph gets a header such as `##### 00:12 · Speaker 2`. A change of speaker starts a paragraph, and the words never change. Speakers are numbered in the order they first speak.

Meetings up to 40 minutes get labels. A longer one, or one the models failed on, is saved without labels and the note says why.

## Library

The library has full text search and filters on date range, mode and language. The text of a note can be edited by hand, and a later transcription never replaces it.

## Storage limits

### Audio

Settings sets the largest total audio size (default 10 GB) and the longest age in whole months (default 6, at least 1). Each can be switched off. After every note and at every start of the app the oldest audio is deleted until both hold. The page shows how much audio is kept, and how much of the size limit that is.

- Only audio goes. The note and its text stay, and the note says its audio is gone.
- A note that still waits for transcription, failed or has no text keeps its audio. The size and age limits also leave the audio of a note you edited by hand.
- Age counts in recording order and never past the newest note, so a phone clock set wrong does not make fresh audio old.
- The switch "Do not keep audio" deletes the audio of every transcribed note, edited notes included, and of a new note as soon as it is transcribed.

### Notes

There are also limits on the size and age of the notes themselves. They are off unless you set them. When one is passed, the oldest notes are deleted with their audio. A note that is still recorded or read is never deleted.

## Export

Export one note, a selection or all notes through the system share sheet, to save them in a folder or send them to an app. Choose text, audio or both.

- Each note is one markdown file with a YAML front matter block, named like `2026-12-25_1407_note_first-words.md`. Each paragraph is a header line such as `##### 00:12` or `##### 00:12 · Speaker 1`, then its text.
- More than one note, or an export with audio, is one zip. It also holds one JSON file for other programs, named like `notes-2026-12-25_1432.json`. Two notes with the same name get a numbered name in the zip.
- When the file cannot be written, the app says why. It also says when a note in it is not transcribed yet and so has no text.

## No lost notes

The recording is written to the file as it goes and synced every 5 seconds. After a crash, a forced stop or a power loss, the next start queues every recording it finds, also one whose database row was lost.

When Android 15 ends the daily time for background work, or does not let the app work in the background, the note being read goes back to the queue. Transcription goes on when you next open the app, record, retry or download a model.

With less than 50 MB of free storage a new recording does not start and the app says so. A full storage never stops the app from opening, and waiting notes go on once space is freed.

Cloud backup is off, so notes that are not exported are gone when the app is uninstalled or the phone is lost. Some phones still copy the app data, notes included, in a transfer from the old phone to a new one.
