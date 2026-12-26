# SmartYT Lite (SmartYTPlayer)

Pemutar YouTube Android yang ringan untuk **HP, Tablet, serta Android TV / STB** (termasuk STB IndiHome). Mendukung tampilan adaptif Mobile/TV, navigasi remote D-Pad, pemilihan kualitas video, mode audio saja, riwayat & playlist lokal, serta halaman channel tanpa perlu login akun Google.

> **Versi terbaru:** `v1.0.1` (`com.scanpro.smartyt`) | **Min Android:** 4.1 (`minSdk 16`) | **Target SDK:** 34

## Fitur Utama

### Mobile & Tablet
- Feed **Beranda** (chip kategori: Semua, Musik, Berita, Gaming, Teknologi, Live, Podcast, Olahraga), **Shorts**, **Live**, **Pencarian**, dan **Riwayat**.
- Pencarian kata kunci maupun **putar langsung dari link / ID YouTube**.
- **Mini-player** persisten saat berpindah layar di aplikasi.
- Gestur **swipe-down** di player portrait untuk kembali ke feed.
- **Halaman Channel** dengan klik avatar atau nama channel dari daftar video maupun player.
- **Playlist Lokal**: buat playlist dan simpan video lewat tombol menu titik tiga di kartu video.
- **Rekomendasi Beranda** berbasis riwayat tontonan lokal (bisa dihapus kapan saja).

### Mode Android TV / STB
- Muncul di launcher TV (`LEANBACK_LAUNCHER`) dan tidak mewajibkan layar sentuh.
- Mode tampilan dapat diatur di **Setelan -> Pilih Mode Tampilan** (`Auto`, `Paksa Mode TV / STB`, atau `Paksa Mode Mobile / Tab`).
- **Pencarian TV 3 Seksi Horizontal** lengkap dengan bar lompat cepat:
  - **Video** (2 baris horizontal, otomatis menjadi 1 baris jika hasil sedikit)
  - **Shorts** (1 baris horizontal)
  - **Live** (1 baris horizontal di bawah Shorts, tampil hanya jika ada hasil live)
- **Tombol Channel di Player TV** (`Ch: <Nama Channel>`) yang dapat dipilih pakai D-Pad untuk langsung membuka halaman channel.

### Pemutar Video & Kualitas
- Berbasis **ExoPlayer (`SimpleExoPlayer`)** dengan layanan latar depan (`mediaPlayback`) dan dukungan **Picture-in-Picture (PiP)**.
- **Pilihan Resolusi (VisionOS)**: `Auto`, resolusi yang tersedia (hingga `1080p`, `720p`, `480p`, `360p`, `240p`, `144p`), serta **Audio Saja**.
- **Autoplay Berikutnya** (`ON/OFF`) dan pengaturan **Kualitas Default** di Setelan.
- `ChunkedYoutubeDataSource` untuk pembacaan stream video bertahap yang lebih stabil.
- Pembaruan konfigurasi InnerTube/modul jarak jauh melalui `updates/module_version.json`.

## Unduhan

Unduh APK terbaru dari halaman rilis GitHub:

- **Rilis terbaru:** [Releases Latest](https://github.com/aanarewak/SmartYTPlayer/releases/latest)
- **Semua rilis:** [All Releases](https://github.com/aanarewak/SmartYTPlayer/releases)

Untuk memverifikasi integritas file menggunakan `SHA256SUMS.txt` di PowerShell:

```powershell
Get-FileHash .\SmartYTPlayer-v1.0.1.apk -Algorithm SHA256
```

> Catatan: jika secret keystore belum diisi di GitHub Actions, workflow akan menghasilkan file `-unsigned.apk`. Untuk pemasangan di HP atau STB, gunakan APK yang sudah di-sign atau hasil build debug (`assembleDebug`).

## Kontrol Remote STB / Android TV di Player

| Tombol Remote | Fungsi |
| :--- | :--- |
| `OK` / `Enter` | Play / Pause (dan menampilkan kontrol jika tersembunyi) |
| `Kiri` / `Kanan` | Seek -10 detik / +10 detik (selain Live) |
| `Atas` / `Bawah` | Menampilkan kontrol & berpindah fokus antara bar atas (Channel/Kualitas/AP/Audio/Stop) dan Play/Pause |
| `Menu` / `Info` | Menampilkan kontrol dan memfokuskan bar atas |
| `Play` / `Pause` / `Play-Pause` | Kendali pemutaran media |
| `Rewind` / `Fast Forward` | Seek -10 detik / +10 detik (selain Live) |
| `CH+` / `Next` & `CH-` / `Previous` | Video berikutnya / sebelumnya |
| `Stop` | Hentikan pemutaran & tutup player |
| `Back` | Keluar dari player |

## Struktur Proyek

```text
app/src/main/java/com/scanpro/smartyt/
|-- MainActivity.java            # Feed utama, pencarian, tab, mini-player, setelan, seksi TV
|-- ChannelActivity.java         # Halaman daftar video channel
|-- core/
|   |-- AppPrefs.java            # Preferensi autoplay & kualitas default
|   |-- ChannelExtractor.java    # Ekstraktor data channel
|   |-- FeedCache.java           # Cache item feed
|   |-- HistoryHelper.java       # Riwayat lokal & peringkat rekomendasi
|   |-- HttpClientProvider.java  # HTTP client
|   |-- InnerTubeExtractor.java  # Ekstraktor feed, pencarian & stream InnerTube
|   |-- PlayHandoff.java         # Handoff metadata/channelId antar layar
|   |-- PlaylistHelper.java      # Manajemen playlist lokal
|   |-- ResolvedStream.java      # Model URL stream hasil resolve
|   |-- VideoItem.java           # Model item video
|   `-- VisionOsResolver.java    # Resolusi & cache daftar kualitas video
|-- player/
|   |-- ChunkedYoutubeDataSource.java # DataSource stream bertahap
|   |-- PlayerActivity.java      # UI player, PiP, kontrol kualitas & remote TV
|   `-- PlayerService.java       # Foreground service ExoPlayer & antrean putar
`-- ui/
    |-- UiIconDrawable.java      # Ikon UI programatis
    `-- VideoAdapter.java        # Adapter kartu mobile, TV grid/card, shorts & related
updates/
`-- module_version.json          # Konfigurasi remote versi client InnerTube & modul DEX
```

## Build dari Source

### Prasyarat
- **JDK 17**
- **Android SDK** (Platform 34 / Build Tools 34.0.0)

### Perintah Build (Windows PowerShell)
```powershell
# Build APK Debug
.\gradlew assembleDebug

# Install langsung ke HP / STB yang terhubung via ADB
.\gradlew installDebug
```

File hasil build debug berada di:
`app\build\outputs\apk\debug\app-debug.apk`

## Rilis Otomatis (GitHub Actions)

Workflow `.github/workflows/release.yml` berjalan otomatis saat tag didorong ke GitHub:
- Tag `v*` (misalnya `v1.0.1`): membangun APK rilis, membuat `SHA256SUMS.txt`, dan memublikasikan GitHub Release.
- Tag `dex-v*`: membangun modul Dynamic DEX (`extractor_v<versi>.dex`).

Secret repositori opsional untuk penandatanganan APK rilis:
- `KEYSTORE_BASE64`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD` *(opsional; default memakai `KEYSTORE_PASSWORD`)*

## Pembaruan Konfigurasi Remote

Aplikasi memeriksa pembaruan konfigurasi dari:
`[https://raw.githubusercontent.com/aanarewak/SmartYTPlayer/main/updates/module_version.json](https://raw.githubusercontent.com/aanarewak/SmartYTPlayer/main/updates/module_version.json)`

URL sumber pembaruan ini juga dapat diubah melalui menu **Setelan** di dalam aplikasi.