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
| Detecting events | Media taken more than *X km* from home (default 1.5 km, so a friend's place across town counts too), close together in time (gaps < 36 h) and place (< 150 km apart). Needs ≥ 5 items by default (adjustable down to 1 in Settings). Photos without GPS inherit the location of neighbours taken within 3 h. |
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
- Place names come from Android's Geocoder, which needs a network connection. Without one,
  events are named by their dates.
- Blur and duplicate thresholds are heuristics. They need tuning on real photo libraries.

## Possible AI upgrade (free, on-device)

A model downloaded after installation could improve the suggestions without any server costs:

| Goal | Model type | Examples (check each license) | Size |
|---|---|---|---|
| Same event or not; near-duplicates | Image embeddings | MediaPipe Image Embedder (MobileNet-V3) | ~4–10 MB |
| "Class recap" vs "showcase" vs "selfie", to pre-pick a compression level | Zero-shot image–text model | SigLIP 2, MobileCLIP | ~100–200 MB quantized |
| Better "bad photo" detection (closed eyes, poor framing) | Aesthetic / quality score | NIMA-style MobileNet, or a small aesthetic head on top of CLIP/SigLIP embeddings | ~10 MB |

These models would run with LiteRT (formerly TensorFlow Lite) or ONNX Runtime Mobile. They
would be downloaded on Wi-Fi while charging, from Hugging Face / GitHub Releases or Google
Play's on-device AI delivery, and checked by SHA-256 hash. `PhotoAnalyzer` is the place to
plug them in.
