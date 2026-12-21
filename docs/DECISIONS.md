# Decisions log

Decisions taken while building features without asking, for review before merging.
Status: all branches below were reviewed and approved, and `claude/initial-app` (the default
branch) was fast-forwarded to the last one, `claude/ui-redesign`.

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

- New screen **History** (Clean up tab → History; originally a clock icon on the events screen), newest first, last 500 entries.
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
  - **Cleanup suggestions** with each rule's count and size, recounted after every scan. First a
    card on the events screen; since the UI redesign, the "Suggestions" list in the Clean up tab.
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

## claude/motion-photos — slim old motion photos (proposal 4)

- Motion photos are found by reading only the start (256 KB, for Google's XMP) and the end of
  each JPEG; for Samsung's own format, whose marker sits before the video, up to 12 MB of the
  end are read, but only for files with Samsung's trailer. Detection runs in the background.
- Removing the video: everything before the video is kept byte for byte (EXIF with date and
  GPS, XMP, the picture, an HDR gain map if any); the motion flag in XMP is switched from "1"
  to "0" without changing any header's length. Samsung's trailer after the picture (which
  holds the video and a few Samsung-only tags) goes with it.
- Default: motion photos older than 3 months (0–24, Settings → Motion photos). Favourites are
  protected and stay moving; protection settings are respected as everywhere else.
- **In place**, not a new file: same name, album, date, favourite flag, no duplicate in Google
  Photos backups from a "new" file. This needs Android's write confirmation once per Apply.
  This does the work while the user is in the app (Android can't grant write access to a
  background job), which is fine since removing the video takes milliseconds per photo.
- Safety per file: the full original is read in its "original" variant (otherwise Android
  hands out a copy without GPS, and writing it back would lose the location). It is kept as a
  backup in the app's private folder, the new version is checked (readable, same picture size,
  same date taken, same GPS, smaller), and only then is the file overwritten. If writing fails,
  the original is written back. Files that don't pass are left unchanged and not suggested again.
- Undo from History for **7 days**, by writing the backups back. After 7 days the backups are
  deleted, and only then is the space really freed. (Trade-off: a week of safety for a week of
  delay in saving space.)
- The shared cleanup screen now has a second kind of action, "make smaller in place" (marked
  with a "Make smaller" caption on the photo since the UI redesign, at first a blue overlay;
  savings shown under each photo), used again by the photo compression branch.
- Database v10 adds media.hasMotion and media.motionBytes.
- Not tested on real Samsung/Pixel motion photos here: the parser is unit-tested on synthetic
  files in both formats. Check a few slimmed photos on the phone before relying on it.

## claude/photo-compression — compress old photos in place (proposal 7)

- **Off by default** (Settings → Old photos): unlike the other cleanups it lowers quality.
- JPEG only (HEIF is already efficient). Re-encoded to JPEG in place: same file, name, album,
  date taken and favourite flag, so the photo stays where it was in every gallery. No HEIF
  conversion, since the file name and type must stay the same.
- Levels: Light (quality 90, max 24 MP), Medium (82, max 16 MP, default), High (75, max 8 MP).
  The megapixel caps also keep decoding within the phone's memory (a 50 MP photo would need
  ~200 MB). Photos are only scaled down when above the cap, with the same proportions.
- All EXIF tags Android knows are copied (date, GPS, camera, orientation, XMP...); only the
  pixel dimensions are updated. Pixels aren't rotated, so the orientation tag stays right.
- Candidates: JPEGs older than 24 months (3–60), larger than 1.5 MB, already checked as not
  being motion photos (that rule goes first), not protected, not compressed before, not kept
  by the user, not in events waiting for review, and estimated to shrink by at least 20%.
  Up to 50 per visit, largest first. Savings shown are estimates; the actual total is reported
  after Apply.
- Same safety as motion photos: original read with GPS, private backup, checks (readable,
  same proportions, same date taken, same GPS, smaller), then written in place; undo from
  History for 7 days; backups deleted after that.
- Undoing an in-place change (this or motion photos) stops that rule from suggesting the photo
  again.
- Database v11 adds media.slimmed.
- The re-encoding runs only on a device; it is not covered by unit tests here (only the levels
  and estimates are). Try it on a few photos first and compare them in the gallery.

---

# Second round: features modelled on SD Maid SE

Requested: everything from SD Maid SE's feature list except "advanced cleaning with Root or
Shizuku". Branches continue the stack from `claude/photo-compression`:
`claude/advanced-access` → `claude/storage-analyzer` → `claude/app-manager` →
`claude/app-caches` → `claude/app-leftovers` → `claude/file-duplicates` →
`claude/share-compress` → `claude/scheduled-cleanups`.

## claude/advanced-access — special accesses and the app's own recycle bin (foundation)

- Without root, several features need one of two special accesses the user switches on in
  Android's settings (Settings → Advanced access shows the status and opens the right page):
  - **All files access** (`MANAGE_EXTERNAL_STORAGE`): whole shared storage, not just media.
  - **Usage access** (`PACKAGE_USAGE_STATS`): app and cache sizes, last time an app was used.
  Google Play only allows "All files access" for some kinds of apps (file managers, backup
  apps…); sideloaded builds are unaffected. Features degrade gracefully without them.
- **The app's recycle bin**: a hidden folder `.MediaAgentRecycleBin` (with `.nomedia`) in the
  shared storage root. Used for files Android's trash can't take (documents, leftovers) and for
  scheduled cleanups (Android's trash needs a confirmation on screen). Files are *moved*
  (instant, no copying), kept **30 days**, restorable from History, then deleted. Size and an
  "Empty now" button (with confirmation) in Settings. Android's media database is rescanned
  after each move, so galleries stay correct.
- Restoring when the original name is taken meanwhile: the file comes back as "name (restored)".

## claude/storage-analyzer — storage usage (SD Maid "Analyze storage usage")

- New **Storage** screen (a tab in the bottom bar since the UI redesign; at first an icon on the
  main screen). It is also the hub where the next branches list their tools (apps, caches,
  leftovers, duplicate files).
- Overview from Android's own counts (needs usage access): apps (with data and caches), photos,
  videos, audio, other files, system, free; as a coloured bar with a legend. Without usage
  access only used/free is shown, with a button to allow it.
- Folders: with all files access, a walk over the whole shared storage (Android/data and
  Android/obb are hidden from every app since Android 11; the app's recycle bin is skipped).
  Without it, only the photos, videos and audio Android knows about. Folders show their total
  size; tapping goes deeper; Back goes up. At the top level the 30 largest files are listed;
  inside a folder its 100 largest files.
- Files open in the matching app. With all files access each file has a delete button that
  moves it to the app's recycle bin (no extra confirmation, since it's recoverable for 30
  days from History).
- The walk runs each time the screen opens (no stored index): simpler and always current;
  on a big library it takes a few seconds, with a counter.

## claude/app-manager — installed apps (SD Maid "Manage installed apps")

- New **Apps** screen, reached from the "Tools" list on the Storage screen.
- Each app: icon, name, total size (app + data; cache shown in details), last use. Sizes and
  last use need usage access; Android keeps usage history for up to ~2 years.
- Sort by size (default), last used (least recent first), name, install date. Filters:
  "Unused" (not used for 90 days and installed for at least 90 days, so new apps don't count),
  "System apps" (hidden by default), search by name or package.
- A card at the top sums up the unused apps and their size, and opens that filter.
- Actions in the details: Open, App info (Android's page, for force stop, permissions,
  clearing data), Uninstall (Android's own confirmation; not offered for system apps), Export
  APK to Download/MediaAgent (for apps split into several files only the main file; enough to
  keep a copy, not always to reinstall).
- Permissions: `QUERY_ALL_PACKAGES` (to see every app; Google Play restricts it) and
  `REQUEST_DELETE_PACKAGES` (to ask Android to uninstall).
- No automatic uninstalling: always one app at a time, confirmed by Android.

## claude/app-caches — app caches (SD Maid "Clean unnecessary app caches")

- New **App caches** screen (Storage → Tools): total cache of all apps and the apps with more
  than 1 MB of cache, largest first (needs usage access).
- **"Clear all app caches"** opens Android's own window for it (`StorageManager.ACTION_CLEAR_APP_CACHE`),
  which needs all files access. Afterwards the caches are recounted and the freed space shown.
- Without root, Android doesn't let one app clear a single other app's cache. Per app there is
  a link to its App info page, where the user taps "Clear cache". SD Maid's non-root trick
  (an accessibility service tapping through every app's settings) was **not** used: it's
  fragile across phone makers and asks for a very broad permission.
- Clearing caches isn't logged in History: caches are rebuilt by the apps, nothing to undo.

## claude/app-leftovers — leftovers of uninstalled apps (SD Maid "Remove leftovers")

- New **Leftovers of removed apps** screen (Storage → Tools). Needs all files access.
- Since Android 11, apps' private folders (Android/data, Android/obb) are hidden from every
  other app, so leftovers there can't be found without root. What can be checked:
  - `Android/media/<package name>` of apps that aren't installed: **certain**, pre-selected.
  - Top-level folders of ~18 well-known apps (WhatsApp, Telegram, Viber, Signal, Tencent,
    CamScanner, Zoom, TikTok...) when that app isn't installed: a **guess**, not pre-selected,
    since people sometimes keep their own files there.
- No guessing from arbitrary folder names (too risky); no list of thousands of apps like SD
  Maid's community database.
- Protected folders are never listed. Removed folders go to the app's recycle bin (30 days,
  History can put them back).

## claude/file-duplicates — duplicate files of any type (SD Maid "Find duplicate files")

- New **Duplicate files** screen (Storage → Tools). Needs all files access.
- Only files **identical byte for byte** (SHA-256), of any type: documents, downloads, music,
  videos, archives, photos. Similar-looking photos stay with Clean up → Duplicates.
- Speed: grouped by exact size first; same-size files get a hash of their first and last
  64 KB; only matches get a full hash. Files under 100 KB are skipped (little space, many
  intentional copies such as icons).
- The copy kept is the one that arrived first (oldest modification time), then the one with
  the shorter path. All other copies are pre-selected; any can be unticked.
- Protected folders and the recycle bin are excluded. Removed copies go to the recycle bin
  (30 days, History can put them back).
- The search runs each time the screen opens; on a large storage this can take a while
  (status shown).

## claude/share-compress — compress chosen photos and videos (SD Maid "Compress images and videos")

- Automatic compression already existed (old videos rule, old photos rule, event videos);
  what was missing is compressing **files the user picks**. From any gallery: Share →
  **"Compress (Media Agent)"**, a small dialog with a level for photos and one for videos.
- Photos (JPEG only): compressed **right away, in place**, exactly like the old-photos rule
  (one Android write confirmation, backup, checks for date/GPS/proportions, undo in History
  for 7 days). Photos that wouldn't get smaller are left as they are and reported.
- Videos: added to the compression queue at the chosen level; compressed while charging (and
  idle, per settings); originals go to the trash only after confirming on the Compressed
  videos screen, as with event videos. Date and GPS are kept (first branch of this round).
- Files shared from a cloud app, HEIF photos and other file types are skipped with a note.
- Files the app hadn't scanned yet are read from Android's media database on the spot, so their
  date and location are known for the compressed copy.

## claude/scheduled-cleanups — scheduled automatic cleanups (SD Maid "Schedule automatic cleanups")

- **Off by default.** Settings → Scheduled cleanups: Off / Daily / Weekly, at a chosen hour
  (default 03:00), plus "Run now".
- Tasks and defaults: old screenshots (on), expired temporary photos (on), leftovers of
  removed apps, only the *certain* ones (on), duplicate photos (off), duplicate files (off).
  Each takes exactly what its review screen would pre-mark: protected files and "keep" answers
  are respected, set-aside screenshots with codes and guessed leftovers are never included.
- Everything goes to the app's **recycle bin** (30 days, put back from History; one History
  entry per run). This needs all files access: Android's own trash requires a confirmation on
  screen, which a background job can't show. Without the access the run does nothing and a
  notification says why.
- App caches aren't part of it: without root Android always shows its own confirmation.
- Old-photo compression and motion photos aren't automatic either: they change files in place
  and need a write confirmation on screen.
- After a run that moved something: notification "Scheduled cleanup freed X", opening History.
- Timing: a daily background job starting at the chosen hour (WorkManager may shift it a
  little; battery must not be low); a weekly schedule runs when a week has passed.

## claude/ui-redesign — visual redesign

- **Concept: a photo editor's contact sheet.** Paper-grey background (#ECEEED), prints on a brighter surface (#FAFBFA), archival blue-black ink (#1E3348) for text and primary actions, silver (#8A949B) for secondary text. Dark theme is a slate "negative" (#1B2329), not black.
- **One loud element: grease-pencil marks.** A red hand-drawn cross (#C53A2C) on photos marked for removal and a yellow loop (#E9B526) on suggested photos the user decided to keep, and on the "kept" best shot in cleanup sheets. They replace the old tinted overlays. Strokes are bowed and overshoot, seeded by the media id so each mark is slightly different but stable, and draw in over ~260 ms when the user taps (the only non-loading motion). Photos left out of the album turn greyscale instead of getting a black veil. "Make smaller" in slim mode gets an ink caption, not a cross, because nothing is removed.
- **Dynamic colour is off.** Wallpaper-derived colours would make the pencil red/yellow lose their meaning.
- **Type: Barlow + Barlow Condensed** (OFL, bundled as TTF in res/font, licence in docs/licenses). Condensed for place names, headings and numbers (sizes and counts read like captions on a print box); Barlow for body. No all-caps labels; "·"-joined meta strings in headings were replaced by figures with units underneath or plain sentences.
- **Navigation: bottom bar with four tabs** (Events, Clean up, Storage, Settings) instead of four icons in the events top bar. Tabs keep their state (saveState/restoreState). Detail screens (review, cleanup sheets, history, apps…) hide the bar and keep a back arrow.
- **New "Clean up" tab** collects what used to be scattered on the events list: library-wide suggestions sorted by size, video compression status, old videos made smaller, compressed videos, and History.
- **Events list:** each event shows a strip of up to four photos picked evenly across the trip, the place name large in condensed type, the date, and counts as figures. Fewer than four photos share the width rather than leaving empty frames.
- **Lists of rows** (cleanup suggestions, storage tools) are one "sheet" with hairline dividers instead of a stack of identical cards. Shape hierarchy: prints 3 dp, small 8, medium 14, large 20, extra-large 28.
- **Storage colours** use muted archival tones; pencil red/yellow are kept out so a segment never reads as "remove" or "keep".
- The design was checked with temporary Robolectric screenshots (light and dark); that test and its dependencies were not committed to keep the build lean.

## claude/fix-bulk-slim — crash when slimming thousands of motion photos

Reported: the app closed while removing the motion part of 3,000+ old photos (3.6 GB). No crash
log was available, but the batch code had several ways to bring the whole app down:
- a full copy of every original was written as the undo backup without checking free space,
  and a full disk threw an error outside any error handling (3,000 photos meant as much space
  again as the photos themselves);
- a photo deleted meanwhile, an unusual file or one too large for memory threw instead of being
  skipped;
- the History entry was only written at the end, so photos changed before the crash had no undo.

Changes:
- **Motion photos keep a compact backup**: only the cut-off video and the few bytes of the
  flipped XMP flag (`BackupDelta`). Restoring checks that the photo is still exactly the edited
  version (size and CRC32) and refuses otherwise. Recompressed photos still keep a full copy.
- **Free space is checked before each backup**, leaving 1 GB free. When it runs out the batch
  stops cleanly, says so, and the rest can be done later.
- **Any problem with one file skips that file** (including running out of memory); it never
  ends the app.
- **History is written as the batch goes** (first file, then every 50), so an interrupted
  batch can still be undone.
- **Recovery at start-up**: backups that no History entry knows about (left by the crash in the
  older version) are checked: if the photo really was made smaller, one History entry "Made N
  photos smaller before the app closed unexpectedly" brings back the undo; backups of photos
  that were never changed are deleted.
- While a batch runs the screen stays on and Back is disabled, so leaving the screen can't stop
  it halfway.
- Settings → Advanced access → **Undo backups: Free now** gives up undo to free the space at once
  instead of after 7 days.
- **Crash report kept on the phone**: if the app closes unexpectedly, Settings shows "The app
  closed unexpectedly" with Share, so the exact cause can be sent. Nothing is sent automatically.

## claude/fix-consent-crash — app closing when trashing ~100 duplicate photos

Reported: removing 100 duplicate photos at once closes the app, repeatably. No crash report yet
(Settings → "The app closed unexpectedly" → Share will give the exact cause). Hardened every
place where Android is asked to confirm a change to the user's files:
- Requests only name files that still exist (checked in Android's media database, trashed ones
  included): a photo deleted in the gallery since the last scan can make Android reject the
  whole request. If none are left, the user is told and nothing happens.
- Creating or showing Android's confirmation dialog can no longer close the app: the user gets
  a message with Android's reason and the screen stays usable (cleanup sheets, compressed
  videos, old videos, event review, undo in History).
- Bookkeeping after files went to the trash (History entry, database) can't close the app either.

## claude/fix-request-limit — Android's limit of files per confirmation

Found thanks to the message from the previous fix: Android rejects a confirmation request for more
than 2,000 files ("URI list restricted to 2000 items"). Slimming 3,561 motion photos asked for all
of them at once; before the previous fix that rejection closed the app (the crash reported
first), after it the user got the message.
- Cleanup sheets now work in **parts of 1,000 files**: one Android confirmation per part, each
  part processed before the next confirmation. Each part gets its own History entry, so each
  can be undone with one confirmation. Cancelling a later confirmation keeps what was already
  done and leaves the rest marked for next time (only files the user unmarked become "keep").
- The button shows "Working… part 2 of 4: 345 / 1000".
- The same limit is used for event review (already split), recovered undo entries, "Move
  originals to trash" for compressed videos (first 1,000, the rest on the next tap) and
  "Compress" from the share menu (first 1,000).
- 1,000 rather than 2,000: room for other Android versions and phone makers, and shorter parts.

## claude/background-slim — motion photos (and optionally old photos) in the background

Requested: removing motion from photos should work in the background, e.g. while charging.
- Android lets an app change other apps' photos without a confirmation on screen only with
  **"All files access"**. With it, a background job does the work; without it the review in
  Clean up stays the way (a background job can't show Android's confirmation).
- **Motion photos: on by default** (Settings → Motion photos → "Do it in the background while
  charging"). Low risk: only the video part goes, the photo is unchanged, undo for 7 days.
- **Old photos: off by default** (its own switch under Old photos), because recompression lowers
  quality and the user would not see the photos first.
- Runs like video compression: **only while charging**, battery and storage not low, and when the
  phone is idle if "compress only when idle" is on. Stops when the charger is unplugged and
  continues next time. Queued after each scan when there is something to do, and right away when
  the switch is turned on.
- Takes exactly what the review would pre-mark: favourites, protected folders and "keep" answers
  are respected. Same backups, checks and free-space limit as the manual way.
- History gets an entry per 1,000 photos ("…made N smaller while charging"), each undoable with
  one confirmation; a notification at the end says how much was freed and opens History.
- Writing goes through Android's media database; if Android still refuses, the file is written
  through its path (allowed with "All files access") and the media database is told.
- Bookkeeping for a photo that was already changed (database, History) completes even if the
  job is stopped at that moment; anything missed is recovered at the next start.
- Not tested on a device here: whether Android lets the job run as a foreground service from the
  background differs between phones; without it the job works in 10-minute slices and continues
  on the next run.

## claude/clear-review-thumbs — thumbnails and clearer wording in the photo reviews

Reported: the old-photo review showed no thumbnail for most photos, and it wasn't clear whether
a photo would be compressed or only lose its motion.
- Thumbnails of gallery photos and videos now come from **Android's own thumbnail store** (the
  one the gallery uses). Before, each tile decoded the whole file, and this list holds the biggest
  photos in the library. Applies app-wide; large images and anything Android can't make a
  thumbnail for still load the normal way.
- A tile that is loading has a tinted background, and one that can't be shown says "No preview"
  instead of leaving a hole.
- Files that are gone from the gallery since the last scan (deleted or trashed by another app)
  are dropped from the review and from the app's database when the review opens.
- Each review says what will happen, in its own words:
  - **Motion photos:** caption "Remove motion", button "Remove motion from N", tile shows
    "video −X". Explains that the photo itself isn't re-saved.
  - **Old photos:** caption "Compress", button "Compress N (saves about X)", tile shows
    "9.0 MB → ~3.0 MB". Explains the JPEG quality and resolution cap of the chosen level, and
    that motion photos aren't in this list (they have their own cleanup).
  - "Remove all" / "Keep all" read "Mark all" / "Leave all as they are" there, since nothing
    is removed.
- History entries say "Removed motion from N photos" / "Compressed N old photos" instead of
  "made N smaller".

## Duplicates: exact copies only (committed directly to claude/initial-app)

Requested: duplicates should only find exact copies, not similar photos.
- **Clean up → Duplicates** now suggests only photos and videos that are **identical byte for
  byte**. This replaces the old "nearly the same picture" search (perceptual hash), which also
  caught messenger copies and similar shots.
- How it checks: only files of exactly the same size are compared, then the first and last
  64 KB, then the whole file (SHA-256). This is the same method as "Duplicate files". Videos are
  included now too.
- Kept copy: the one in the camera folder, otherwise the one that was in the gallery first.
- The background scan no longer computes a hash of every photo in the library just for this
  (less battery use).
- The event review's burst suggestion stays, but is now called **"Similar"** ("similar shots, the
  best of each burst is kept"), not "Duplicate". The setting reads "Pre-select similar shots for
  removal".
- Working rule from now on: changes go straight to `claude/initial-app` unless a separate branch
  is asked for.
