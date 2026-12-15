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

## claude/action-log — change log with undo (proposal 1)

- New screen **History** (clock icon on the events screen), newest first, last 500 entries.
- Logged: moving files into an album, trashing photos/videos from an event, trashing originals
  after keeping compressed copies (events and old videos), deleting old videos completely,
  "don't suggest this place". Not logged: creating compressed copies (nothing of the user's
  changes until originals are trashed), settings changes.
- Undo per entry:
  - trash → restore from the system trash (one Android confirmation). Possible for 30 days,
    the time Android keeps trashed files.
  - originals trashed after compression → restore originals and delete the app's compressed
    copies (otherwise they'd be duplicates); the videos are marked "compression undone" so the
    old-videos rule doesn't pick them again.
  - old video deleted completely → restore the original; the compressed copy is gone for good
    (it was deleted, not trashed).
  - moved into an album → move every file back to the folder it came from (one confirmation),
    no time limit. Each file's previous folder is recorded at the moment of the move.
  - "don't suggest this place" → suggest it again, no time limit.
- An entry can be undone once. If the files are no longer in the trash (emptied, or more than
  30 days), the user gets a message instead.
- The app's own database rows for restored files aren't recreated; a restored video is simply
  back in the gallery and won't be picked by automatic rules again.

## claude/protected-files — protected files (proposal 2)

- Protected = favourites (switch, on by default) + chosen folders (and their subfolders) +
  videos matching chosen video categories ("Protect" switch on each category).
- No per-file "protect" button of its own: marking a photo as favourite in the gallery is the
  per-file protection, and it takes effect immediately (read live from Android).
- Protected files are never pre-selected or changed by automatic rules. The user can still act
  on them by hand in the event review, where they show a lock badge and "Protected" note.
- Protected videos in events start at "Keep original", whatever the categories, the old-videos
  rule or learned choices would suggest.
- The old-videos rule skips protected videos. Changing any protection setting makes the rule
  look at previously skipped videos again.
- Folder choices come from the folders that actually contain photos or videos, with counts.

## claude/screenshot-expiry — screenshots with an expiry (proposal 9)

- A screenshot is a photo whose file name starts with "Screenshot" (Samsung, Pixel and most
  phones) or that SigLIP labelled as a screenshot. Default: older than 30 days
  (Settings → Screenshots, 7–180 days, can be turned off).
- Screenshots with a QR code or barcode (tickets, boarding passes, vouchers) are shown in a
  separate section and are **not** pre-marked. Detection uses Google ML Kit barcode scanning:
  free, the model ships inside the app (adds ~2–3 MB), runs on the phone.
  Screenshots of documents without a code aren't set aside (no reliable signal without text
  recognition).
- Screenshots in events still waiting for review are left to the event review.
- New shared parts, reused by the next branches:
  - **Cleanup review screen**: sections of photos with one-tap remove/keep, "Remove all" and
    "Keep all" per section, tap a photo to view it. **Apply** trashes the marked files (one
    Android confirmation, logged in History) and remembers every unmarked file as "keep", so
    it isn't suggested again by the same rule. Leaving the screen without Apply changes nothing.
  - **"Clean up" card** on the events screen with each rule's count and size, recounted after
    every scan.
  - Table `review_decisions` (database v8) for the "keep" answers.
- Notification at most once a week ("23 old screenshots to review"), on the "Ready for
  review" channel, only when there is something to remove.
- Protected files are never shown.
- Not covered by unit tests (database queries and screens); needs checking on the phone.

## claude/temporary-photos — temporary photos (proposal 10)

- Detected with SigLIP (needs smart detection): new label group "temporary" (parking spot or
  level sign, price tag, products on a shelf, departure board or timetable, whiteboard, photo
  of a computer screen, label or serial number) against ordinary photos. Threshold 0.8. On
  rough test images temporary-looking ones scored 0.86–1.0 and ordinary photos ≤ 0.44; real
  photos will need tuning.
- Receipts and documents are never temporary (a receipt may be needed for a warranty): if
  the content label says "document", the photo is skipped.
- Only photos from the last 90 days are checked, so the first run doesn't analyse the whole
  library. Screenshots are left to their own rule.
- Marking by hand: from any gallery, Share → "Temporary (Media Agent)". Works for photos on the
  phone; photos shared from a cloud app can't be mapped to a file and get a message.
- Expiry: 7 days (1–60) after the photo was taken or marked, whichever is later. Then the
  photos appear on the cleanup review screen, pre-marked, and a notification comes at most
  once a day.
- Protected files and photos in events waiting for review are left out. "Keep" is remembered.
- Database v9 adds media.temporary.

## claude/library-duplicates — duplicates in the whole gallery (proposal 5)

- Every photo gets the same sharpness score and perceptual hash as event photos. This runs in
  the background, newest photos first, as much as fits in each scan pass, so a big library is
  covered over several passes.
- A duplicate is the **same picture**: hashes at most 3 of 64 bits apart and the same
  proportions (a rotated copy counts, a crop doesn't). This catches the camera original plus
  the copy saved from WhatsApp (smaller, recompressed, different date) and identical shots.
  Not merely similar photos: those stay to the event review, where burst detection is looser.
- Speed: hashes are split into four 16-bit parts and only photos sharing a part are compared.
  With at most 3 differing bits a pair always shares a part, so nothing is missed (tested on
  2,000 random photos). Parts shared by over 200 photos (flat black/white images) are skipped.
- Which copy stays: the camera original (folder DCIM/Camera) first, then the highest
  resolution, the sharpest, the oldest. It is shown first in its group marked "Kept" and is
  never removed. The others are pre-marked.
- At most 50 groups per visit to the screen, largest savings first.
- Protected photos are never removed (they can be the kept copy). Photos in events waiting for
  review, and photos the user kept before, aren't suggested.
- Videos aren't covered (no hash for videos).
- Notification at most once a week; can be turned off in Settings → Duplicates.
