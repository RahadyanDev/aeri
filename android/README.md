# Aeri for Android

> [!IMPORTANT]
> **Archived — contribution finished.** This unofficial Android remake is
> no longer maintained as of 31 December 2026, and the whole fork is being
> archived. Aeri returns entirely to its original developer,
> [grapedjuice](https://github.com/grapedjuice): please use
> [grapedjuice/aeri](https://github.com/grapedjuice/aeri) for the canonical
> project, latest releases, support, and future contributions. The final
> release here is
> [Aeri for Android v2.2](https://github.com/RahadyanDev/aeri/releases/tag/android-v2.2);
> this code remains available for reference under GPL-3.0 for upstream to
> reuse or adapt.

A native Android remake of [Aeri](../README.md), the desktop YouTube Music
client, made in this fork (RahadyanDev/aeri). It is not a WebView wrapper:
the UI is drawn natively and audio plays through a foreground service, so
music keeps playing with the screen off, from the lock screen and from the
notification.

## What works

- **Home / Explore** shelves, moods & genres, charts, new releases,
  listen again (signed in)
- **Search** songs, videos, albums, artists, playlists, podcasts and
  episodes, with suggestions and search history; paste a YouTube,
  YouTube Music or Spotify link to play/open/import it
- **Album, playlist, artist, mood and podcast pages** with Play all,
  Shuffle and Download all
- **Google sign-in** (WebView login, session cookie encrypted in the
  Android Keystore): your liked music, playlists, albums, followed
  artists, podcasts, listening history and uploads; like/dislike,
  follow artists, save collections, create playlists and add songs to
  them, comment / reply / like comments, plays reported to your history
- **Playback**: queue (reorder, remove, find, clear), shuffle, smart
  shuffle (long-press shuffle), repeat (all / one), A-B repeat,
  autoplay song radio, seek, speed with keep-pitch or vinyl pitch,
  transpose, sleep timer, gapless, crossfade, volume normalization,
  SponsorBlock skips, skip-silence, background playback with media
  session + notification controls, audio-focus and headset handling
- **Sound**: equalizer with presets, bass boost, virtualizer
- **Video toggle**: watch the music video in Now playing; visualizer
- **Lyrics**: word-by-word karaoke lyrics from Unison (Better Lyrics
  community) when available, YouTube Music timed lyrics, LRCLIB
  fallback; translation + romanization, timing offset, tap to seek
- **Comments and Related** panels in Now playing
- **Library**: liked songs, history, downloads to `Music/Aeri`
  (per-playlist folders, keep-playlist-downloaded), local playlists
  (create, rename, reorder, export M3U), local audio files,
  Spotify playlist import
- **Listen together (jam)**: host or join rooms on the public
  `jam.aerimusic.app` relay, interoperable with desktop Aeri;
  guests can request songs, host controls guest permissions
- **Scrobbling**: Last.fm (your own API key) and ListenBrainz (token)
- **Themes**: bundled presets, light/dark/system, accent from cover,
  the themes.aerimusic.app marketplace, font size, start page,
  blurred album-art backdrop
- **Command palette**, backup/restore, update check, HTTP proxy
  setting, restricted mode, hide explicit, song-info language/country
- **Deep links**: `music.youtube.com`, `youtube.com` and `youtu.be`
  links can open in Aeri

No Google account is needed for the basics. Search, browse and radio
use the same InnerTube (WEB_REMIX) calls as the desktop app
(`src/ytm.rs`), signed in when you log in, and audio streams come from
the visionOS player client the desktop app uses (`src/innertube.rs`),
which returns plain stream URLs without a PO token. AAC is preferred
on Android because `MediaPlayer` handles it everywhere.

Not (yet) ported from desktop: Premium high-bitrate streams (playback
still works signed in, at standard quality), Discord Rich Presence
(no local IPC on Android), Chromecast/AirPlay, vocal removal,
song recognition, theme editor, podcast episode progress sync.

## Build

Needs JDK 17 and Android SDK build-tools + a platform `android.jar`
(API 35). No Gradle:

```sh
cd android
ANDROID_HOME=/path/to/android-sdk ./build.sh
# -> build/Aeri.apk
```

Set `KEYSTORE`, `KEYSTORE_PASS` and `KEY_ALIAS` to sign with your own
key; otherwise a local debug keystore is generated. Minimum Android
version is 8.0 (API 26).

The GitHub Actions workflow in `.github/workflows/android.yml` builds
the APK on every push that touches `android/` and uploads it as an
artifact.

## License

GPL-3.0, same as the rest of Aeri. See [../LICENSE](../LICENSE).
