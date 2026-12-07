# Musify — By Ajay Rajesh

Personal, ad-free Android music streaming app built with Kotlin, Jetpack Compose, Media3 ExoPlayer, NewPipeExtractor (YouTube Music audio-only streams), LRCLIB (synced lyrics), and an on-device Personal AI Taste Engine.

## Key Features
- **Custom Opening Splash & Logo:** Animated **Musify — By Ajay Rajesh** splash screen and custom purple-magenta-blue adaptive app icon.
- **Music-Only YouTube Search:** Uses YouTube Music's `MUSIC_SONGS` filter so searches return songs instead of random videos, plus direct YouTube URL paste support.
- **Instant Audio-Only Streaming:** Extracts direct M4A/Opus audio streams without playing video — zero ads, low data usage.
- **True Background & Screen-Off Playback:** Powered by AndroidX Media3 `MediaSessionService` with `WAKE_MODE_NETWORK` and native lock-screen + notification bar controls.
- **Personal AI Taste Engine (On-Device):** Tracks plays, completion rates, skips, likes, and searches locally to generate personalized Home carousels ("Made For You", "Because You Listened To...", "Heavy Rotation").
- **Synced Lyrics, Credits & Sleep Timer:** Live synced lyrics via LRCLIB, song credits/composer parser, custom playlists, and sleep timer (5–60 min or End of Track).

## How to Build the APK on GitHub (No PC Required!)
1. Extract `Musify-By-Ajay-Rajesh.zip`.
2. Create a new **Private** repository on GitHub (e.g., `Musify`).
3. Upload all files inside the `Musify-By-Ajay-Rajesh` folder (making sure the `.github/workflows/build-apk.yml` file is included!).
4. Open the **Actions** tab in your GitHub repository.
5. Click **Build Musify APK** → **Run workflow** (or wait for the automatic build triggered on push).
6. Once the build finishes (~2–4 minutes), scroll down to **Artifacts** and download **Musify-By-Ajay-Rajesh-APK**.
7. Unzip the downloaded artifact on your Android phone and tap `Musify-By-Ajay-Rajesh.apk` to install!
