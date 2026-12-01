# Media Agent

An Android app that tidies up the photos and videos from trips and events, mostly on its own.

Example: you spend a weekend at a dance festival in Berlin and come home with 600 photos and
40 GB of 4K class recaps. The day after you get back, Media Agent sends a notification:
*"New event found: Berlin, 14–16 Nov · 523 photos, 48 videos (38 GB)"*. You tap it and decide:

- **Album**: move everything into `Pictures/Berlin 14–16 Nov 2026`, which your gallery shows as an album
- **Photos**: remove the blurry shots and near-duplicates it found (the sharpest photo of each burst is kept)
- **Videos**: for each video, or all at once, choose *Keep original*, *Light* (full HD),
  *Medium* (720p) or *High* (480p) compression, or *Delete*

Compression then runs later, while the phone is **charging and idle** (usually overnight).
After that, one tap moves the originals to the trash.

Set it up once and it runs in the background. Nothing leaves the phone.

## How it works

| What | How |
|---|---|
| Finding "home" | Samples ~400 photos across the library and picks the place with photos on the most *distinct days*. You can also choose it in Settings. |
| Detecting events | Media taken more than *X km* from home (default 1.5 km, so a friend's place across town counts too), close together in time (gaps < 36 h) and place (< 150 km apart). Needs ≥ 3 items by default (adjustable down to 1 in Settings). Photos without GPS inherit the location of neighbours taken within 3 h. |
| When to notify | Once the event has settled (no new media for 12 h) and you are back home, or 24 h have passed since the last item. |
| Older photos | The first run scans the last 30 days. After that, one month further back per day. Events found in old photos trigger at most 2 notifications per day; the rest wait in the app's list. |
| Blurry photos | Variance of the Laplacian on a 512 px thumbnail, compared with the event's median, since lighting varies between events. |
| Duplicates | dHash perceptual hash. Photos within 60 s of each other and ≤ 8 bits apart form a group; the sharpest one is kept. |
| Compression | Media3 Transformer with the hardware encoder, HEVC when the phone supports it (otherwise H.264). The short side is capped at 1080/720/480 px, bitrate at 8/2.5/1 Mbps, and Medium and High also cap the frame rate at 30 fps. If the result isn't at least 10% smaller, the original is kept. |
| Safety | Removing goes to the system trash (restorable for 30 days). Compressed copies are saved *next to* the original; originals are only trashed after you confirm. |
| Dismissed notification | Every event stays in the app under **To review**. |

### Android permissions

- **Photos and videos** (`READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO`; `READ_EXTERNAL_STORAGE` on Android 11–12)
- **`ACCESS_MEDIA_LOCATION`**: without it, Android strips the GPS tags from photos
- **Notifications**
- **Media management** (optional, Android 12+): skips the extra system confirmation dialog
  when moving files into albums or the trash. Without it, Android shows a confirmation dialog
  for each batch of changes. This is an OS rule for files the app didn't create.

## Project layout

```
app/src/main/java/com/jarrecky/mediaagent/
├── domain/        Pure Kotlin, unit-tested: event detection, home detection,
│                  blur score, perceptual hash, duplicate grouping, compression targets
├── data/          Room database (media, events, compression queue) + DataStore settings
├── platform/      Android APIs: MediaStore scanning + GPS extraction, thumbnail analysis,
│                  Geocoder city names, album moves / trash, Media3 video compression
├── work/          ScanEngine (one background pass), WorkManager workers, notifications
└── ui/            Jetpack Compose screens: onboarding, events, review, settings, cleanup
```

Stack: Kotlin, Jetpack Compose with Material 3, Room, WorkManager, Media3 Transformer,
DataStore and Coil. Min SDK 30 (Android 11), target/compile SDK 37.

## Building

Open the project in a recent Android Studio, or run:

```
./gradlew :app:assembleDebug      # APK in app/build/outputs/apk/debug/
./gradlew :app:testDebugUnitTest  # unit tests for the domain logic
```

Requires JDK 17+ and Android SDK platform 37.

## Known limitations / next steps

- There is a single home location. If you move house, choose the new home in Settings.
  A future version could learn a home per time period.
- WorkManager may refuse to start a foreground service from the background. Each video then has
  about 10 minutes to compress before Android stops the job; it is retried the next night.
  Very long 4K videos may need several tries.
- Place names: Android's Geocoder names up to 12 of an event's photo locations (not their average) and the most common answer wins, so photos in Wrocław give "Wrocław" and a trip around Zakopane gives "Zakopane" even with a few photos from Kościelisko. Answers that are address fragments rather than places ("III p.", digits) are ignored. Offline, the nearest town from the bundled GeoNames list (5,000+ inhabitants, CC BY 4.0, `tools/cities/generate_cities.py`) is used, with city districts mapped to their city (a place 5× bigger within 12 km).
  events are named by their dates.
- Blur and duplicate thresholds are heuristics. They need tuning on real photo libraries.

## Smart detection (on-device AI)

Three free models (Apache 2.0) are downloaded once on Wi-Fi, about 102 MB. Each download is
checked against a pinned SHA-256 hash. Everything runs on the phone.

| Model | Runtime | Used for |
|---|---|---|
| MediaPipe Image Embedder (MobileNet-V3, 4 MB) | MediaPipe Tasks | Near-duplicates the pixel hash misses (camera moved a little) |
| MediaPipe Face Landmarker (4 MB) | MediaPipe Tasks | Closed eyes. Only suggested for removal when a similar shot of the same moment has open eyes |
| SigLIP 2 base, image encoder, int8 (95 MB) | ONNX Runtime | Screenshots and documents start out left out of albums; second opinion on blur; a fingerprint of each video for learning compression levels (below) |

SigLIP is used zero-shot: `tools/siglip_labels/generate_labels.py` precomputes the text side
of each label and ships it as `app/src/main/assets/ai/siglip2_labels.json`, so the phone needs
neither the text encoder nor a tokenizer. To change or add labels, edit the prompts there and
re-run the script.

Without the models (still downloading, or turned off in Settings), the app falls back to the
classic blur score and perceptual hash. Events waiting for review are re-analysed once the
models arrive.

### Learning video compression levels

There are no built-in video categories. When you apply an event, each video's SigLIP
fingerprint (the average of 3 frames) is stored with the level you chose. For a new video the
app looks at your past videos whose fingerprints are similar (cosine ≥ 0.78; the same kind of
scene scores about 0.8–0.95, unrelated pictures 0.55–0.73). If at least 2 are similar and
at least 60% of the similarity-weighted vote agrees, it pre-selects that level and says so
("you chose High for 4 similar videos"). Otherwise your default level is used. It never
proposes deleting a video. Settings shows how many choices it has learned from and can
forget them.

### Video categories

Settings → Video categories: you define categories like "Dance classes → High" or "Showcases →
Original" by picking 2–5 example videos with the system photo picker. There are no text
descriptions and no extra model; each example gets the same SigLIP fingerprint as scanned
videos. A new video gets a category's level when its closest example is similar enough
(cosine ≥ 0.76) and at least 0.02 ahead of any category with a different level. The review
screen says "Matches your category …". Priority: your categories, then learned choices, then
the default level. Matching judges what the video looks like, not its sound or who is in it.

### Old videos rule

Settings → Old videos: "Compress old videos automatically", older than N months (default 15)
to a level (default Medium). Every scan checks videos taken before that, across the whole
library, including videos that belong to no event or to an ignored place. Videos in events the
user reviews are left to the review screen, where the rule pre-selects the level. A video
matching one of the user's categories gets the category's level instead (even "keep
original"); the others get the rule's level. With categories defined, videos wait until the
SigLIP model is downloaded so they can be compared. Queued videos compress overnight like any
other, and originals are only trashed after the user confirms. Changing the rule or the
categories makes the app re-check videos it hasn't queued yet.

The rule works in daily batches (default 10 videos per day, adjustable). Once a day's batch is
compressed, a notification says "I reduced the size of 10 old videos"; tapping it, or the card
on the events screen, opens Old videos. There each video can be played (compressed copy and
original) and set to: keep compressed (original to trash), compress again at another level
(comes back in a later batch), undo and keep the original (copy deleted, never touched by the
rule again), or delete the video (original to trash and copy deleted). One Apply runs it all
with a single system confirmation for the trash.

Priority for a video's level: categories → old-videos rule → learned choices → default.

### Places not suggested

In an event, "Don't suggest <place> again" treats that spot (1 km) or the whole area (25 km)
like home: no events, notifications or album suggestions there. Settings lists these places;
"Suggest again" undoes it and brings back the events it had set aside.

### Compression safety

Only one compression run works at a time. Every compressed copy is checked before it counts
as done: it needs a video track, an audio track if the original had one, the same length,
and a decodable first frame. "Compress again" deletes a copy and redoes the video.
