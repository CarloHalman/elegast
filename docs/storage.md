# Notes, audio and export

How the app records and reads notes is in [architecture.md](architecture.md).

## The note pipeline

Start, stop, recovery, encoding, transcription, retention and delete are in `NotePipeline`. It is tested on the JVM with an in memory `NoteDao`.

### Files of a note

- The raw recording is `<id>.pcm`. Kept audio is `<id>.ogg`, or `<id>.wav` when the Opus file does not count.
- Kept audio is written as `<name>.part` and renamed once complete. An Opus file only counts when its length (`OggDuration`) matches the raw recording, else the WAV is made from the raw file.
- `<id>.mode` holds the mode, so recovery brings a meeting back as a meeting. It is no audio and starts no note on its own.
- `<id>.append` names the note an added part belongs to, so recovery brings the part back as part of its note.

### Recovery at start

Recovery turns any `<id>.pcm`, `<id>.ogg` or `<id>.wav` in the recordings folder without a row into a pending note. So every file named after a note must go when the note is deleted. `NotePipeline.delete` removes all of them, before the row.

A note whose transcription was cut off twice is marked failed (`attempts` column).

### When the raw recording goes

The raw PCM is deleted once the transcript is saved and the note has a kept audio file, or, with `keepNoAudio`, has text, whichever is saved last. Recovery at start deletes one that a stopped process left. A failed note keeps its raw PCM and a retry reads it. Only a note without raw PCM is decoded from its kept audio.

## Database

- A damaged database file is moved aside (`CorruptDatabase`), never deleted at once. The newest 3 copies are kept, up to the age limit of the audio. The open helper factory of the database in `Engine` must stay `SetAsideOpenHelperFactory`.
- The Room schema files in `core/schemas/` are generated and kept. A schema change needs a new database version and a migration. The versions so far use automatic migrations. `MigrationTest` runs each on SQLite through the JDBC driver and compares it with the newer schema.
- An index on the column `append_to` would make the automatic migration rebuild the notes table and lose text. Do not add one there.

## Added parts

`Elegast.startAppend(noteId)` records more into a done note. The part is its own hidden notes row (`append_to`, since database version 6) with its own audio and transcription job. Once it is read, its paragraphs go after the last paragraph of the note. Earlier text, title and hand edits are never rewritten. A part never runs speakers.

- **Waiting:** a part is read only once its note is done.
- **Failing:** a waiting part whose note failed is marked failed with it, and its audio stays. A retry of the note takes its failed parts along, and a retry of a part its failed note.
- **Order:** the paragraphs of a part are numbered from a block of their own, by its place among the parts (`partFirstIndex`). So a part read late still sorts in recording order, and no paragraph number ever changes.
- **Recovery:** a part row that has no audio left (an interrupted delete) is removed at start, unless it is done and its note is there.
- **One unit:** playback, export, the audio limits and delete treat a note and its parts as one. `Note.audioTrack` keeps an empty place for a recording without audio, so times and part names stay right. The player opens a media player only for the part that plays and the next.

## Hand edits

`Elegast.editText` sets the note flag `text_edited`. From then on a transcription run only marks the note done and never writes its text, title or language. Diarization may only set speakers on such a note.

## Storage limits

`QueueRunner.cleanup` applies the limits (`Retention`): first `NotePipeline.cleanupNotes`, which deletes whole notes, then `NotePipeline.cleanupAudio`, which deletes audio and keeps the text.

Age counts in recording order (`rowid`), from the end of the reading when that is later, and up to the newest note at most. So a clock set wrong never makes fresh audio old.

- **Whole notes:** only a note that is done, with all its parts done, and that was not just recorded or read may be deleted.
- **Audio:** only a note with status done and text may lose audio. A note without text keeps it, as the audio is all there is.
- **No audio kept:** with `keepNoAudio` every note that may lose audio loses it.
- **Edited notes:** the age and size limits leave the audio of a note rewritten by hand (`text_edited`), as that audio is how the text is checked. Only `keepNoAudio` removes it.

## Export

Export goes only through the system share sheet (`ShareExporter`). `Elegast.export(selection, options)` takes one note, a list of ids, a filter or every note, with markdown, audio or both.

- Markdown only gives one file for one note, else a zip of markdown files and a JSON index.
- With audio it is always a zip. The audio files stand next to the markdown files, and the front matter and the JSON name them.
- A note whose audio is gone has none in the export. A note that has only its raw recording gets a WAV made from it (`NotePipeline.startExportAudio`), in a cache folder of that export only, and only while the recording reserve stays free.
- A note that is not transcribed carries its status and a line in the body.
- Notes with the same file name get numbered names, so none overwrites another in the zip.
- The zip is written to a file as a stream, never held in memory.
