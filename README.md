<div align="center">

<img src="docs/assets/v1.2/bubble-1.2.3-hero-banner.jpg" alt="Bubble v1.2.2 + v1.2.3 — Material You 3 Expressive Banner" width="100%" />

# Bubble

**Translate, detect, and search anything directly on your screen.**

A lightweight, privacy-first Android screen assistant for seamless in-place adaptive translation, offline neural OCR & NMT, scoped text selection, strict inside-selection smart content & currency detection, and multi-engine visual search — without root.

**English** | [Bahasa Indonesia](README_ID.md)

[![Android](https://img.shields.io/badge/Android-7.0%2B%20(API%2024%E2%80%9335)-3DDC84?style=flat-square&logo=android&logoColor=white)](app/build.gradle.kts)
[![Version](https://img.shields.io/badge/Version-1.2.3-2196F3?style=flat-square)](app/build.gradle.kts)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](build.gradle.kts)
[![Gradle](https://img.shields.io/badge/Gradle-8.9-02303A?style=flat-square&logo=gradle&logoColor=white)](gradle/wrapper/gradle-wrapper.properties)
[![Releases](https://img.shields.io/badge/Download-GitHub%20Releases-181717?style=flat-square&logo=github)](https://github.com/AprionoN-Officials/Bubble-Android/releases)
[![Telegram](https://img.shields.io/badge/Telegram-Community%20Group-26A5E4?style=flat-square&logo=telegram&logoColor=white)](https://t.me/BubbleAndroid)
[![Translate](https://img.shields.io/badge/Translate-Studio%201%3A1%20(v1.2.2)-0EA5E9?style=flat-square&logo=googletranslate&logoColor=white)](https://bubble.is-a.si/live.html)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue?style=flat-square)](LICENSE)

</div>

---

## What's New in v1.2.3 — Critical AUTO Mode, Selection Scope, Adaptive Overlay & Changelog Hotfix

- **Zero AUTO Mode Language Hallucinations (`#28`):** Removed the `ocrLangHint == null` confidence bypass in `ScriptLanguageResolver` and added batch dominant-language smoothing so short Latin UI text no longer hallucinates random languages.
- **Strict Selection-Scoped Translation (`#28`):** Drawing, resizing, or moving a custom selection box always scopes translation strictly to your selected region.
- **Adaptive Background & Font Parity (`#28`):** Preserved in-memory snapshots across both Accessibility and MediaProjection capture paths, restored the `8.5dp` font floor from `v1.2.1`, and fixed Tap-to-Expand on translated blocks.
- **Dynamic What's New & Post-Update Popup (`#28`):** The "What's New" button now auto-tracks the installed app version and shows the post-update changelog dialog automatically on every release.

## What's New in v1.2.2 — Adaptive Overlay Expand, Offline-Ready Manager, BYOR AI & Material You 3 UX Polish

- **Readable Adaptive Overlay & Tap-to-Expand (`#20`, `#24`):** Enforces a `10.5dp` minimum readable font floor on tight UI buttons with clean clamping/truncation, plus 1-tap expandable full translation cards (`ExpandedTranslationCardHelper`) — inspired by feedback from `@littleglitchdev`.
- **Offline-Ready Status & Airplane Mode Self-Test (`#21`, `#24`):** Displays explicit per-language-pair **Offline-Ready** badges inside the Language Manager alongside a 1-tap **Test Offline Now (Airplane Mode Safe)** verification button — inspired by feedback from `@codeonroids`.
- **BYOR Online Translation (Gemini & ChatGPT) + Token Saver (`#22`, `#24`):** Opt-in Bring Your Own Request custom endpoint support with **Android Keystore (`AES/GCM`)** API key encryption, built-in Gemini & ChatGPT templates with automatic model discovery, Smart Batching, `429/503` retry, a shared 1,024-entry normalized RAM cache, and **Smart Network-Aware Routing** (Online when connected → seamless Offline fallback).
- **Material You 3 Expressive UX & Stability Improvements (`#24`):**
  - Simplified **Translation** tab (`Offline (Fast & Accurate)` vs `Online (BYOR)` with ML Kit default) while moving ONNX / PaddleOCR / Tesseract controls into a clean collapsible **Advanced Settings** drawer.
  - Compact collapsible **Manage Engines** dropdowns for Visual & Text Search engines.
  - **5-second Auto-Hide selection bar** with a live corner countdown indicator (`Menu · 5s`) while dragging/resizing selection boxes, strict selection-scoped OCR + `selectionGeneration` race guards, and anti-duplicate image upload protection in `VisualSearchWebActivity` while respecting user-chosen browsers (Firefox, Iceraven, etc.).

---

## Previous Highlights (v1.2.1 / v1.2.0)

- **Imported Model Manager `[NEW]` & Persistent PaddleOCR Import Dialog (`#18`):** Manage active & imported PaddleOCR ONNX Detection/Recognition models (switch, delete, download, and check for updates), bind paired `.onnx` + `.txt` recognition dictionaries together as 1 validated model with ONNX vocab verification, and choose Detection or Recognition inside a persistent import dialog before importing.
- **Smart Detection Controls, Standalone Mode & Deduplicated Popups (`#16`, `#19`):** Optional **Pause Auto-Translate when Smart Detection finds items** toggle, standalone **Smart Detection** button in the Action Panel, automatic Visual Search countdown cancellation on Smart Detection interaction, **max 1 popup per selection** with QR/URL/Email/Phone deduplication + `All (N) ▾` pill on the QR card, plus **Search Engine Delete** with a minimum-1-engine safeguard.
- **Seamless In-Place Adaptive Translation Overlay (`#7`):** Samples real median and vertical-gradient background pixels behind every detected text line, automatically selecting high-contrast text (`WCAG 4.5:1`) with `StaticLayout` auto-fitting so translated overlays blend naturally into manga, web articles, games, and dark/light apps.
- **3-Engine Hybrid OCR + Enhanced `AUTO` Multi-Script CJK (`#9`, `#17`):** Unbundled Google Play Services **ML Kit** runs parallel **Japanese (`日本語`), Korean (`한국어`), and Chinese (`中文`)** recognition in `AUTO` translate mode (with automatic CJK fallback even when a Latin PaddleOCR ONNX model is active), running alongside optional on-demand **PaddleOCR Mobile (`PP-OCRv4`/`PP-OCRv5` ONNX)** scene-text packs and permanent built-in **Tesseract 5** `.traineddata` support.
- **Offline Neural NMT (`Opus-MT INT8 ONNX`) & Smart Bridge (`#10`, `#13`):** Pure-Kotlin SentencePiece Unigram tokenizer + 8 downloadable quantized INT8 Opus-MT neural models supporting direct pairs and automatic offline **English Pivot** (e.g., `JA → EN → ID`), deterministic Unicode *Script-First* language detection, transparent ML Kit fallback (59 languages), and a **`~30 MB` Model Download Confirmation Guard**.
- **Dedicated `Detection` Tab (8-Tab Hub) & Strict Inside-Selection Scope (`#5`, `#15`):** Expanded Material 3 Expressive top navigation (**General**, **Translation**, **Search**, **Detection**, **Selection**, **Panel**, **Appearance**, **More**) with cumulative `NEW` feature pills. All detectors (**QR Code**, **Multi-Line Wrapped URL Stitcher**, **Email**, **Phone**, **Exact Offline Unit/Temperature Converter**, and **25-Currency Offline-First Converter**) strictly scan **only inside your active selection box** at high cropped resolution and surface inside a solid Material 3 Expressive **`All (N) ▾`** popup.
- **Full Arabic (`ar`) RTL Support & Localization Studio (`#4`, `#8`):** Complete Arabic interface localization (contributed by [@Ultrate](https://github.com/Ultrate)) with full RTL layout mirroring across app and overlay, localized Live Pipeline Preview (`EN / ID / AR`), and an upgraded 1:1 Web Translation Studio.
- **Local JSON Backup (SAF), Safe Mode App Picker & Privacy-Safe Diagnostics (`#6`, `#11`, `#12`, `#14`):** Versioned local `.json` settings backup/restore via Android SAF (zero cloud, zero storage permissions), searchable **Safe Mode Installed Apps Picker** (`ACTION_MAIN` `<queries>`, zero `QUERY_ALL_PACKAGES`), Firefox/Brave Custom Tabs support, 1× post-update *"What's New"* dialog, smart 3-day support reminder (`SHOW_ON_FIRST_USE = false`), async 400-line diagnostic logs (never logging screen text), and **< 20 MB** signed Release APKs (**`18.27 MB`** `arm64-v8a` / **`16.80 MB`** `armeabi-v7a`). See full [CHANGELOG.md](CHANGELOG.md).

---

## About Bubble

Reading foreign-language apps, manga, games, articles, prices, or QR codes on Android normally requires taking a screenshot, switching to separate translation, converter, or search apps, importing the image, and switching back.

**Bubble** (`com.bubble.screentools`) unifies those workflows into a single lightweight on-screen overlay you can summon over any app:

- **Translate text seamlessly in place** with adaptive background matching and 100% offline neural models.
- **Select and copy text strictly inside your selection**—including images, non-selectable views, and wrapped URLs.
- **Detect QR codes, links, emails, phone numbers, units, and 25 currencies automatically** strictly within your selection box without leaving your app.
- **Search images visually** across 7 built-in engines + custom engines with configurable delay, Firefox/Brave Custom Tabs, or Bubble's built-in ad-blocking WebView.

---

## Why Bubble?

| Capability | How Bubble Delivers It (Verified in Source) |
| --- | --- |
| **Seamless Adaptive In-Place Translation** | Samples median & vertical-gradient background colors behind each text block (`WCAG 4.5:1` contrast) with instant **Original ↔ Translated** toggle and one-tap **Copy**. |
| **Minimal App Switching** | Summon via **Default Digital Assistant** (hold Home / corner swipe), **Accessibility Shortcut**, or **Quick Settings Tile** without leaving the foreground app. |
| **No "Start Recording" Popup** | Uses Android's **Digital Assistant (`VoiceInteractionService`)** on Android 7–15 or silent **`AccessibilityService.takeScreenshot()`** on Android 11+, avoiding `MediaProjection` prompts on supported modes. |
| **3-Engine Hybrid OCR + CJK** | Combines unbundled **ML Kit Multi-Script** (Latin + Japanese + Korean + Chinese), optional **PaddleOCR v4 (ONNX Runtime)**, and permanent **Tesseract 5** `.traineddata` with strict region-scoped fallback. |
| **Dual Offline Translation Engines** | Choose fast **ML Kit On-Device Translation** (59 languages, with `~30 MB` download confirmation guard) or optional quantized **Opus-MT INT8 ONNX Neural NMT** (with automatic English pivot) + 256-entry RAM `LruCache`. |
| **Strict Inside-Selection Smart Detection** | Scans **only inside the active selection box** for QR/QRIS, multi-line wrapped URLs, Emails, Phones, offline Units/Temperatures (`°C/°F/K`, `km/mi`, `kg/lb`), and **25 Offline Currencies** via a unified **`All (N) ▾`** popup. |
| **Multi-Engine Visual Search + AdBlocker** | Supports **Google Lens**, **Yandex Images**, **TinEye**, **Bing Visual**, **SauceNAO**, **trace.moe**, **Open With**, custom engines, configurable delay, Firefox/Brave Custom Tabs, and built-in WebView AdBlocker. |
| **Privacy-First & Under 20 MB** | RAM-only full-screen snapshots, password-field skip, `FLAG_SECURE` respect, zero `QUERY_ALL_PACKAGES`, searchable Safe Mode app exclusions, local SAF `.json` backup, zero-screen-text diagnostics, and **`18.27 MB`** signed Release APK. |

---

## Featured Capabilities & Visual Previews

> Visual previews below showcase authentic **Bubble v1.2.0** captures recorded directly on **Infinix Hot 40 Pro (Android 13, API 33)** alongside Android 14 visual search/panel workflows. Browse the full visual guide in **[docs/v1.2-Feature-Documentation.md](docs/v1.2-Feature-Documentation.md)** and high-clarity MP4 recordings in [`docs/assets/v1.2/videos/`](docs/assets/v1.2/videos/).

### 1. Material 3 Expressive 8-Tab Interface & `Detection` Hub

Clean top scrollable segments (**General**, **Translation**, **Search**, **Detection**, **Selection**, **Panel**, **Appearance**, **More**) with cumulative `NEW` pills, preserved scroll state, and live interactive previews.

<table>
  <tr>
    <td width="40%" align="center">
      <img src="docs/assets/v1.2/previews/01-v12-8tabs-and-detection.gif" alt="Material 3 Expressive 8-Tab Navigation and Detection Tab" width="250" /><br />
      <sub>Live Bubble v1.2.0 capture · <a href="docs/assets/v1.2/videos/01-v12-8tabs-and-detection.mp4">Watch 30 FPS MP4</a></sub>
    </td>
    <td width="60%" valign="top">
      <ul>
        <li><b>Real-time status dashboard:</b> Monitor Default Assistant, Accessibility, Capture Mode, Visual Search readiness, Offline Language count, and Overlay status at a glance in <b>General</b>.</li>
        <li><b>Dedicated <code>Detection</code> tab (v1.2.0):</b> Manage Auto-Scan QR, Smart Links, Email &amp; Phone detection, offline Unit/Temperature conversion, and offline currency conversion in one place (<a href="docs/assets/v1.2/screenshots/04-tab-detection-full.png">full capture</a>).</li>
        <li><b>Live previews everywhere:</b> Test selection shapes, panel layout, translation pipeline, and color themes directly inside settings before launching the overlay.</li>
      </ul>
    </td>
  </tr>
</table>

### 2. Adaptive In-Place Screen Translation, 3-Engine OCR & Neural NMT

Translate selected regions offline with background-matched adaptive overlays, multi-script OCR, and optional quantized ONNX neural translation.

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/v1.2/previews/05-v12-live-overlay-adaptive-translation.gif" alt="Live Adaptive In-Place Translation Overlay" width="235" /><br />
      <sub>Adaptive In-Place Overlay &amp; Original toggle · <a href="docs/assets/v1.2/videos/05-v12-live-overlay-adaptive-translation.mp4">MP4</a></sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/v1.2/previews/02-v12-offline-ocr-neural-nmt.gif" alt="Offline ML Kit, Tesseract 5, PaddleOCR ONNX and Neural NMT Manager" width="235" /><br />
      <sub>ML Kit, Tesseract 5, PaddleOCR &amp; Neural NMT · <a href="docs/assets/v1.2/videos/02-v12-offline-ocr-neural-nmt.mp4">MP4</a></sub>
    </td>
  </tr>
</table>

- **Seamless Adaptive Overlay (v1.2.0):** Samples real background colors & gradients with automatic `WCAG 4.5:1` contrast and `StaticLayout` text fitting so translations blend naturally into light and dark cards.
- **ML Kit (59 languages) + Neural NMT (ONNX):** Confirmation guard before downloading missing ~30 MB models, plus 8 optional INT8 Opus-MT neural packs with automatic English pivot (e.g., `JA → EN → ID` offline).
- **3-Engine Hybrid OCR:** Unbundled ML Kit (Latin + Japanese + Korean + Chinese), optional **PaddleOCR v4 (ONNX)** packs, and permanent **Tesseract 5** `.traineddata` models.

### 3. Multi-Engine Visual Search, Custom Delay, Custom Tabs & AdBlocker

Crop any object, product, or artwork on screen and run reverse image search across your preferred engines—with configurable countdown delay, Firefox/Brave Custom Tabs, or local ad blocking inside Bubble's built-in search browser.

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/v1.1/previews/05-search-delay-adblock.gif" alt="Visual Search Delay and AdBlocker Settings" width="235" /><br />
      <sub>Custom delay (1s–10s / Custom) &amp; AdBlocker · <a href="docs/assets/v1.1/videos/05-search-delay-adblock.mp4">MP4</a></sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/v1.1/previews/09-overlay-visual-search-adblock.gif" alt="Visual Search Built-In Browser Returning to Previous App" width="235" /><br />
      <sub>In-app visual search browser → returns to active app · <a href="docs/assets/v1.1/videos/09-overlay-visual-search-adblock.mp4">MP4</a></sub>
    </td>
  </tr>
</table>

- **7 Built-in Engines + Custom Engines:** Google Lens, Yandex Images, TinEye, Bing Visual Search, SauceNAO, trace.moe, and Android *Open With*—plus user-defined visual & text search engines ([Custom Engine Guide](docs/Custom-Engine.md)).
- **Configurable Search Delay & Browser Choice:** Pick `1s`, `2s`, `5s`, `7s`, `10s`, or custom seconds (always respected even when switching from Translate to Search), and open results in **Firefox / Brave Custom Tabs**, System Default browser, or Bubble's ad-blocking WebView.

### 4. Selection Customization (5 Shapes, 4 Strokes) & Full-Screen Selection

Customize how Bubble frames your screen, or tap **Full Screen** when you intentionally want to expand selection across the entire display.

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/v1.1/previews/03-selection-shapes-preview.gif" alt="Selection Shapes and Border Styles Live Preview" width="235" /><br />
      <sub>5 shapes &amp; 4 border styles live preview · <a href="docs/assets/v1.1/videos/03-selection-shapes-preview.mp4">MP4</a></sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/v1.1/previews/06-overlay-fullscreen-selection.gif" alt="Full Screen Selection Still Adjustable" width="235" /><br />
      <sub>Full-screen selection (still adjustable) · <a href="docs/assets/v1.1/videos/06-overlay-fullscreen-selection.mp4">MP4</a></sub>
    </td>
  </tr>
</table>

- **5 Shapes & 4 Border Styles:** Rectangle, Rounded, Ellipse, Freeform lasso, and Custom Curved with Solid, Dashed, Dotted, or Dash-Dot strokes and unified non-rectangular masking across OCR & Visual Search.
- **Strict Inside-Selection Guarantee (v1.2.0):** By default, all OCR, QR, Link, Email, Phone, Unit, and Currency detectors read **exclusively inside your active selection frame**—never leaking content from outside the box unless you explicitly tap **Full Screen**.

### 5. Smart Content Detection, Wrapped URL Stitcher, Offline Currency & Unified `All (N) ▾` Popup

Bubble automatically recognizes actionable items strictly inside your selection and groups multiple hits into a solid **`All (N) ▾`** popup with category filter chips, per-row **Copy**, and **Copy All**.

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/v1.2/previews/06-v12-live-overlay-smart-detection-popup.gif" alt="QR Auto-Scan, Smart Detection All (7) Popup and Scoped Select Text" width="235" /><br />
      <sub>QR → Unified <code>All (7) ▾</code> popup &amp; Select Text · <a href="docs/assets/v1.2/videos/06-v12-live-overlay-smart-detection-popup.mp4">MP4</a></sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/v1.2/screenshots/17c-overlay-smart-detection-all-popup.png" alt="Unified Material 3 Expressive All Detected Items Popup" width="235" /><br />
      <sub>All Detected (7): Stitched URL, Email, Phone, 72°F → 22.2°C, Currency</sub>
    </td>
  </tr>
</table>

- **Wrapped URL Stitching & OCR Repair:** Reassembles long URLs split across multiple lines and repairs common OCR spacing glitches around schemes, dots, slashes, and `@` in emails.
- **Offline Email, Phone, Units & 25+ Currencies:** Compose/copy emails, dial/copy phone numbers, convert `°C/°F/K`, `km/mi`, `cm/in`, `kg/lb`, `mph/km/h`, `L/gal` with exact offline math, and convert currencies 100% offline in the overlay using built-in + cached local rates.
- **Scoped Automatic QR Scanner:** Parses Indonesian **QRIS (EMVCo TLV)**, PayNow, DuitNow, PromptPay, UPI, **Wi-Fi QR** (1-tap Android 11+ connect), URLs, and vCards inside the selection.

### 6. Safe Mode Installed Apps Picker & Privacy-Safe Diagnostics

Search installed banking and sensitive apps with real app icons (zero `QUERY_ALL_PACKAGES`), back up all settings locally to `.json` (SAF), and inspect local technical diagnostic logs that never record screen text or images.

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/v1.2/previews/03-v12-safemode-picker-diagnostics.gif" alt="Safe Mode Installed Apps Picker and Privacy-Safe Diagnostic Logs" width="235" /><br />
      <sub>Real-time Safe Mode app filter &amp; Diagnostic Logs · <a href="docs/assets/v1.2/videos/03-v12-safemode-picker-diagnostics.mp4">MP4</a></sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/v1.2/screenshots/18-overlay-scoped-select-text.png" alt="Scoped Select Text Highlighting URLs and Content" width="235" /><br />
      <sub>Scoped Select Text with cyan-highlighted clickable URLs</sub>
    </td>
  </tr>
</table>

- **Safe Mode Installed Apps Picker:** Instant real-time search over launcher apps (`ACTION_MAIN` + `CATEGORY_LAUNCHER` `<queries>`) with automatic protection for financial/authenticator apps.
- **Scoped Select Text & Smart URL Actions:** High-res cropped OCR + strict selection-scoped fallback skips password fields and highlights URLs in cyan for 1-tap **Copy Link** or **Open Link**.

### 7. Custom Action Panel, Theme Personalization & Full Arabic RTL

Make Bubble feel native to your workflow, display, and language direction.

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/v1.2/previews/04-v12-theme-amoled-arabic-rtl.gif" alt="Light Dark True AMOLED Theme Switch and Full Arabic RTL" width="235" /><br />
      <sub>Light, Dark, True AMOLED &amp; Arabic RTL switch · <a href="docs/assets/v1.2/videos/04-v12-theme-amoled-arabic-rtl.mp4">MP4</a></sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/v1.1/previews/04-panel-customize.gif" alt="Custom Action Panel Configuration" width="235" /><br />
      <sub>Action Panel customization &amp; drag-to-reorder · <a href="docs/assets/v1.1/videos/04-panel-customize.mp4">MP4</a></sub>
    </td>
  </tr>
</table>

- **Custom Action Panel:** Minimalist **2-button default** (`Translate` & `Search Image`) expandable up to **7 tools** (`+ Select Text, Full Screen, Copy Image, Save Image, Share Image`) with conflict-free drag-to-reorder **`=`** handles and Top / Bottom / Left / Right / Custom docking.
- **Themes & Full Arabic (`ar`) RTL:** Follow System, Light, Dark, or **True AMOLED Black (`#000000`)**, Android 12+ **Material You Dynamic Color**, 7 curated palettes + custom HEX/RGB picker, solid high-contrast overlay cards, and complete **English, Indonesian, and Arabic (`العربية` RTL)** UI support.

---

## Application Preview Gallery (`v1.2.1`)

<table>
  <tr>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/01-tab-general.png" alt="General Tab v1.2" width="180" /><br />
      <sub><b>General</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/04a-tab-detection-qr-email.png" alt="Detection Tab v1.2.1" width="180" /><br />
      <sub><b>Detection Tab (v1.2.1)</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/10b-language-manager-paddleocr.png" alt="Imported Model Manager PaddleOCR ONNX" width="180" /><br />
      <sub><b>Imported Model Manager</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/11-language-manager-neural-nmt.png" alt="Opus-MT INT8 ONNX Neural NMT" width="180" /><br />
      <sub><b>Neural NMT (ONNX)</b></sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/16-overlay-adaptive-translation.png" alt="Seamless Adaptive In-Place Translation" width="180" /><br />
      <sub><b>Adaptive Translation</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/17c-overlay-smart-detection-all-popup.png" alt="Unified All Detected Popup" width="180" /><br />
      <sub><b>Unified All (N) Popup</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/12-safemode-app-picker.png" alt="Safe Mode Installed Apps Picker" width="180" /><br />
      <sub><b>Safe Mode App Picker</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/14-arabic-rtl-general.png" alt="Full Arabic RTL Support" width="180" /><br />
      <sub><b>Arabic (AR · RTL)</b></sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/10d-dialog-paddle-import-rec.png" alt="Persistent PaddleOCR Import Dialog" width="180" /><br />
      <sub><b>PaddleOCR Import Dialog</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/03c-dialog-delete-engine.png" alt="Search Engine Delete Confirmation" width="180" /><br />
      <sub><b>Search Engine Delete</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/08b-dialog-whats-new.png" alt="What's New in Bubble v1.2.1" width="180" /><br />
      <sub><b>What's New (v1.2.1)</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/v1.2/screenshots/16e-overlay-lang-picker.png" alt="Live Overlay Language Picker" width="180" /><br />
      <sub><b>Overlay Language Picker</b></sub>
    </td>
  </tr>
</table>

> Browse all **47 screenshots** (every tab, popup, picker, color dialog, Light/AMOLED theme, and live overlay) in [`docs/v1.2-Feature-Documentation.md`](docs/v1.2-Feature-Documentation.md).

---

## How It Works

```mermaid
flowchart LR
    A["1. Trigger Bubble\n(Digital Assistant / A11y / QS Tile)"] --> B{"2. Safe Mode Gate\nExcluded App or FLAG_SECURE?"}
    B -->|Blocked| C["Halt, Recycle RAM\n& Dismiss Overlay"]
    B -->|Allowed| D["3. Snapshot in RAM\n(Assistant / A11y / Legacy MediaProjection)"]
    D --> E["4. Strict Inside-Selection Region\n(or Explicit Full Screen)"]
    E -->|Translate| F["3-Engine OCR (ML Kit CJK / Paddle ONNX / Tesseract 5)\n-> Script-First Context Bridge\n-> ML Kit or Opus-MT Neural ONNX"]
    E -->|Visual Search| G["Custom Delay Countdown\n-> Temp Crop (5m TTL)\n-> Lens / Custom Tabs / AdBlock WebView"]
    E -->|Smart Detection| H["High-Res Region Scan\n-> QR / Stitched URL / Email / Phone / Unit / 25 FX\n-> Solid All (N) Popup"]
    F --> I["5. Render Adaptive WCAG 4.5:1 Overlay\n& Auto-Collapse Controls"]
```

For component-level details, see [docs/architecture.md](docs/architecture.md).

---

## Getting Started

1. **Install the APK:** Download the signed release APK matching your CPU architecture from [GitHub Releases](https://github.com/AprionoN-Officials/Bubble-Android/releases) (`arm64-v8a` **18.27 MB** for modern 64-bit phones, or `armeabi-v7a` **16.80 MB** for 32-bit devices).
2. **Choose Your Trigger Mode (Only Grant What You Need):**
   - **Option 1 — Default Digital Assistant (Recommended, Android 7–15):** Open Bubble → tap **Default Assistant** → select **Bubble**. Zero Accessibility or Overlay permission required.
   - **Option 2 — Accessibility & Quick Settings Tile:** Tap **Accessibility** → enable **Bubble**. On Android 11+, Bubble uses silent Accessibility screenshots.
   - *(Optional)* Add the **Bubble Screen** tile in Android's Quick Settings editor.
3. **Configure OCR & Offline Translation:** Open the **Translation** tab, pick **ML Kit** or **Neural NMT (ONNX)**, and tap **Offline Languages & OCR Models** to download ML Kit packs, Tesseract `.traineddata`, PaddleOCR ONNX packs, or Opus-MT neural packs.
4. **Tune Detection & Customization:** Open **Detection** to toggle QR, Links, Email, Phone, Units, and target Currency; customize **Search**, **Selection**, **Panel**, and **Appearance** (`EN / ID / AR`).
5. **Review Safe Mode & Backup:** Under **More**, use the searchable **Excluded Apps** picker to protect sensitive apps, and export a local `.json` backup anytime via **Local Settings Backup**.

---

## Privacy & Security

Transparency about permissions and data handling based strictly on [`AndroidManifest.xml`](app/src/main/AndroidManifest.xml) and source code:

- **Permissions & Why They Are Declared:**
  - `INTERNET` & `ACCESS_NETWORK_STATE`: Download on-demand ML Kit / Tesseract / PaddleOCR / Opus-MT language packs, optional ~3 KB public currency rate refresh in settings, GitHub Releases update checks, and Visual Search pages.
  - `SYSTEM_ALERT_WINDOW`: Optional overlay permission when used outside `AccessibilityService` or `BubbleAssistantActivity`.
  - `BIND_VOICE_INTERACTION` / `BIND_ACCESSIBILITY_SERVICE` / `BIND_QUICK_SETTINGS_TILE`: System bindings active only when explicitly enabled by the user.
  - `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `POST_NOTIFICATIONS`: Used solely for the legacy Android 7–10 `MediaProjection` fallback.
  - **Zero `QUERY_ALL_PACKAGES` & Zero `REQUEST_INSTALL_PACKAGES`:** Safe Mode's app picker queries standard `ACTION_MAIN` + `CATEGORY_LAUNCHER` activities; updates open official GitHub Releases transparently in your browser.
- **100% Local Overlay Processing:**
  - Screen snapshots stay strictly in RAM (`SessionSnapshotStore` / `BubbleOverlayController`) and are recycled immediately when the overlay closes.
  - OCR, language detection, offline ML Kit / Neural NMT translation, QR parsing, URL stitching, Email/Phone/Unit/Currency detection (using cached local rates—never making network calls in the overlay), JSON settings backup (SAF), and privacy-safe diagnostic logs (**which record only technical metrics/errors, never screen text or images**) all execute locally on your device.
- **Passwords, `FLAG_SECURE` & Banking App Compatibility:**
  - Skips `isPassword` nodes and password `InputType` fields, respects Android's `FLAG_SECURE` window flag, and halts automatically on excluded banking/authenticator apps. For strict banking apps that warn about *any* enabled `AccessibilityService`, use **Default Digital Assistant** mode.

---

## Technology Stack

| Layer | Technology / Library |
| --- | --- |
| **Language** | Kotlin `2.0.21` (`jvmTarget = 17`) + Kotlin Coroutines `1.9.0` |
| **Android SDK & Build** | Android Gradle Plugin `8.7.2`, Gradle Wrapper `8.9`, `compileSdk 35`, `targetSdk 35`, `minSdk 24` |
| **UI & Localization** | Android Views, `androidx.appcompat:1.7.0`, `com.google.android.material:1.12.0` (`Theme.Material3.DayNight.NoActionBar`), `EN / ID / AR (RTL)` |
| **3-Engine Hybrid OCR** | Unbundled `play-services-mlkit-text-recognition` (`19.0.1` Latin + `16.0.1` Japanese/Korean/Chinese) + `onnxruntime-android:1.20.0` (PaddleOCR `PP-OCRv4`) + `tesseract4android:4.8.0` (Tesseract 5) |
| **Language ID & Translation** | Unbundled `play-services-mlkit-language-id:17.0.0` + `ScriptLanguageResolver`, `com.google.mlkit:translate:17.0.3`, pure-Kotlin `UnigramTokenizer` + Opus-MT INT8 ONNX (`NeuralNmtOnnxManager`), 256-entry `LruCache` |
| **Smart Detection & Currency** | `play-services-mlkit-barcode-scanning:18.3.1`, `QrCodeParser`, `ScreenLinkDetector` (multi-line stitcher), `SmartContentDetector`, `CurrencyRateManager` (25 offline currencies) |
| **Visual Search & Browsers** | `androidx.browser:browser:1.8.0` (Firefox/Brave Custom Tabs), `TemporaryImageProvider` (`FileProvider`, 5m TTL), `VisualSearchWebActivity` + `WebViewAdBlocker` |
| **Backup, Logs & Optimization** | `SettingsBackupManager` (SAF JSON `schemaVersion = 1`), async `BubbleLogger` (400-line ring buffer), R8 Full Mode + ABI splits (`arm64-v8a`, `armeabi-v7a`) |

---

## System Requirements

| Requirement | Verified Value (`v1.2.1` · `versionCode = 19`) |
| --- | --- |
| **Minimum Android Version** | Android 7.0 Nougat (API 24) |
| **Target / Compile SDK** | Android 15 (API 35) |
| **Verified Signed Release APK Size** | `arm64-v8a`: **18.27 MiB** (`19,152,649 bytes`) — **< 20 MB** with ONNX + Tesseract 5 built-in<br>`armeabi-v7a`: **16.80 MiB** (`17,614,057 bytes`) |
| **Google Play Services** | Used for default unbundled ML Kit OCR (Latin/CJK), Language-ID, and Barcode/QR scanning. Offline PaddleOCR ONNX, Tesseract 5, Opus-MT Neural NMT ONNX, `ScriptLanguageResolver`, and ML Kit Translation work 100% offline once packs are downloaded. |
| **Model Storage (Optional On-Demand)** | ~30 MB per ML Kit language (with download confirmation guard); ~12–18 MB per PaddleOCR ONNX pack; ~35–55 MB per Opus-MT INT8 NMT pack; ~4–15 MB per Tesseract `.traineddata`. |

---

## Installation & Build from Source

Verified with **OpenJDK 17/21**, **Android SDK Platform 35**, **Build-Tools 35.0.0**, and **Gradle Wrapper 8.9** (`./gradlew`).

```bash
# 1. Clone the repository
git clone https://github.com/AprionoN-Officials/Bubble-Android.git
cd Bubble-Android

# 2. Run all 90 JVM unit tests (Debug & Release)
./gradlew testDebugUnitTest testReleaseUnitTest

# 3. Build Debug APKs
./gradlew assembleDebug

# 4. Build minified Release APKs (arm64-v8a & armeabi-v7a)
./gradlew assembleRelease
```

> **Release Signing (Optional):** If `keystore/bubble-release.jks` is present, Gradle signs release APKs using `BUBBLE_KEYSTORE_PASSWORD`, `BUBBLE_KEY_ALIAS`, and `BUBBLE_KEY_PASSWORD` environment variables. Without a keystore file, `assembleRelease` produces unsigned release APKs cleanly.

---

## Customization & Power-User Guide

- **Custom Search Engines:** Add your own visual or text search engine (custom URL template or compatible Android app) — see the **[Custom Search Engine Guide](docs/Custom-Engine.md)**.
- **Local JSON Settings Backup:** Export or restore all preferences (themes, custom engines, excluded apps, panel layout, detection settings) via **More → Local Settings Backup (`.json`)**.
- **GitHub Automatic Update Checker:** Configure under **More → GitHub Automatic Updates** (`6h / 12h / 24h / 7d`, Wi-Fi Only, optional Prereleases).
- **Voluntary Support (Free Forever):** Bubble is **100% free** with zero ads, zero paywalls, zero accounts, and zero locked features (`SHOW_ON_FIRST_USE = false`, unobtrusive 72-hour cooldown only on customization tabs—never during overlay usage, translation, Safe Mode, or update checks).

---

## Known Limitations

- **Android `FLAG_SECURE`:** Protected screens (banking PINs, DRM video, incognito tabs) block screenshots at the OS level; Bubble respects this restriction and never attempts to bypass it.
- **First-Time Play Services CJK Module Fetch:** When using default ML Kit OCR on Japanese, Korean, or Chinese for the very first time, Google Play Services downloads a small script module once; for 100% Play-Services-free offline CJK OCR, enable **PaddleOCR (ONNX)** or **Tesseract 5**.
- **AdBlocker Scope:** Bubble's built-in AdBlocker operates strictly inside Bubble's in-app Visual Search WebView (`VisualSearchWebActivity`), not device-wide across other apps.
- **Banking App Accessibility Checks:** Some financial apps warn about *any* enabled `AccessibilityService`; use **Default Digital Assistant** mode to avoid enabling Accessibility.

---

## 🌍 Help Translate Bubble & Join the Community

### Help Translate Bubble (No Coding Required!)
Bubble v1.2.1 ships built-in with **English (`en`)**, **Indonesian (`id`)**, and **Arabic (`ar` · full RTL)**! Help bring Bubble to Japanese, Korean, Chinese, Spanish, Portuguese, French, Russian, Vietnamese, Thai, and more—no Git, Android Studio, or coding needed:

1. **🌐 Translate Online (Live 1:1 v1.2.1 Android Preview):** Open **[Bubble Translation Studio (v1.2.1)](https://bubble.is-a.si/live.html)** to translate directly in your browser on a 1:1 8-tab Bubble v1.2.1 phone mockup (with live `EN / ID / AR` & RTL preview) and export `strings.xml` in one click.
2. **📊 Or Translate Offline in Excel / Sheets:** Download the **[Excel Translation Template (`Bubble-v1.2.1-Translation-Template.xlsx`)](https://bubble.is-a.si/Bubble-v1.2.1-Translation-Template.xlsx)**.
3. **📤 Submit Without a Pull Request:** Attach your file via the **[🌍 Submit Translation Form](https://github.com/AprionoN-Officials/Bubble-Android/issues/new?template=03_translation_submission.yml)** — progress for every language is tracked in **[Localization Master Tracker #4](https://github.com/AprionoN-Officials/Bubble-Android/issues/4)**.

### 💬 Official Telegram Community
Join our official Telegram group for discussions, sharing custom themes/search engines, update news, and quick community support:
- 👉 **[Join Bubble Android on Telegram (`t.me/BubbleAndroid`)](https://t.me/BubbleAndroid)**

---

## Contributors, Credits & License

- **Contributors:**
  - **[Ardyan (@kouzen-neo)](https://github.com/kouzen-neo)** — Contributed the idea for updating Bubble's UI to **Material You Expressive**.
  - **[Ultrate (@Ultrate)](https://github.com/Ultrate)** — Contributed the **Arabic (`ar` · `العربية`)** interface translation ([`#8`](https://github.com/AprionoN-Officials/Bubble-Android/issues/8)).
- **Contributing:** Bug reports, device compatibility feedback, translations, and scoped pull requests are welcome — please see [CONTRIBUTING.md](CONTRIBUTING.md) and [SECURITY.md](SECURITY.md) first.
- **Credits:** Built by **AprionoN-Officials**. Powered by [AndroidX & Material Components](https://developer.android.com/jetpack), [Google ML Kit](https://developers.google.com/ml-kit), [Microsoft ONNX Runtime](https://onnxruntime.ai/), [PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR) & [Helsinki-NLP Opus-MT](https://github.com/Helsinki-NLP/Opus-MT) (on-demand models), and [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android).
- **License:** Licensed under the **[GNU General Public License v3.0 (GPL-3.0)](LICENSE)**. You are free to use, study, and fork Bubble to build your own version, provided derivative works remain open-source under GPL-3.0.
