# Decisions log

Decisions taken while building features without asking, for review before merging.
Each branch builds on the previous one (stacked), in this order:
`claude/keep-date-location` → `claude/action-log` → `claude/protected-files` →
`claude/screenshot-expiry` → `claude/temporary-photos` → `claude/library-duplicates` →
`claude/motion-photos` → `claude/photo-compression`.

## General

- **Scope.** "Points 1, 2, 4, 5, 7, 9, 10" are taken from the feature proposal list (change log,
  protected files, motion photos, duplicates, photo compression, screenshots, temporary photos).
  "Keep location and date for everything we compress" is its own first branch.
- **Stacked branches.** Features depend on each other (every cleanup must skip protected files
  and record what it did in the change log), so each branch starts from the previous one. Each
  branch can be reviewed on its own diff, and merging in order has no conflicts.
- **Base branch** is `claude/initial-app`; the repository has no `main` yet.

## claude/keep-date-location — keep date and GPS of compressed videos

- The original's recording time and GPS are written into the compressed MP4 itself
  (Media3 `InAppMp4Muxer` with `Mp4TimestampData` / `Mp4LocationData`), not only into
  Android's media database. The date then survives copying the file to a computer or cloud.
- The check after compression also requires the recording date to match the original
  (±2 s, MP4 stores whole seconds) and the location to be present when the original had one.
  A copy that fails is not used and the video is retried; the original is never offered for
  the trash.
- After publishing a copy, its "date taken" in Android's media database is set again, because
  publishing triggers a rescan of the file.
- Copies made before this change: their "date taken" is reset to the original's once, on the
  next scan. Their MP4 header and GPS can't be fixed without compressing them again; that is
  left to the user ("Compress again"). Not verified on a device whether Android keeps a
  "date taken" set this way across later rescans of those older copies.
- Photos are covered in the photo compression branch (EXIF kept in place).
