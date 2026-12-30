# Aeri for Android

A native Android remake of [Aeri](../README.md), the desktop YouTube Music
client, made in this fork (RahadyanDev/aeri). It is not a WebView wrapper:
the UI is drawn natively and audio plays through a foreground service, so
music keeps playing with the screen off, from the lock screen and from the
notification.

## What works

- **Home / Explore** shelves from YouTube Music, signed out
- **Search** songs, videos, albums, artists and playlists
- **Album, playlist and artist pages** with Play all and Shuffle
- **Playback**: queue, shuffle, repeat (all / one), autoplay song radio,
  seek, playback speed, sleep timer, background playback with media
  session + notification controls, audio-focus and headset handling
- **Synced lyrics** (YouTube Music timed lyrics, LRCLIB fallback),
  tap a line to seek
- **Library**: liked songs, listening history, downloads to
  `Music/Aeri` that play offline
- **Themes**: accent color picker, blurred album-art backdrop in
  Now playing
- **Deep links**: `music.youtube.com`, `youtube.com` and `youtu.be`
  links can open in Aeri

No Google account is needed. Search, browse and radio use the same
signed-out InnerTube (WEB_REMIX) calls as the desktop app
(`src/ytm.rs`), and audio streams come from the visionOS player client
the desktop app uses (`src/innertube.rs`), which returns plain stream
URLs without a PO token. AAC is preferred on Android because
`MediaPlayer` handles it everywhere.

Not (yet) ported from desktop: sign-in / Premium, your library from
your account, equalizer, crossfade, themes marketplace, jam sessions,
Last.fm / Discord, Chromecast / AirPlay, comments, podcasts UI.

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
