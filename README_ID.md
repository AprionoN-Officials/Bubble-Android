<div align="center">

<img src="docs/assets/v1.2/bubble-1.2.3-hero-banner.jpg" alt="Bubble v1.2.2 + v1.2.3 — Banner Material You 3 Expressive" width="100%" />

# Bubble

**Terjemahkan, deteksi, dan cari informasi apa pun langsung dari layar Anda.**

Asisten layar Android yang ringan dan mengutamakan privasi untuk penerjemahan langsung adaptif di layar, OCR & terjemahan neural offline, pilih teks terfokus, deteksi konten pintar & konversi mata uang ketat di dalam seleksi, serta pencarian visual multi-mesin — tanpa root.

[English](README.md) | **Bahasa Indonesia**

[![Android](https://img.shields.io/badge/Android-7.0%2B%20(API%2024%E2%80%9335)-3DDC84?style=flat-square&logo=android&logoColor=white)](app/build.gradle.kts)
[![Versi](https://img.shields.io/badge/Versi-1.2.3-2196F3?style=flat-square)](app/build.gradle.kts)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](build.gradle.kts)
[![Gradle](https://img.shields.io/badge/Gradle-8.9-02303A?style=flat-square&logo=gradle&logoColor=white)](gradle/wrapper/gradle-wrapper.properties)
[![Rilis](https://img.shields.io/badge/Unduh-GitHub%20Releases-181717?style=flat-square&logo=github)](https://github.com/AprionoN-Officials/Bubble-Android/releases)
[![Telegram](https://img.shields.io/badge/Telegram-Grup%20Komunitas-26A5E4?style=flat-square&logo=telegram&logoColor=white)](https://t.me/BubbleAndroid)
[![Terjemahkan](https://img.shields.io/badge/Terjemahkan-Studio%201%3A1%20(v1.2.2)-0EA5E9?style=flat-square&logo=googletranslate&logoColor=white)](https://bubble.is-a.si/live.html)
[![Lisensi: GPL v3](https://img.shields.io/badge/Lisensi-GPLv3-blue?style=flat-square)](LICENSE)

</div>

---

## Pembaruan v1.2.3 — Perbaikan Kritis Mode AUTO, Cakupan Seleksi, Background Adaptif & Changelog

- **Bebas Halusinasi Bahasa Mode AUTO (`#28`):** Menghapus bypass ambang kepercayaan saat `ocrLangHint == null` di `ScriptLanguageResolver` dan menambahkan konsensus bahasa dominan per blok agar teks Latin pendek tidak lagi salah mendeteksi bahasa asing acak.
- **Terjemahan Ketat Sesuai Area Seleksi (`#28`):** Menggambar, mengubah ukuran, atau menggeser kotak seleksi selalu menerjemahkan secara ketat hanya area di dalam kotak pilihan Anda.
- **Pemulihan Background Adaptif & Font v1.2.1 (`#28`):** Mempertahankan snapshot layar di jalur Accessibility maupun MediaProjection, mengembalikan batas minimum font `8.5dp` seperti `v1.2.1`, serta memperbaiki Ketuk-untuk-Perluas pada blok terjemahan.
- **Tombol Apa yang Baru Dinamis & Popup Update (`#28`):** Tombol "Apa yang Baru" kini otomatis mengikuti versi aplikasi dan popup changelog selalu tampil 1× setiap pembaruan versi.

## Pembaruan v1.2.2 — Adaptive Overlay Expand, Manajer Siap Offline, BYOR AI & Penyempurnaan UX Material You 3

- **Adaptive Overlay Terbaca & Tap-to-Expand (`#20`, `#24`):** Batas minimum huruf `10.5dp` pada tombol UI sempit dengan pemotongan rapi, serta kartu terjemahan lengkap 1 ketuk (`ExpandedTranslationCardHelper`) — terinspirasi dari masukan `@littleglitchdev`.
- **Status Siap Offline & Uji Mode Pesawat (`#21`, `#24`):** Badge **Offline-Ready** per pasangan bahasa di Manajer Bahasa lengkap dengan tombol **Tes Offline Sekarang (Aman Mode Pesawat)** — terinspirasi dari masukan `@codeonroids`.
- **Terjemahan Online BYOR (Gemini & ChatGPT) + Hemat Token (`#22`, `#24`):** Dukungan endpoint kustom opt-in dengan enkripsi API key **Android Keystore (`AES/GCM`)**, template Gemini & ChatGPT lengkap dengan deteksi model otomatis, Smart Batching, retry `429/503`, cache RAM 1.024 entri, serta **Smart Network-Aware Routing** (Online saat terhubung → fallback Offline otomatis).
- **Penyempurnaan UX Material You 3 Expressive & Stabilitas (`#24`):**
  - Tab **Terjemahan** disederhanakan (`Offline (Cepat & Akurat)` vs `Online (BYOR)` dengan default ML Kit), sementara opsi lanjutan ONNX / PaddleOCR / Tesseract dirapikan di dalam dropdown **Pengaturan Lanjutan**.
  - Daftar **Mesin Pencari Visual & Teks** kini ringkas di dalam dropdown **Kelola Mesin**.
  - **Auto-Hide panel seleksi 5 detik** dengan indikator hitung mundur di pojok (`Menu · 5s`), pengaman race condition seleksi (`selectionGeneration`), serta perbaikan anti upload ganda di `VisualSearchWebActivity` sambil tetap menghormati browser pilihan (Firefox, Iceraven, dll.).

---

## Pembaruan Sebelumnya (v1.2.1 / v1.2.0)

- **Imported Model Manager `[BARU]` & Dialog Impor PaddleOCR Persisten (`#18`):** Kelola model Deteksi & Rekognisi PaddleOCR ONNX aktif maupun yang diimpor (ganti model, hapus, unduh, dan cek pembaruan), ikat pasangan `.onnx` + `.txt` rekognisi menjadi 1 model tervalidasi (pengecekan `vocabSize` vs kamus), serta pilih jenis model Deteksi atau Rekognisi di dalam dialog impor yang tidak langsung menutup.
- **Kontrol Deteksi Pintar, Mode Mandiri & Popup Bebas Duplikat (`#16`, `#19`):** Opsi **Jeda Terjemah Otomatis saat Deteksi Pintar menemukan item**, tombol mandiri **Deteksi Pintar** di Panel Aksi, pembatalan otomatis timer Pencarian Visual saat berinteraksi dengan Deteksi Pintar, **jaminan maksimal 1 popup per seleksi** lengkap dengan deduplikasi QR/URL/Email/Telepon + pill `Semua (N) ▾` di kartu QR, serta tombol **Hapus Mesin Pencari** dengan pengaman minimal 1 mesin.
- **Seamless In-Place Adaptive Translation Overlay (`#7`):** Mencuplik piksel warna median dan gradien vertikal asli di balik setiap baris teks, memilih warna teks berkontras tinggi secara otomatis (`WCAG 4.5:1`) dengan penyesuaian ukuran `StaticLayout` sehingga kotak terjemahan menyatu alami pada komik/manga, artikel web, game, maupun aplikasi gelap/terang.
- **3 Mesin OCR Hibrida + Deteksi `AUTO` Multi-Script CJK (`#9`, `#17`):** **ML Kit** (unbundled Google Play Services) menjalankan pengenalan **Jepang (`日本語`), Korea (`한국어`), dan Mandarin (`中文`)** secara paralel pada mode terjemah `AUTO` (dengan fallback CJK otomatis meski model PaddleOCR Latin sedang aktif), berdampingan dengan paket opsional **PaddleOCR Mobile (`PP-OCRv4`/`PP-OCRv5` ONNX)** serta **Tesseract 5** `.traineddata` permanen.
- **Offline Neural NMT (`Opus-MT INT8 ONNX`) & Smart Bridge (`#10`, `#13`):** Tokenizer SentencePiece Unigram Kotlin murni + 8 paket model neural INT8 Opus-MT on-demand dengan dukungan pasangan langsung maupun **Pivot Bahasa Inggris Otomatis** secara offline (mis. `JA → EN → ID`), deteksi bahasa *Script-First* deterministik, cadangan ML Kit transparan (59 bahasa), serta **Konfirmasi Unduh Model `~30 MB`**.
- **Tab Khusus `Deteksi` (8 Tab Navigasi) & Pembatasan Ketat Di Dalam Seleksi (`#5`, `#15`):** Navigasi Material 3 Expressive diperluas menjadi **8 tab** (**Umum**, **Terjemahan**, **Pencarian**, **Deteksi**, **Seleksi**, **Panel**, **Tampilan**, **Lainnya**) dengan lencana fitur `BARU` kumulatif. Seluruh detektor (**Kode QR**, **Penyambung URL Terputus Lintas-Baris**, **Email**, **Nomor Telepon**, **Konverter Suhu/Satuan Eksak Offline**, dan **Konverter 25 Mata Uang Offline-First**) memindai **100% ketat hanya di dalam kotak seleksi aktif** pada resolusi tinggi dan tampil rapi di popup Material 3 Expressive **`Semua (N) ▾`**.
- **Dukungan Penuh Bahasa Arab (`ar`) RTL & Studio Lokalisasi (`#4`, `#8`):** Lokalisasi antarmuka Bahasa Arab lengkap (kontribusi [@Ultrate](https://github.com/Ultrate)) dengan pembalikan tata letak cermin RTL di seluruh aplikasi dan overlay, Live Pipeline Preview terlokalisasi (`EN / ID / AR`), serta pembaruan Web Translation Studio 1:1.
- **Cadangan Pengaturan JSON Lokal (SAF), Pemilih Aplikasi Safe Mode & Diagnostik Aman Privasi (`#6`, `#11`, `#12`, `#14`):** Ekspor/impor pengaturan `.json` berversi lewat Android SAF (tanpa cloud & tanpa izin penyimpanan luas), **Pemilih Aplikasi Terpasang Safe Mode** dengan pencarian cepat (`ACTION_MAIN` `<queries>`, nol `QUERY_ALL_PACKAGES`), dukungan Firefox/Brave Custom Tabs, dialog *"Yang Baru"* 1× pasca-update, pengingat dukungan pintar 3 hari (`SHOW_ON_FIRST_USE = false`), log diagnostik ring-buffer 400 baris (tidak pernah mencatat teks layar), serta APK Release *signed* **< 20 MB** (**`18,27 MB`** `arm64-v8a` / **`16,80 MB`** `armeabi-v7a`). Lihat detail lengkap di [CHANGELOG.md](CHANGELOG.md).

---

## Tentang Bubble

Memahami aplikasi, komik/manga, game, artikel, harga mata uang asing, atau kode QR di Android biasanya mengharuskan Anda mengambil tangkapan layar, berpindah ke berbagai aplikasi penerjemah, konverter, atau pencari gambar, mengimpor gambar, lalu kembali lagi.

**Bubble** (`com.bubble.screentools`) menyatukan seluruh alur kerja tersebut ke dalam satu overlay layar ringan yang bisa dipanggil langsung di atas aplikasi apa saja:

- **Terjemahkan teks langsung menyatu di tempat** dengan pencocokan warna latar adaptif dan model neural 100% offline.
- **Pilih dan salin teks khusus di dalam area seleksi**—termasuk teks pada gambar, tampilan aplikasi non-seleksi, dan URL panjang yang pindah baris.
- **Deteksi kode QR, tautan, email, nomor telepon, satuan/suhu, dan 25 mata uang secara otomatis** khusus di dalam kotak seleksi tanpa berpindah aplikasi.
- **Cari informasi visual dari gambar di layar** lewat 7 mesin pencari bawaan + mesin kustom dengan jeda pencarian terukur, Firefox/Brave Custom Tabs, atau WebView bawaan berpemblokir iklan.

---

## Mengapa Bubble?

| Kemampuan | Implementasi Aktual di Bubble (Terverifikasi dari Source Code) |
| --- | --- |
| **Terjemahan Adaptif Menyatu di Layar** | Mencuplik warna latar median & gradien vertikal di balik tiap blok teks (kontras `WCAG 4.5:1`) lengkap dengan tombol **Original ↔ Terjemahan** dan **Salin** sekali ketuk. |
| **Minim Perpindahan Aplikasi** | Dapat dipanggil lewat **Asisten Digital Default** (tahan tombol Home / usap pojok bawah), **Pintasan Aksesibilitas**, atau **Quick Settings Tile** tanpa meninggalkan aplikasi aktif. |
| **Tanpa Pop-up "Mulai Rekaman"** | Memanfaatkan **Asisten Digital (`VoiceInteractionService`)** di Android 7–15 atau **`AccessibilityService.takeScreenshot()`** senyap di Android 11+, menghindari dialog `MediaProjection` pada mode yang didukung. |
| **3 Mesin OCR Hibrida + CJK** | Menggabungkan **ML Kit Multi-Script** unbundled (Latin + Jepang + Korea + Mandarin), opsional **PaddleOCR v4 (ONNX Runtime)**, dan **Tesseract 5** `.traineddata` permanen dengan filter batas seleksi ketat. |
| **Dua Mesin Terjemahan Offline** | Pilih **ML Kit On-Device Translation** yang cepat (59 bahasa, dilengkapi konfirmasi unduh `~30 MB`) atau opsional **Opus-MT INT8 ONNX Neural NMT** (dengan pivot Bahasa Inggris otomatis) + cache RAM `LruCache` 256 entri. |
| **Deteksi Pintar Ketat Dalam Seleksi** | Memindai **hanya di dalam kotak seleksi aktif** untuk QR/QRIS, URL terputus lintas-baris, Email, Telepon, Satuan/Suhu offline (`°C/°F/K`, `km/mi`, `kg/lb`), dan **25 Mata Uang Offline** lewat popup terpadu **`Semua (N) ▾`**. |
| **Pencarian Visual Multi-Mesin + AdBlocker** | Mendukung **Google Lens**, **Yandex Images**, **TinEye**, **Bing Visual**, **SauceNAO**, **trace.moe**, **Buka Dengan**, mesin kustom, jeda pencarian kustom, Firefox/Brave Custom Tabs, dan AdBlocker WebView lokal. |
| **Utamakan Privasi & Di Bawah 20 MB** | Tangkapan layar penuh hanya di RAM, melewati kolom sandi, menghormati `FLAG_SECURE`, nol izin `QUERY_ALL_PACKAGES`, pemilih aplikasi Safe Mode, backup `.json` lokal SAF, diagnostik tanpa teks layar, dan APK Release **`18,27 MB`**. |

---

## Fitur Andalan & Pratinjau Visual

> Pratinjau visual di bawah ini menampilkan rekaman asli **Bubble v1.2.0** langsung dari **Infinix Hot 40 Pro (Android 13, API 33)** beserta alur pencarian visual/panel Android 14. Lihat panduan visual lengkap di **[docs/v1.2-Feature-Documentation.md](docs/v1.2-Feature-Documentation.md)** serta rekaman MP4 tajam di [`docs/assets/v1.2/videos/`](docs/assets/v1.2/videos/).

### 1. Antarmuka Material 3 Expressive 8 Tab & Hub `Deteksi`

Navigasi segmen geser di bagian atas (**Umum**, **Terjemahan**, **Pencarian**, **Deteksi**, **Seleksi**, **Panel**, **Tampilan**, **Lainnya**) dengan pill `BARU` kumulatif, state gulir tersimpan, dan pratinjau interaktif langsung.

<table>
  <tr>
    <td width="40%" align="center">
      <img src="docs/assets/v1.2/previews/01-v12-8tabs-and-detection.gif" alt="Navigasi 8 Tab Material 3 Expressive dan Tab Deteksi" width="250" /><br />
      <sub>Rekaman asli Bubble v1.2.0 · <a href="docs/assets/v1.2/videos/01-v12-8tabs-and-detection.mp4">Tonton MP4 30 FPS</a></sub>
    </td>
    <td width="60%" valign="top">
      <ul>
        <li><b>Ringkasan status real-time:</b> Pantau status Asisten Default, Aksesibilitas, Mode Tangkap Layar, Pencarian Visual, jumlah bahasa offline, dan izin Overlay langsung di tab <b>Umum</b>.</li>
        <li><b>Tab khusus <code>Deteksi</code> (v1.2.0):</b> Atur Pindai QR Otomatis, Tautan Pintar, deteksi Email &amp; Telepon, konverter Suhu/Satuan offline, serta konversi mata uang offline dalam satu tempat rapi (<a href="docs/assets/v1.2/screenshots/04-tab-detection-full.png">tangkapan penuh</a>).</li>
        <li><b>Pratinjau langsung di setiap kustomisasi:</b> Uji bentuk seleksi, susunan panel aksi, alur terjemahan, dan tema warna secara langsung sebelum memanggil overlay.</li>
      </ul>
    </td>
  </tr>
</table>

### 2. Terjemahan Layar Adaptif, 3 Mesin OCR & Neural NMT Offline

Terjemahkan area terpilih secara offline dengan overlay adaptif yang menyatu dengan warna latar, OCR multi-aksara, serta opsional penerjemah neural ONNX terkuantisasi.

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/v1.2/previews/05-v12-live-overlay-adaptive-translation.gif" alt="Overlay Terjemahan Adaptif Menyatu di Layar" width="235" /><br />
      <sub>Adaptive In-Place Overlay &amp; tombol Asli · <a href="docs/assets/v1.2/videos/05-v12-live-overlay-adaptive-translation.mp4">MP4</a></sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/v1.2/previews/02-v12-offline-ocr-neural-nmt.gif" alt="Manajer ML Kit, Tesseract 5, PaddleOCR ONNX dan Neural NMT" width="235" /><br />
      <sub>ML Kit, Tesseract 5, PaddleOCR &amp; Neural NMT · <a href="docs/assets/v1.2/videos/02-v12-offline-ocr-neural-nmt.mp4">MP4</a></sub>
    </td>
  </tr>
</table>

- **Seamless Adaptive Overlay (v1.2.0):** Mencuplik warna latar & gradien asli dengan kontras otomatis `WCAG 4.5:1` dan perataan teks `StaticLayout` sehingga terjemahan menyatu alami pada kartu terang maupun gelap.
- **ML Kit (59 bahasa) + Neural NMT (ONNX):** Konfirmasi sebelum mengunduh model ~30 MB yang belum tersedia, ditambah 8 paket neural INT8 Opus-MT opsional dengan pivot Bahasa Inggris otomatis (mis. `JA → EN → ID` offline).
- **3 Mesin OCR Hibrida:** ML Kit unbundled (Latin + Jepang + Korea + Mandarin), paket opsional **PaddleOCR v4 (ONNX)**, serta model **Tesseract 5** `.traineddata` permanen.

### 3. Pencarian Visual Multi-Mesin, Jeda Kustom, Custom Tabs & AdBlocker

Potong objek, produk, atau ilustrasi apa pun di layar dan jalankan pencarian gambar lintas mesin dengan jeda hitung mundur yang bisa diatur, Firefox/Brave Custom Tabs, atau pemblokir iklan lokal di browser pencarian bawaan Bubble.

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/v1.1/previews/05-search-delay-adblock.gif" alt="Pengaturan Jeda Pencarian dan AdBlocker" width="235" /><br />
      <sub>Jeda kustom (1d–10d / Kustom) &amp; AdBlocker · <a href="docs/assets/v1.1/videos/05-search-delay-adblock.mp4">MP4</a></sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/v1.1/previews/09-overlay-visual-search-adblock.gif" alt="Browser Pencarian Visual Kembali ke Aplikasi Sebelumnya" width="235" /><br />
      <sub>Browser pencarian bawaan → kembali ke aplikasi asal · <a href="docs/assets/v1.1/videos/09-overlay-visual-search-adblock.mp4">MP4</a></sub>
    </td>
  </tr>
</table>

- **7 Mesin Bawaan + Mesin Kustom:** Google Lens, Yandex Images, TinEye, Bing Visual Search, SauceNAO, trace.moe, dan Android *Buka Dengan*—plus mesin pencarian gambar & teks kustom ([Panduan Mesin Kustom](docs/Custom-Engine_ID.md)).
- **Jeda Pencarian & Pilihan Browser:** Pilih preset `1d`, `2d`, `5d`, `7d`, `10d`, atau durasi kustom (selalu dihormati termasuk saat berpindah dari mode Terjemahkan ke Cari), serta pilih pembukaan hasil di **Firefox / Brave Custom Tabs**, Browser Default Sistem, atau WebView bawaan Bubble.

### 4. Kustomisasi Seleksi (5 Bentuk, 4 Gaya Garis) & Seleksi Layar Penuh

Sesuaikan tampilan bingkai seleksi Anda, atau ketuk **Full Screen / Layar Penuh** saat Anda sengaja ingin memilih seluruh tampilan layar.

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/v1.1/previews/03-selection-shapes-preview.gif" alt="Pratinjau 5 Bentuk Seleksi dan 4 Gaya Garis" width="235" /><br />
      <sub>5 bentuk &amp; 4 gaya garis secara langsung · <a href="docs/assets/v1.1/videos/03-selection-shapes-preview.mp4">MP4</a></sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/v1.1/previews/06-overlay-fullscreen-selection.gif" alt="Seleksi Layar Penuh yang Tetap Bisa Diubah" width="235" /><br />
      <sub>Scan seluruh layar (tetap bisa disesuaikan) · <a href="docs/assets/v1.1/videos/06-overlay-fullscreen-selection.mp4">MP4</a></sub>
    </td>
  </tr>
</table>

- **5 Bentuk & 4 Gaya Garis:** Persegi, Membulat, Elips, Bebas (Freeform), dan Lengkung (Curved) dengan gaya Solid, Putus-Putus, Titik-Titik, atau Garis-Titik serta masking non-persegi terpadu untuk OCR dan Pencarian Visual.
- **Jaminan Deteksi Ketat Di Dalam Seleksi (v1.2.0):** Secara bawaan, seluruh detektor OCR, QR, Tautan, Email, Telepon, Satuan, dan Mata Uang membaca **100% khusus di dalam kotak seleksi aktif**—tidak pernah membocorkan elemen di luar kotak kecuali Anda mengetuk tombol **Layar Penuh**.

### 5. Deteksi Konten Pintar, Penyambung URL Terputus, Kurs Offline & Popup `Semua (N) ▾`

Bubble mengenali konten penting secara otomatis di dalam kotak seleksi dan mengelompokkan banyak temuan ke dalam popup solid **`Semua (N) ▾`** lengkap dengan chip filter kategori, tombol **Salin** per baris, dan **Salin Semua**.

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/v1.2/previews/06-v12-live-overlay-smart-detection-popup.gif" alt="Pindai QR Otomatis, Popup Semua (7) dan Pilih Teks Terfokus" width="235" /><br />
      <sub>QR → Popup <code>Semua (7) ▾</code> &amp; Pilih Teks · <a href="docs/assets/v1.2/videos/06-v12-live-overlay-smart-detection-popup.mp4">MP4</a></sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/v1.2/screenshots/17c-overlay-smart-detection-all-popup.png" alt="Popup Material 3 Expressive Semua Item Terdeteksi" width="235" /><br />
      <sub>Semua Item (7): URL Tersambung, Email, Telepon, 72°F → 22.2°C, Kurs</sub>
    </td>
  </tr>
</table>

- **Penyambung URL Lintas-Baris & Perbaikan Spasi OCR:** Menyambung kembali URL panjang yang terpotong ke baris berikutnya serta memperbaiki spasi salah baca OCR pada skema `https://`, titik domain, garis miring, dan simbol `@` email.
- **Email, Telepon, Satuan & 25+ Mata Uang Offline:** Kirim/salin email, panggil/salin nomor telepon, konversi `°C/°F/K`, `km/mi`, `cm/in`, `kg/lb`, `mph/km/h`, `L/gal` secara eksak offline, serta konversi mata uang 100% offline di overlay memakai tabel kurs lokal.
- **Pemindai QR Otomatis Terfokus:** Mem-parsing **QRIS Indonesia (EMVCo TLV)**, PayNow, DuitNow, PromptPay, UPI, **QR Wi-Fi** (sambung 1 ketuk Android 11+), URL, dan kontak di dalam seleksi.

### 6. Pemilih Aplikasi Safe Mode & Log Diagnostik Aman Privasi

Cari aplikasi perbankan & sensitif terpasang dengan ikon asli (nol `QUERY_ALL_PACKAGES`), cadangkan seluruh pengaturan lokal ke `.json` (SAF), serta tinjau log diagnostik teknis yang tidak pernah mencatat teks layar maupun gambar.

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/v1.2/previews/03-v12-safemode-picker-diagnostics.gif" alt="Pemilih Aplikasi Safe Mode dan Log Diagnostik Aman Privasi" width="235" /><br />
      <sub>Filter real-time Safe Mode &amp; Log Diagnostik · <a href="docs/assets/v1.2/videos/03-v12-safemode-picker-diagnostics.mp4">MP4</a></sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/v1.2/screenshots/18-overlay-scoped-select-text.png" alt="Mode Pilih Teks Terfokus dengan Sorotan URL Sian" width="235" /><br />
      <sub>Mode Pilih Teks Terfokus dengan sorotan URL sian siap ketuk</sub>
    </td>
  </tr>
</table>

- **Pemilih Aplikasi Safe Mode:** Pencarian instan di daftar aplikasi peluncur (`ACTION_MAIN` + `CATEGORY_LAUNCHER` `<queries>`) dengan perlindungan otomatis aplikasi keuangan/autentikator.
- **Pilih Teks Terfokus & Aksi Tautan Cerdas:** OCR potongan resolusi tinggi + filter batas seleksi ketat melewati kolom kata sandi dan menandai URL dengan warna sian untuk **Salin Link** atau **Buka Link** sekali ketuk.

### 7. Custom Action Panel, Personalisasi Tema & Bahasa Arab RTL Penuh

Sesuaikan tampilan, posisi tombol, dan arah bahasa Bubble agar menyatu sempurna dengan perangkat Anda.

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/v1.2/previews/04-v12-theme-amoled-arabic-rtl.gif" alt="Pergantian Tema Light Dark True AMOLED dan Bahasa Arab RTL" width="235" /><br />
      <sub>Tema Light, Dark, True AMOLED &amp; Arab RTL · <a href="docs/assets/v1.2/videos/04-v12-theme-amoled-arabic-rtl.mp4">MP4</a></sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/v1.1/previews/04-panel-customize.gif" alt="Kustomisasi Panel Aksi Bubble" width="235" /><br />
      <sub>Kustomisasi Panel Aksi &amp; geser urutan · <a href="docs/assets/v1.1/videos/04-panel-customize.mp4">MP4</a></sub>
    </td>
  </tr>
</table>

- **Custom Action Panel:** Tampilan bawaan ringkas **2 tombol** (`Terjemahkan` & `Cari Gambar`), dapat diperluas hingga **7 alat** (`+ Pilih Teks, Layar Penuh, Salin Gambar, Simpan Gambar, Bagikan Gambar`) dengan handle geser **`=`** bebas selip gulir dan posisi Atas / Bawah / Kiri / Kanan / Kustom.
- **Tema & Dukungan Arab (`ar`) RTL:** Ikuti Sistem, Terang, Gelap, atau **True AMOLED Black (`#000000`)**, **Material You Dynamic Color** (Android 12+), 7 palet kurasi + pemilih HEX/RGB kustom, kartu overlay solid anti-tembus, serta antarmuka lengkap **Inggris, Indonesia, dan Arab (`العربية` RTL)**.

---

## Galeri Tampilan Aplikasi (`v1.2.1`)

<table>
  <tr>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/01-tab-general.png" alt="Tab Umum v1.2" width="180" /><br />
      <sub><b>Umum</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/04a-tab-detection-qr-email.png" alt="Tab Deteksi v1.2.1" width="180" /><br />
      <sub><b>Tab Deteksi (v1.2.1)</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/10b-language-manager-paddleocr.png" alt="Imported Model Manager PaddleOCR ONNX" width="180" /><br />
      <sub><b>Imported Model Manager</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/11-language-manager-neural-nmt.png" alt="Manajer Neural NMT Opus-MT ONNX" width="180" /><br />
      <sub><b>Neural NMT (ONNX)</b></sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/16-overlay-adaptive-translation.png" alt="Terjemahan Adaptif Menyatu di Layar" width="180" /><br />
      <sub><b>Terjemahan Adaptif</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/17c-overlay-smart-detection-all-popup.png" alt="Popup Terpadu Semua Item Terdeteksi" width="180" /><br />
      <sub><b>Popup Semua (N)</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/12-safemode-app-picker.png" alt="Pemilih Aplikasi Safe Mode" width="180" /><br />
      <sub><b>Safe Mode App Picker</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/14-arabic-rtl-general.png" alt="Dukungan Penuh Bahasa Arab RTL" width="180" /><br />
      <sub><b>Arab (AR · RTL)</b></sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/10d-dialog-paddle-import-rec.png" alt="Dialog Impor PaddleOCR Persisten" width="180" /><br />
      <sub><b>Dialog Impor PaddleOCR</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/03c-dialog-delete-engine.png" alt="Konfirmasi Hapus Mesin Pencari" width="180" /><br />
      <sub><b>Hapus Mesin Pencari</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/08b-dialog-whats-new.png" alt="Apa yang Baru di Bubble v1.2.1" width="180" /><br />
      <sub><b>Apa yang Baru (v1.2.1)</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/16e-overlay-lang-picker.png" alt="Pemilih Bahasa di Live Overlay" width="180" /><br />
      <sub><b>Pemilih Bahasa Overlay</b></sub>
    </td>
  </tr>
</table>

> Lihat seluruh **47 tangkapan layar lengkap** (semua tab, popup, dialog pemilih warna/bahasa/kurs, tema Terang/AMOLED, & live overlay) di [`docs/v1.2-Feature-Documentation.md`](docs/v1.2-Feature-Documentation.md).

---

## Cara Kerja Bubble

```mermaid
flowchart LR
    A["1. Panggil Bubble\n(Asisten Digital / Aksesibilitas / QS Tile)"] --> B{"2. Gerbang Safe Mode\nAplikasi Dikecualikan / FLAG_SECURE?"}
    B -->|Diblokir| C["Hentikan, Hapus RAM\n& Tutup Overlay"]
    B -->|Diizinkan| D["3. Snapshot di RAM\n(Asisten / Aksesibilitas / MediaProjection Legacy)"]
    D --> E["4. Area Seleksi Ketat\n(atau Ketuk Layar Penuh)"]
    E -->|Terjemahkan| F["3 Mesin OCR (ML Kit CJK / Paddle ONNX / Tesseract 5)\n-> Jembatan Konteks Script-First\n-> ML Kit atau Opus-MT Neural ONNX"]
    E -->|Cari Gambar| G["Hitung Mundur Jeda Kustom\n-> Potongan Sementara (TTL 5 mnt)\n-> Lens / Custom Tabs / WebView AdBlock"]
    E -->|Deteksi Pintar| H["Pindai Area Resolusi Tinggi\n-> QR / Sambung URL / Email / Telepon / Satuan / 25 Kurs\n-> Popup Solid Semua (N)"]
    F --> I["5. Render Overlay Adaptif WCAG 4.5:1\n& Sembunyikan Kontrol Bawah"]
```

Detail arsitektur komponen lengkap tersedia di [docs/architecture.md](docs/architecture.md).

---

## Panduan Memulai (Getting Started)

1. **Instal APK:** Unduh APK rilis resmi *signed* sesuai arsitektur perangkat dari [GitHub Releases](https://github.com/AprionoN-Officials/Bubble-Android/releases) (`arm64-v8a` **18,27 MB** untuk HP Android 64-bit modern, atau `armeabi-v7a` **16,80 MB** untuk perangkat 32-bit).
2. **Pilih Mode Aktivasi (Berikan Izin Seperlunya Saja):**
   - **Opsi 1 — Asisten Digital Default (Disarankan, Android 7–15):** Buka Bubble → ketuk **Asisten Default** → pilih **Bubble**. Mode ini tidak memerlukan izin Aksesibilitas maupun izin Overlay.
   - **Opsi 2 — Aksesibilitas & Quick Settings Tile:** Ketuk **Aksesibilitas** → aktifkan **Bubble**. Di Android 11+, Bubble mengambil tangkapan layar senyap lewat Aksesibilitas.
   - *(Opsional)* Tambahkan ubin **Bubble Screen** melalui editor panel Quick Settings Android.
3. **Atur OCR & Terjemahan Offline:** Buka tab **Terjemahan**, pilih mesin **ML Kit** atau **Neural NMT (ONNX)**, lalu ketuk **Bahasa Offline & Model OCR** untuk mengunduh paket ML Kit, Tesseract `.traineddata`, PaddleOCR ONNX, atau paket neural Opus-MT sesuai kebutuhan.
4. **Atur Deteksi & Kustomisasi:** Buka tab **Deteksi** untuk mengatur QR, Tautan, Email, Telepon, Satuan, dan target Mata Uang; sesuaikan pula tab **Pencarian**, **Seleksi**, **Panel**, dan **Tampilan** (`EN / ID / AR`).
5. **Tinjau Safe Mode & Cadangan Lokal:** Di tab **Lainnya**, gunakan pemilih **Aplikasi Dikecualikan** untuk melindungi aplikasi sensitif, serta ekspor cadangan `.json` lokal kapan saja lewat **Cadangan Pengaturan Lokal**.

---

## Privasi & Keamanan

Penjelasan transparan mengenai izin dan penanganan data berdasarkan [`AndroidManifest.xml`](app/src/main/AndroidManifest.xml) serta source code aktual:

- **Izin & Alasan Penggunaannya:**
  - `INTERNET` & `ACCESS_NETWORK_STATE`: Mengunduh paket model ML Kit / Tesseract / PaddleOCR / Opus-MT sesuai permintaan, pembaruan kurs publik opsional (~3 KB) di halaman pengaturan, pengecekan rilis GitHub terbaru, serta pencarian visual web.
  - `SYSTEM_ALERT_WINDOW`: Izin overlay opsional bila digunakan di luar konteks `AccessibilityService` atau `BubbleAssistantActivity`.
  - `BIND_VOICE_INTERACTION` / `BIND_ACCESSIBILITY_SERVICE` / `BIND_QUICK_SETTINGS_TILE`: Binding layanan sistem Android yang hanya berjalan ketika diaktifkan secara eksplisit oleh pengguna.
  - `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `POST_NOTIFICATIONS`: Hanya dipakai untuk cadangan `MediaProjection` pada Android 7–10.
  - **Tanpa `QUERY_ALL_PACKAGES` & Tanpa `REQUEST_INSTALL_PACKAGES`:** Pemilih aplikasi Safe Mode hanya membaca aktivitas peluncur standar (`ACTION_MAIN` + `CATEGORY_LAUNCHER`); pembaruan aplikasi membuka halaman resmi GitHub Releases secara transparan di browser Anda.
- **Pemrosesan Overlay 100% Lokal:**
  - Bitmap tangkapan layar penuh hanya disimpan di RAM (`SessionSnapshotStore` / `BubbleOverlayController`) dan langsung dibersihkan (`recycle`) saat overlay ditutup.
  - OCR, deteksi bahasa, terjemahan offline ML Kit / Neural NMT, parsing QR, penyambungan URL, deteksi Email/Telepon/Satuan/Mata Uang (memakai cache kurs lokal—tanpa pernah memanggil jaringan saat overlay terbuka), backup pengaturan JSON (SAF), serta log diagnostik aman privasi (**yang hanya mencatat metrik teknis/error, tidak pernah mencatat teks layar maupun gambar**) semuanya berjalan lokal di perangkat Anda.
- **Kata Sandi, `FLAG_SECURE` & Kompatibilitas Aplikasi Perbankan:**
  - Melewati node `isPassword` serta kolom `InputType` sandi, menghormati proteksi `FLAG_SECURE` Android, dan otomatis berhenti pada aplikasi perbankan/autentikator yang dikecualikan. Untuk aplikasi perbankan ketat yang mendeteksi *setiap* `AccessibilityService` aktif, gunakan mode **Asisten Digital Default**.

---

## Stack Teknologi

| Lapisan | Teknologi / Library |
| --- | --- |
| **Bahasa Pemrograman** | Kotlin `2.0.21` (`jvmTarget = 17`) + Kotlin Coroutines `1.9.0` |
| **Android SDK & Build** | Android Gradle Plugin `8.7.2`, Gradle Wrapper `8.9`, `compileSdk 35`, `targetSdk 35`, `minSdk 24` |
| **UI & Lokalisasi** | Android Views, `androidx.appcompat:1.7.0`, `com.google.android.material:1.12.0` (`Theme.Material3.DayNight.NoActionBar`), `EN / ID / AR (RTL)` |
| **3 Mesin OCR Hibrida** | Unbundled `play-services-mlkit-text-recognition` (`19.0.1` Latin + `16.0.1` Jepang/Korea/Mandarin) + `onnxruntime-android:1.20.0` (PaddleOCR `PP-OCRv4`) + `tesseract4android:4.8.0` (Tesseract 5) |
| **Deteksi Bahasa & Terjemahan** | Unbundled `play-services-mlkit-language-id:17.0.0` + `ScriptLanguageResolver`, `com.google.mlkit:translate:17.0.3`, Kotlin murni `UnigramTokenizer` + Opus-MT INT8 ONNX (`NeuralNmtOnnxManager`), `LruCache` 256 entri |
| **Deteksi Pintar & Mata Uang** | `play-services-mlkit-barcode-scanning:18.3.1`, `QrCodeParser`, `ScreenLinkDetector` (penyambung multi-baris), `SmartContentDetector`, `CurrencyRateManager` (25 mata uang offline) |
| **Pencarian Visual & Browser** | `androidx.browser:browser:1.8.0` (Firefox/Brave Custom Tabs), `TemporaryImageProvider` (`FileProvider`, TTL 5 mnt), `VisualSearchWebActivity` + `WebViewAdBlocker` |
| **Cadangan, Log & Optimasi** | `SettingsBackupManager` (SAF JSON `schemaVersion = 1`), `BubbleLogger` asinkron (ring buffer 400 baris), R8 Full Mode + ABI splits (`arm64-v8a`, `armeabi-v7a`) |

---

## Persyaratan Sistem

| Persyaratan | Nilai Terverifikasi (`v1.2.1` · `versionCode = 19`) |
| --- | --- |
| **Versi Android Minimum** | Android 7.0 Nougat (API 24) |
| **Target / Compile SDK** | Android 15 (API 35) |
| **Ukuran APK Release Signed Terverifikasi** | `arm64-v8a`: **18,27 MiB** (`19.152.649 byte`) — **< 20 MB** lengkap dengan ONNX + Tesseract 5 di dalam APK<br>`armeabi-v7a`: **16,80 MiB** (`17.614.057 byte`) |
| **Google Play Services** | Digunakan untuk ML Kit OCR bawaan (Latin/CJK), Language-ID, dan pemindai QR Barcode. PaddleOCR ONNX, Tesseract 5, Opus-MT Neural NMT ONNX, `ScriptLanguageResolver`, serta Terjemahan Offline ML Kit berjalan 100% offline setelah paket model diunduh. |
| **Penyimpanan Model (Opsional On-Demand)** | ~30 MB per bahasa ML Kit (dengan konfirmasi sebelum unduh); ~12–18 MB per paket PaddleOCR ONNX; ~35–55 MB per paket Opus-MT INT8 NMT; ~4–15 MB per file `.traineddata` Tesseract. |

---

## Instalasi & Build dari Source Code

Terverifikasi dengan **OpenJDK 17/21**, **Android SDK Platform 35**, **Build-Tools 35.0.0**, dan **Gradle Wrapper 8.9** (`./gradlew`).

```bash
# 1. Clone repository
git clone https://github.com/AprionoN-Officials/Bubble-Android.git
cd Bubble-Android

# 2. Jalankan seluruh 90 unit test JVM (Debug & Release)
./gradlew testDebugUnitTest testReleaseUnitTest

# 3. Build APK Debug
./gradlew assembleDebug

# 4. Build APK Release ramping (arm64-v8a & armeabi-v7a)
./gradlew assembleRelease
```

> **Signing Release (Opsional):** Jika `keystore/bubble-release.jks` tersedia, Gradle menandatangani APK release menggunakan variabel lingkungan `BUBBLE_KEYSTORE_PASSWORD`, `BUBBLE_KEY_ALIAS`, dan `BUBBLE_KEY_PASSWORD`. Tanpa keystore, `assembleRelease` menghasilkan APK release unsigned dengan bersih.

---

## Panduan Kustomisasi & Fitur Lanjutan

- **Mesin Pencari Kustom:** Tambahkan mesin pencarian gambar atau teks pilihan Anda sendiri (template URL atau aplikasi Android kompatibel) — lihat **[Panduan Mesin Pencari Kustom](docs/Custom-Engine_ID.md)**.
- **Cadangan Pengaturan JSON Lokal:** Ekspor atau pulihkan seluruh preferensi (tema, mesin kustom, aplikasi dikecualikan, tata letak panel, pengaturan deteksi) lewat **Lainnya → Cadangan Pengaturan Lokal (`.json`)**.
- **Pembaruan Otomatis GitHub:** Atur di **Lainnya → Pembaruan Otomatis GitHub** (`6 jam / 12 jam / 24 jam / 7 hari`, Hanya Wi-Fi, opsional Prerelease).
- **Dukungan Sukarela (Tetap Gratis Selamanya):** Bubble **100% gratis** tanpa iklan, tanpa paywall, tanpa akun, dan tanpa fitur terkunci (`SHOW_ON_FIRST_USE = false`, pengingat ringan dengan *cooldown* 72 jam hanya pada tab kustomisasi—tidak pernah muncul saat memakai overlay, menerjemahkan, Safe Mode, maupun cek pembaruan).

---

## Keterbatasan yang Diketahui

- **Android `FLAG_SECURE`:** Layar terproteksi (PIN perbankan, video DRM, tab penyamaran) diblokir langsung oleh OS Android; Bubble menghormati pembatasan ini dan tidak pernah mencoba melakukan bypass.
- **Unduhan Awal Modul Aksara CJK Play Services:** Saat memakai ML Kit OCR bawaan untuk teks Jepang, Korea, atau Mandarin pertama kali, Google Play Services mengunduh modul tipis aksara satu kali; bila ingin OCR CJK offline murni tanpa Play Services, aktifkan **PaddleOCR (ONNX)** atau **Tesseract 5**.
- **Cakupan AdBlocker:** AdBlocker bawaan Bubble bekerja khusus di dalam WebView Pencarian Visual bawaan (`VisualSearchWebActivity`), bukan pemblokir iklan seluruh perangkat.
- **Deteksi Aksesibilitas oleh Aplikasi Perbankan:** Sebagian aplikasi keuangan memperingatkan pengguna bila ada `AccessibilityService` aktif; gunakan mode **Asisten Digital Default** agar tidak perlu mengaktifkan Aksesibilitas.

---

## 🌍 Bantu Menerjemahkan Bubble & Gabung Komunitas

### Bantu Saya Menerjemahkan Bubble (Tanpa Coding!)
Bubble v1.2.1 kini hadir bawaan dalam **Bahasa Inggris (`en`)**, **Bahasa Indonesia (`id`)**, dan **Bahasa Arab (`ar` · RTL penuh)**! Anda bisa ikut membantu menerjemahkan Bubble ke bahasa Jepang, Korea, Mandarin, Spanyol, Portugis, Prancis, Rusia, Vietnam, Thailand, dan lainnya — tanpa perlu Git, Android Studio, atau keahlian coding:

1. **🌐 Terjemahkan Langsung di Browser (Pratinjau 1:1 v1.2.1):** Buka **[Bubble Translation Studio (v1.2.1)](https://bubble.is-a.si/live.html)** untuk menerjemahkan sambil melihat simulasi aplikasi Bubble v1.2.1 (8 tab + dukungan `EN / ID / AR` RTL) secara 1:1 dan ekspor `strings.xml` dalam sekali klik.
2. **📊 Atau Terjemahkan Offline via Excel / Sheets:** Unduh **[Template Excel (`Bubble-v1.2.1-Translation-Template.xlsx`)](https://bubble.is-a.si/Bubble-v1.2.1-Translation-Template.xlsx)**.
3. **📤 Kirim Tanpa Pull Request:** Unggah hasil terjemahan Anda melalui **[🌍 Formulir Submit Translation](https://github.com/AprionoN-Officials/Bubble-Android/issues/new?template=03_translation_submission.yml)** — status seluruh bahasa dipantau di **[Master Tracker Lokalisasi #4](https://github.com/AprionoN-Officials/Bubble-Android/issues/4)**.

### 💬 Grup Telegram Resmi
Gabung ke grup Telegram resmi Bubble untuk diskusi, berbagi preset tema & mesin pencarian kustom, info pembaruan, serta tanya jawab komunitas:
- 👉 **[Gabung Grup Telegram Bubble Android (`t.me/BubbleAndroid`)](https://t.me/BubbleAndroid)**

---

## Kontributor, Kredit & Lisensi

- **Kontributor:**
  - **[Ardyan (@kouzen-neo)](https://github.com/kouzen-neo)** — Pemberi ide untuk pembaruan antarmuka Bubble ke **Material You Expressive**.
  - **[Ultrate (@Ultrate)](https://github.com/Ultrate)** — Kontributor terjemahan antarmuka **Bahasa Arab (`ar` · `العربية`)** ([`#8`](https://github.com/AprionoN-Officials/Bubble-Android/issues/8)).
- **Kontribusi:** Laporan bug, masukan kompatibilitas perangkat, terjemahan, dan *pull request* terarah sangat diterima — silakan baca [CONTRIBUTING.md](CONTRIBUTING.md) dan [SECURITY.md](SECURITY.md) terlebih dahulu.
- **Kredit:** Dikembangkan oleh **AprionoN-Officials**. Menggunakan [AndroidX & Material Components](https://developer.android.com/jetpack), [Google ML Kit](https://developers.google.com/ml-kit), [Microsoft ONNX Runtime](https://onnxruntime.ai/), model on-demand [PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR) & [Helsinki-NLP Opus-MT](https://github.com/Helsinki-NLP/Opus-MT), serta [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android).
- **Lisensi:** Dirilis di bawah lisensi **[GNU General Public License v3.0 (GPL-3.0)](LICENSE)**. Anda bebas menggunakan, mempelajari, dan melakukan *fork* untuk membuat versi Anda sendiri selama karya turunannya tetap bersifat open-source di bawah GPL-3.0.
