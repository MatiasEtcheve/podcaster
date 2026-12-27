# Podcaster

Minimal, distraction-free Android audio podcast player powered by YouTube channels, playlists, and videos — no algorithms, no Shorts, no comments, no AI.

## Features

- **Audio-only YouTube podcast playback** via Media3 (`ExoPlayer` + `MediaSessionService`) with background playback, lockscreen/Bluetooth controls, playback speed (`1×`–`2×`), `-10s` / `+30s`, chapters, and sleep timer.
- **No Shorts**: follows YouTube channels, playlists, and individual videos while excluding Shorts.
- **SponsorBlock auto-skip**: colored segments (`Intro`, `Sponsor`, `Self-promo`, `Outro`) on the custom `8dp` scrubber with floating *"skipped · Undo"* toast.
- **Offline downloads**: tapping Save downloads the audio locally for instant offline listening.
- **Live search & gestures**: instant debounced YouTube search / URL paste, swipe-down to minimize the player or close Chapters / Up next, and touch drag-to-reorder in Up next.
- **Background refresh & pagination**: periodic `WorkManager` feed sync and *"Load more episodes"* pagination on channels and playlists.

## Stack

- **Kotlin** + **Jetpack Compose** (Material 3) with **Schibsted Grotesk**
- **Media3** (`media3-exoplayer`, `media3-session`, `media3-datasource-okhttp`)
- **Room** + **WorkManager**
- **NewPipeExtractor** + YouTube public Atom feeds (`/feeds/videos.xml`) + **SponsorBlock** API

## Build & Deploy

Requires JDK 17 and Android SDK 35 (`local.properties` sets `sdk.dir`).

```sh
make test     # Run unit tests
make build    # Build debug APK
make deploy   # Build, install via adb, and launch on connected device
make logs     # Tail Podcaster logs
```
