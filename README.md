# Podcaster

Minimal, distraction-free Android podcast player powered by YouTube channels, playlists, and videos — no algorithms, no Shorts, no comments, no AI.

## Stack

- **Kotlin** + **Jetpack Compose** (Material 3) with **Schibsted Grotesk**
- **Media3 (ExoPlayer + MediaSessionService)** for background audio playback, lockscreen/Bluetooth controls, and seamless Audio ↔ Video switching
- **Room** for local subscriptions, episodes, playback positions, queue, saved items, and history
- **NewPipeExtractor** + YouTube public Atom feeds (`/feeds/videos.xml`) for account-free YouTube search and stream extraction (Shorts excluded)

## Build & Deploy

Requires JDK 17 and Android SDK 35 (`local.properties` sets `sdk.dir`).

```sh
make test     # Run unit tests
make build    # Build debug APK
make deploy   # Build, install via adb, and launch on connected device
make logs     # Tail Podcaster logs
```
