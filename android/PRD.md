# PRD — Aeri for Android

| | |
|---|---|
| Produk | Aeri for Android (remake native dari Aeri desktop) |
| Repo | `RahadyanDev/aeri` (fork dari `grapedjuice/aeri`), folder `android/` |
| Package | `id.rahadev.aeri` |
| Versi saat PRD ditulis | 2.2 (versionCode 4), release `android-v2.2` |
| Minimum Android | 8.0 (API 26), target API 35 |
| Lisensi | GPL-3.0 (mengikuti upstream) |
| Status | v2.2 terbit; login OAuth & beberapa fitur menunggu verifikasi di HP pengguna |

## 1. Ringkasan

Aeri desktop adalah client YouTube Music native (Rust, tanpa Electron) untuk
Windows/macOS/Linux. Aeri for Android adalah remake native-nya untuk HP:
bukan WebView wrapper, UI digambar native dan audio diputar lewat foreground
service, sehingga musik tetap jalan saat layar mati, dari lock screen, dan
dari notifikasi.

Tujuan produknya sederhana: pengalaman Aeri desktop sedekat mungkin di
mobile — dengar musik tanpa wajib login, dan kalau login, library akun ikut
terbawa — dalam APK kecil (sekitar 300 KB) yang ringan di HP kelas menengah.

## 2. Latar belakang & masalah

- YouTube Music resmi berat, iklan untuk pengguna gratis, dan fitur seperti
  lirik karaoke per kata, SponsorBlock, crossfade, dan listen-together tidak
  tersedia.
- Aeri desktop sudah menyelesaikan itu di PC, tapi tidak ada versi mobile-nya.
- Client YTM pihak ketiga yang ada umumnya besar, berbasis WebView, atau
  berhenti di fitur dasar.

## 3. Pengguna sasaran

- Pengguna Aeri desktop yang mau pengalaman yang sama di HP.
- Pendengar YouTube Music tanpa Premium yang mau dengar tanpa iklan dan
  tanpa wajib akun.
- Pengguna teknis yang menghargai APK kecil, open source, dan bisa
  di-build sendiri tanpa Gradle.

Persona utama saat ini: pemilik fork sendiri (Rizqy), HP Infinix NOTE 12
2023, memakai Aeri di PC dan mau versi mobile-nya.

## 4. Tujuan & non-tujuan

### Tujuan

1. Playback inti setara desktop: queue, shuffle/smart shuffle, repeat,
   autoplay radio, gapless, crossfade, normalisasi, EQ, SponsorBlock.
2. Browse & search lengkap: home/explore, moods & genres, charts, new
   releases, podcast/episode, suggestions, paste link.
3. Login Google yang benar-benar bisa dipakai di HP, membawa library akun
   dan aksi tulis (like, follow, playlist, komentar).
4. Lirik karaoke per kata + terjemahan/romanisasi.
5. Listen-together (jam) yang interoperabel dengan Aeri desktop.
6. Personalisasi: tema preset + marketplace, light/dark/system.
7. Ringan: APK < 1 MB, tanpa AndroidX, tanpa Gradle.

### Non-tujuan (sengaja tidak dikerjakan)

- Stream Premium bitrate tinggi (playback login tetap kualitas standar).
- Discord Rich Presence (tidak ada IPC lokal di Android).
- Chromecast/AirPlay/DLNA.
- Vocal removal / sing mode, song recognition.
- Editor tema, sinkronisasi progres episode podcast.
- Menggantikan aplikasi YouTube (video) secara umum; mode video hanya
  toggle di Now Playing.

## 5. Fitur & kebutuhan fungsional

Status: ✅ selesai & teruji desktop/parser, 📱 selesai tapi menunggu uji di
HP, 🔜 direncanakan.

### 5.1 Playback

| Fitur | Status | Catatan |
|---|---|---|
| Queue: reorder, remove, find, clear (keep current) | ✅ | Long-press baris queue |
| Shuffle, smart shuffle (long-press shuffle) | 📱 | Smart shuffle menambah lagu mirip dari radio |
| Repeat off/all/one, A-B repeat | 📱 | |
| Autoplay radio (Up next) | ✅ | Bisa dimatikan di Settings |
| Gapless & crossfade 0–12 detik | 📱 | Crossfade diatur di Settings |
| Normalisasi volume (loudness) | 📱 | Tidak pernah boost, hanya menurunkan |
| SponsorBlock (skip bagian non-musik) | 📱 | Kategori music_offtopic/sponsor/selfpromo/interaction |
| Skip silence di akhir lagu | 📱 | Aproksimasi trim akhir, bukan deteksi sunyi asli |
| Speed 0.5–2×, keep-pitch / vinyl pitch, transpose | 📱 | |
| Sleep timer | ✅ | |
| Background playback, media session, notifikasi | 📱 | Prev/play-pause/next/close |
| Audio focus, ducking, headset unplug pause | 📱 | |
| Equalizer + preset, bass boost, virtualizer | 📱 | |
| Mode video, visualizer | 📱 | Visualizer butuh izin mikrofon |
| Download ke `Music/Aeri`, offline playback | 📱 | Folder per playlist, keep-playlist-downloaded |

### 5.2 Browse & search

- Home/Explore shelves, listen again (login), moods & genres, charts,
  new releases. ✅
- Search lagu/video/album/artis/playlist/podcast/episode, suggestions,
  riwayat search. ✅
- Paste link YouTube/YouTube Music/Spotify di search: langsung play,
  buka halaman, atau import playlist Spotify jadi playlist lokal. 📱
  (matching Spotify berbasis search, bisa meleset)
- Halaman album/playlist/artis/mood/podcast: Play all, Shuffle,
  Download all. ✅
- Deep link `music.youtube.com`, `youtube.com`, `youtu.be`. 📱

### 5.3 Akun & login

Google memblokir login dari WebView tertanam ("browser or app may not be
secure"), dan OAuth client buatan sendiri tidak akan diberi scope YouTube
tanpa verifikasi app oleh Google. Karena itu ada tiga jalur, urutan
rekomendasi:

1. **OAuth TV device flow (utama)** 📱 — tombol *Use code*: app menampilkan
   kode, pengguna approve di `google.com/device` lewat browser asli, app
   polling token, lalu memakai `Authorization: Bearer` untuk panggilan
   InnerTube login. Refresh token tersimpan terenkripsi (Android Keystore)
   dan diperbarui otomatis. Endpoint device code sudah diverifikasi hidup;
   alur penuh menunggu uji approve dengan akun asli.
2. **WebView user-agent Firefox** 📱 — trik client YTM lain, kadang lolos.
3. **Paste cookie** 📱 — tempel header cookie dari browser PC, divalidasi
   ke endpoint akun, tersimpan terenkripsi.

Setelah login:

- Library akun: liked music, playlist, album, artis diikuti, podcast,
  history, uploads. 📱 (browse ID uploads masih tebakan, perlu verifikasi)
- Aksi tulis: like/dislike, follow artis, save album/playlist, buat
  playlist, tambah lagu ke playlist akun. 📱
- Komentar: baca, post, reply, like, load more/replies. Parser teruji
  data asli; posting menunggu uji login. 📱
- Play tercatat ke history akun. 📱

### 5.4 Lirik

- Prioritas sumber: Unison (Better Lyrics community, TTML/LRC per kata) →
  YouTube Music timed lyrics → LRCLIB. ✅ parser teruji
- Highlight per baris, tap baris untuk seek, offset timing. ✅
- Terjemahan + romanisasi (Unison translate, fallback Google). 📱
- Stream resmi Better Lyrics tidak dipakai karena butuh key build resmi
  yang tidak boleh dibagikan.

### 5.5 Library lokal

- Liked, history, downloads. ✅
- Playlist lokal: buat, rename, reorder, export M3U, cover, keep
  downloaded. 📱
- File audio lokal dari HP. 📱
- Import playlist Spotify. 📱

### 5.6 Listen together (jam)

- Host/join room di relay publik `jam.aerimusic.app`, interoperabel dengan
  Aeri desktop (protokol yang sama, WebSocket ditulis tangan). 📱
- Guest bisa request lagu; host mengatur izin guest (kontrol/queue). 📱
- Belum: reconnect otomatis, guest waiting cap penuh, metadata by/owner.

### 5.7 Scrobbling & integrasi

- Last.fm (API key pengguna sendiri) dan ListenBrainz (token). 📱
- Command palette, backup/restore, cek update, proxy HTTP, restricted
  mode, hide explicit, bahasa/negara info lagu. 📱

### 5.8 Tampilan

- Preset tema bawaan + marketplace `themes.aerimusic.app`, light/dark/
  system, aksen dari cover, ukuran font, start page. 📱
- Backdrop Now Playing blur dari artwork, artwork sudut melengkung,
  mini player melayang, ripple di semua elemen sentuh, dialog gelap
  rounded, status/navigation bar mengikuti tema. ✅ (v2.1 polish)
- Window login harus selalu di lapisan paling depan (tidak boleh tertutup
  dialog Settings). ✅ (bug v2.0, diperbaiki v2.1)

## 6. Kebutuhan non-fungsional

- **Ukuran & performa**: APK < 1 MB (saat ini ±300 KB), tanpa AndroidX/
  Gradle, UI programmatic Java, `MediaPlayer` + foreground service.
- **Kompatibilitas**: Android 8.0+; AAC diprioritaskan karena didukung
  `MediaPlayer` di semua device.
- **Keamanan & privasi**:
  - Cookie sesi dan token OAuth terenkripsi AES-GCM dengan kunci Android
    Keystore; tidak pernah ditulis ke repo/log/chat.
  - Tidak ada analytics/tracking sendiri.
  - Kredensial OAuth TV adalah kredensial publik client YouTube-on-TV
    (yang sama dipakai yt-dlp); bisa dirotasi upstream sewaktu-waktu.
- **Ketahanan**: stream URL kedaluwarsa ditangani retry + lupakan cache;
  visitorData wajib untuk player client visionOS (tanpa itu kena bot
  check), ditangkap dari respons InnerTube dan di-refresh saat gagal.
- **Build & rilis**:
  - `android/build.sh` (aapt2 + javac + d8 + zipalign + apksigner), JDK 17.
  - Package dan signing key yang sama untuk setiap revisi, versionCode
    naik, supaya APK baru menimpa yang lama.
  - CI GitHub Actions build APK tiap push `android/**`; workflow
    `android-release.yml` menempelkan APK ke GitHub Release.
  - Catatan: APK release dari CI ditandatangani kunci debug CI, bisa
    bentrok dengan APK bertanda tangan lokal; samakan kunci lewat secret
    repo bila ingin update mulus dari release.

## 7. Arsitektur singkat

```
android/app/src/main/java/id/rahadev/aeri/
  MainActivity.java   UI native programmatic (home/search/library/page/
                      now playing/settings/login/jam/…)
  PlayerService.java  foreground service: queue, crossfade/gapless, EQ,
                      SponsorBlock, video mode, media session
  Ytm.java            InnerTube WEB_REMIX (browse/search/radio/komentar/
                      library/aksi tulis), player visionOS + iOS Producer
                      fallback, lirik Unison/LRCLIB, OAuth device flow,
                      SponsorBlock, Spotify embed parser
  JamClient.java      WebSocket RFC6455 tulisan tangan ke jam.aerimusic.app
  Store.java          SharedPreferences: liked/history/downloads/playlist
                      lokal/settings, sesi & token terenkripsi
  SessionCrypto.java  AES-GCM via Android Keystore
  Themes.java         preset + marketplace tema
  Scrobble.java       Last.fm + ListenBrainz
  Track.java, ImageLoader.java
```

Data mengalir: UI → `Ytm` (InnerTube) untuk katalog/library, `PlayerService`
untuk stream (visionOS client mengembalikan URL polos tanpa PO token),
`Store` untuk state lokal. Login menambah header Bearer/cookie ke panggilan
WEB_REMIX yang sama.

## 8. Metrik keberhasilan

- Login *Use code* berhasil sampai library akun tampil di HP pengguna.
- Putar lagu, background, lock screen, EQ/crossfade, komentar, dan jam
  host/join terverifikasi di HP asli tanpa crash.
- APK tetap < 1 MB dan CI hijau di setiap push.
- Tidak ada regresi fitur inti (search, play, queue, lirik) antar versi.

## 9. Risiko & mitigasi

| Risiko | Dampak | Mitigasi |
|---|---|---|
| Google memblokir WebView login | Login gagal | OAuth device flow sebagai jalur utama; paste cookie cadangan |
| Kredensial OAuth TV dirotasi/dicabut | *Use code* berhenti | Paste cookie tetap jalan; pantau upstream (yt-dlp/YouTube.js) |
| InnerTube berubah / bot check | Search/play rusak | visitorData capture + retry, fallback iOS Producer, parser diuji data asli |
| Bearer token ditolak sebagian endpoint | Library/aksi tulis gagal sebagian | Uji dengan akun asli; fallback cookie untuk endpoint itu |
| Relay jam publik mati | Jam tidak bisa dipakai | Fitur inti tidak bergantung jam; protokol terdokumentasi |
| Signing key CI ≠ lokal | Update dari release bentrok | Dokumentasikan; opsi samakan kunci via secret |

## 10. Roadmap

### Berikutnya (verifikasi & perbaikan)

1. Uji login *Use code* end-to-end di HP; perbaiki endpoint yang menolak
   Bearer bila ada.
2. Verifikasi browse ID uploads dan parser playlist Spotify.
3. Uji jam melawan room desktop asli; tambah reconnect.
4. Samakan signing key release CI dengan kunci lokal (secret repo).

### Kandidat fitur

- Komentar: sort Top/Newest, lampiran gambar, badge creator.
- Lirik: sumber NetEase/QRC/YRC/Lyricsfile, kredit submitter Unison.
- Tema: download counting, update check, deep link `aeri://theme/…`,
  backdrop animasi kawarp.
- Playlist akun: edit/hapus, reorder, cover upload, kolaboratif.
- Podcast: progres episode & sinkronisasi.
- Download: tagging metadata, konversi format.
- Deteksi sunyi asli untuk skip-silence.

### Di luar cakupan tetap

Premium bitrate tinggi, Discord RPC, Chromecast/AirPlay, vocal removal,
song recognition (lihat Non-tujuan).

## 11. Riwayat versi

| Versi | Isi |
|---|---|
| 1.0 (`8727d67`) | Remake native inti: home/search/halaman, queue/shuffle/repeat/radio, lirik sinkron, liked/history/downloads, aksen tema, background playback |
| 2.0 (`4ee8b3b`) | Mendekati paritas desktop: login + library akun, moods/charts/new releases, podcast, suggestions, paste link + Spotify import, playlist/file lokal, gapless/crossfade, normalisasi, SponsorBlock, EQ, video, visualizer, lirik per kata + terjemahan, komentar/related, jam, scrobble, tema + marketplace, command palette, backup |
| 2.1 (`251ee5b`) | Perbaikan window login tertutup dialog Settings; polish UI menyeluruh |
| 2.2 (`d217d35`, release `android-v2.2`) | Login OAuth TV device flow (*Use code*), WebView UA Firefox, paste-cookie fallback |
