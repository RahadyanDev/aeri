# PRD — Aeri for Android

| | |
|---|---|
| Product | Aeri for Android (native remake of Aeri desktop) |
| Repository | `RahadyanDev/aeri` (fork of `grapedjuice/aeri`), `android/` folder |
| Package | `id.rahadev.aeri` |
| Version at time of writing | 2.2 (versionCode 4), release `android-v2.2` |
| Minimum Android | 8.0 (API 26), target API 35 |
| License | GPL-3.0 (following upstream) |
| Status | Archived 2026-12-31 — contribution finished, fork no longer maintained; canonical project returns to the original developer at `grapedjuice/aeri`; final release v2.2 |

## 1. Summary

Aeri desktop is a native YouTube Music client (Rust, no Electron) for
Windows/macOS/Linux. Aeri for Android is its native remake for phones: not a
WebView wrapper — the UI is drawn natively and audio plays through a
foreground service, so music keeps playing with the screen off, from the
lock screen, and from the notification.

The product goal is simple: the Aeri desktop experience as closely as
possible on mobile — listen without a mandatory account, and bring your
account library along when you sign in — in a small APK (around 300 KB)
that runs lightly on a mid-range phone.

## 2. Background & problem

- The official YouTube Music app is heavy, shows ads to free users, and
  lacks features like word-by-word karaoke lyrics, SponsorBlock, crossfade,
  and listen-together.
- Aeri desktop already solves this on PC, but has no mobile version.
- Existing third-party YTM clients are generally large, WebView-based, or
  stop at basic features.

## 3. Target users

- Aeri desktop users who want the same experience on their phone.
- YouTube Music listeners without Premium who want ad-free listening
  without a mandatory account.
- Technical users who value a small, open-source APK they can build
  themselves without Gradle.

Primary persona today: the fork owner (Rizqy), Infinix NOTE 12 2023, uses
Aeri on PC and wants the mobile version.

## 4. Goals & non-goals

### Goals

1. Core playback on par with desktop: queue, shuffle/smart shuffle, repeat,
   autoplay radio, gapless, crossfade, normalization, EQ, SponsorBlock.
2. Complete browse & search: home/explore, moods & genres, charts, new
   releases, podcasts/episodes, suggestions, paste-a-link.
3. Google sign-in that actually works on a phone, carrying the account
   library and write actions (like, follow, playlists, comments).
4. Word-by-word karaoke lyrics with translation/romanization.
5. Listen-together (jam) interoperable with Aeri desktop.
6. Personalization: theme presets + marketplace, light/dark/system.
7. Lightweight: APK < 1 MB, no AndroidX, no Gradle.

### Non-goals (deliberately not built)

- Premium high-bitrate streams (signed-in playback stays standard quality).
- Discord Rich Presence (no local IPC on Android).
- Chromecast/AirPlay/DLNA.
- Vocal removal / sing mode, song recognition.
- Theme editor, podcast episode progress sync.
- Replacing the YouTube (video) app in general; video is only a toggle in
  Now Playing.

## 5. Features & functional requirements

Status: ✅ done and desktop/parser-tested, 📱 done but awaiting phone
testing, 🔜 planned.

### 5.1 Playback

| Feature | Status | Notes |
|---|---|---|
| Queue: reorder, remove, find, clear (keep current) | ✅ | Long-press a queue row |
| Shuffle, smart shuffle (long-press shuffle) | 📱 | Smart shuffle adds similar songs from radio |
| Repeat off/all/one, A-B repeat | 📱 | |
| Autoplay radio (Up next) | ✅ | Can be turned off in Settings |
| Gapless & crossfade 0–12 seconds | 📱 | Crossfade set in Settings |
| Volume normalization (loudness) | 📱 | Never boosts, only lowers |
| SponsorBlock (skip non-music parts) | 📱 | Categories music_offtopic/sponsor/selfpromo/interaction |
| Skip silence at song end | 📱 | End-trim approximation, not true silence detection |
| Speed 0.5–2×, keep-pitch / vinyl pitch, transpose | 📱 | |
| Sleep timer | ✅ | |
| Background playback, media session, notification | 📱 | Prev/play-pause/next/close |
| Audio focus, ducking, headset-unplug pause | 📱 | |
| Equalizer + presets, bass boost, virtualizer | 📱 | |
| Video mode, visualizer | 📱 | Visualizer needs microphone permission |
| Downloads to `Music/Aeri`, offline playback | 📱 | Per-playlist folders, keep-playlist-downloaded |

### 5.2 Browse & search

- Home/Explore shelves, listen again (signed in), moods & genres, charts,
  new releases. ✅
- Search songs/videos/albums/artists/playlists/podcasts/episodes,
  suggestions, search history. ✅
- Paste a YouTube/YouTube Music/Spotify link into search: play directly,
  open the page, or import a Spotify playlist as a local playlist. 📱
  (Spotify matching is search-based and can mismatch)
- Album/playlist/artist/mood/podcast pages: Play all, Shuffle,
  Download all. ✅
- Deep links for `music.youtube.com`, `youtube.com`, `youtu.be`. 📱

### 5.3 Account & sign-in

Google blocks sign-in from embedded WebViews ("browser or app may not be
secure"), and a self-registered OAuth client will not be granted YouTube
scopes without Google app verification. There are therefore three routes,
in recommended order:

1. **OAuth TV device flow (primary)** 📱 — the *Use code* button: the app
   shows a code, the user approves at `google.com/device` in a real
   browser, the app polls for tokens, then sends `Authorization: Bearer`
   on signed-in InnerTube calls. The refresh token is stored encrypted
   (Android Keystore) and refreshed automatically. The device-code
   endpoint is verified live; the full flow awaits an approval test with a
   real account.
2. **Firefox user-agent WebView** 📱 — the trick other YTM clients use;
   sometimes gets through.
3. **Paste cookie** 📱 — paste the cookie header from a PC browser,
   validated against the account endpoint, stored encrypted.

After sign-in:

- Account library: liked music, playlists, albums, followed artists,
  podcasts, history, uploads. 📱 (the uploads browse ID is still a guess
  and needs verification)
- Write actions: like/dislike, follow artists, save albums/playlists,
  create playlists, add songs to account playlists. 📱
- Comments: read, post, reply, like, load more/replies. Parser tested
  against real data; posting awaits sign-in testing. 📱
- Plays reported to account history. 📱

### 5.4 Lyrics

- Source priority: Unison (Better Lyrics community, word-timed TTML/LRC) →
  YouTube Music timed lyrics → LRCLIB. ✅ parsers tested
- Line highlight, tap a line to seek, timing offset. ✅
- Translation + romanization (Unison translate, Google fallback). 📱
- The official Better Lyrics stream is not used because it needs an
  official-build key that must not be shared.

### 5.5 Local library

- Liked, history, downloads. ✅
- Local playlists: create, rename, reorder, export M3U, cover,
  keep downloaded. 📱
- Local audio files from the phone. 📱
- Spotify playlist import. 📱

### 5.6 Listen together (jam)

- Host/join rooms on the public `jam.aerimusic.app` relay, interoperable
  with Aeri desktop (same protocol, hand-rolled WebSocket). 📱
- Guests can request songs; the host controls guest permissions
  (control/queue). 📱
- Not yet: automatic reconnect, full guest waiting cap, by/owner metadata.

### 5.7 Scrobbling & integration

- Last.fm (user's own API key) and ListenBrainz (token). 📱
- Command palette, backup/restore, update check, HTTP proxy, restricted
  mode, hide explicit, song-info language/country. 📱

### 5.8 Appearance

- Bundled theme presets + `themes.aerimusic.app` marketplace,
  light/dark/system, accent from cover, font size, start page. 📱
- Blurred artwork Now Playing backdrop, rounded artwork, floating mini
  player, ripple on every touch element, dark rounded dialogs,
  status/navigation bars following the theme. ✅ (v2.1 polish)
- The sign-in window must always be the frontmost layer (never hidden
  behind the Settings dialog). ✅ (v2.0 bug, fixed in v2.1)

## 6. Non-functional requirements

- **Size & performance**: APK < 1 MB (currently ±300 KB), no AndroidX/
  Gradle, programmatic Java UI, `MediaPlayer` + foreground service.
- **Compatibility**: Android 8.0+; AAC preferred because `MediaPlayer`
  supports it on every device.
- **Security & privacy**:
  - Session cookies and OAuth tokens encrypted with AES-GCM under an
    Android Keystore key; never written to the repo, logs, or chat.
  - No first-party analytics/tracking.
  - The TV OAuth credentials are the public YouTube-on-TV client
    credentials (the same ones yt-dlp used); they may rotate upstream at
    any time.
- **Resilience**: expired stream URLs handled with retry + cache forget;
  visitorData is required for the visionOS player client (without it, bot
  check), captured from InnerTube responses and refreshed on failure.
- **Build & release**:
  - `android/build.sh` (aapt2 + javac + d8 + zipalign + apksigner), JDK 17.
  - Same package and signing key for every revision, versionCode raised,
    so a new APK installs over the old one.
  - GitHub Actions CI builds the APK on every `android/**` push; the
    `android-release.yml` workflow attaches the APK to GitHub Releases.
  - Note: the CI release APK is signed with a CI debug key and can
    conflict with the locally signed APK; unify the key through a repo
    secret for smooth updates from releases.

## 7. Architecture sketch

```
android/app/src/main/java/id/rahadev/aeri/
  MainActivity.java   programmatic native UI (home/search/library/page/
                      now playing/settings/sign-in/jam/…)
  PlayerService.java  foreground service: queue, crossfade/gapless, EQ,
                      SponsorBlock, video mode, media session
  Ytm.java            InnerTube WEB_REMIX (browse/search/radio/comments/
                      library/write actions), visionOS player + iOS
                      Producer fallback, Unison/LRCLIB lyrics, OAuth
                      device flow, SponsorBlock, Spotify embed parser
  JamClient.java      hand-rolled RFC6455 WebSocket to jam.aerimusic.app
  Store.java          SharedPreferences: liked/history/downloads/local
                      playlists/settings, encrypted session & tokens
  SessionCrypto.java  AES-GCM via Android Keystore
  Themes.java         theme presets + marketplace
  Scrobble.java       Last.fm + ListenBrainz
  Track.java, ImageLoader.java
```

Data flow: UI → `Ytm` (InnerTube) for catalog/library, `PlayerService` for
streams (the visionOS client returns plain URLs without a PO token),
`Store` for local state. Sign-in adds a Bearer/cookie header to the same
WEB_REMIX calls.

## 8. Success metrics

- *Use code* sign-in succeeds through to the account library appearing on
  the user's phone.
- Playback, background, lock screen, EQ/crossfade, comments, and jam
  host/join verified on a real phone without crashes.
- APK stays < 1 MB and CI stays green on every push.
- No regressions in core features (search, play, queue, lyrics) between
  versions.

## 9. Risks & mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| Google blocks WebView sign-in | Sign-in fails | OAuth device flow as the primary route; paste-cookie fallback |
| TV OAuth credentials rotated/revoked | *Use code* stops working | Paste cookie still works; watch upstream (yt-dlp/YouTube.js) |
| InnerTube changes / bot check | Search/play breaks | visitorData capture + retry, iOS Producer fallback, parsers tested on real data |
| Bearer token rejected by some endpoints | Library/write actions partially fail | Test with a real account; cookie fallback for those endpoints |
| Public jam relay goes down | Jam unusable | Core features do not depend on jam; protocol is documented |
| CI signing key ≠ local key | Release updates conflict | Documented; option to unify the key via repo secret |

## 10. Roadmap

### Next (verification & fixes)

1. Test *Use code* sign-in end to end on the phone; fix any endpoint that
   rejects Bearer.
2. Verify the uploads browse ID and the Spotify playlist parser.
3. Test jam against a real desktop room; add reconnect.
4. Unify the CI release signing key with the local key (repo secret).

### Feature candidates

- Comments: Top/Newest sort, image attachments, creator badge.
- Lyrics: NetEase/QRC/YRC/Lyricsfile sources, Unison submitter credit.
- Themes: download counting, update checks, `aeri://theme/…` deep links,
  animated kawarp backdrop.
- Account playlists: edit/delete, reorder, cover upload, collaborative.
- Podcasts: episode progress & sync.
- Downloads: metadata tagging, format conversion.
- True silence detection for skip-silence.

### Permanently out of scope

Premium high bitrate, Discord RPC, Chromecast/AirPlay, vocal removal,
song recognition (see Non-goals).

## 11. Version history

| Version | Contents |
|---|---|
| 1.0 (`8727d67`) | Core native remake: home/search/pages, queue/shuffle/repeat/radio, synced lyrics, liked/history/downloads, theme accents, background playback |
| 2.0 (`4ee8b3b`) | Near-desktop parity: sign-in + account library, moods/charts/new releases, podcasts, suggestions, paste-a-link + Spotify import, local playlists/files, gapless/crossfade, normalization, SponsorBlock, EQ, video, visualizer, word lyrics + translation, comments/related, jam, scrobbling, themes + marketplace, command palette, backup |
| 2.1 (`251ee5b`) | Fixed sign-in window hidden behind the Settings dialog; full UI polish pass |
| 2.2 (`d217d35`, release `android-v2.2`) | OAuth TV device sign-in (*Use code*), Firefox-UA WebView, paste-cookie fallback |
