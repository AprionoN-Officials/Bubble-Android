# Changelog

All notable changes to **Bubble Android** (`com.bubble.screentools`) are documented in this file.

## [1.2.3] — Critical AUTO Mode, Selection Scope, Adaptive Overlay & Changelog Hotfix (`versionCode = 21`, Released 2026-12-17)

### Fixed
- **AUTO Mode Language Detection Hallucination (`#28`)**:
  - Removed the `hint == null` confidence bypass in `ScriptLanguageResolver` (which had let ML Kit Language-ID hallucinate bogus languages like `eo`/`ro`/`sw` on short Latin UI words when ML Kit OCR is active).
  - Enforced strict confidence + word-count guards for unexpected Latin languages (`>= 0.85` & `>= 3` words, or `>= 0.94` & `>= 12` chars) and non-Latin script hallucinations, plus batch dominant-language smoothing in `TranslationManager`.
- **Strict Selection Scope vs. Full-Screen Translation (`#28`)**:
  - Drawing, resizing, or moving a custom selection box now strictly translates ONLY the selected area (`TextBlockRegionFilter.shouldTranslateEntireScreen`) even if "Translate entire screen" was previously toggled in settings.
  - When "Translate entire screen" is enabled at session start, the initial selection frame visually expands to match full-screen scope until the user draws a custom box.
- **Adaptive Background & Font Styling Parity with v1.2.1 (`#28`)**:
  - Preserved `fullSnapshot` on the `MediaProjection` capture path (`ScreenCaptureManager.captureCroppedRegion`), extended initial Accessibility screenshot timeout (`700ms -> 1400ms`), and added a 1× rate-limit retry in `BubbleOverlayController.obtainCroppedBitmap` so `AdaptiveOverlayColorSampler` never falls back to classic dark grey boxes due to a `null` snapshot.
  - Restored the `8.5dp` readable font floor (`minReadableSizePx`) and `0.92×` max-fit ratio in `TranslationOverlayRenderer` to match `v1.2.1` font scaling while keeping Tap-to-Expand intact.
  - Fixed `SelectionOverlayView` so clean taps inside a translated block no longer clear `renderedHits` on `ACTION_DOWN` before `ACTION_UP` triggers Tap-to-Expand.
- **Dynamic "What's New" Version & Post-Update Popup (`#28`)**:
  - `btn_whats_new` now binds dynamically to `BuildConfig.VERSION_NAME` (`%1$s`) across EN, ID, and AR locales so future updates stay automatically synced.
  - Updated `ChangelogBadgeManager` with `v1.2.2` / `v1.2.3` version thresholds and ensured every version upgrade (`currentVersionCode > lastSeen`) displays the 1× post-update What's New dialog without spamming `NEW` tab pills on hotfixes.

## [1.2.2] — Adaptive Overlay Expand, Offline-Ready Manager, BYOR AI & Material You 3 UX Polish (`versionCode = 20`, Released 2026-12-17)

### Added
- **Readable Adaptive Overlay & Tap-to-Expand (`#20`, `#24`)**:
  - Enforces a `10.5dp` minimum readable font floor on tight UI elements with clean truncation and 1-tap expandable full translation cards (`ExpandedTranslationCardHelper`), crediting `@littleglitchdev`.
- **Offline-Ready Status & Airplane Mode Self-Test (`#21`, `#24`)**:
  - Added `OfflineReadinessChecker` with clear per-language-pair **Offline-Ready** status badges and a strict offline self-test (`Test Offline Now`) inside `LanguageManagerActivity`, crediting `@codeonroids`.
- **BYOR Online Translation (`#22`, `#24`)**:
  - Added opt-in Bring Your Own Request client (`ByorTranslationClient`) with **Android Keystore (`AES/GCM/NoPadding`)** secret storage (`ByorSecretStore`), Gemini & ChatGPT templates with automatic model discovery, Smart Batching, `429/503` retry, local LAN HTTP opt-in via `network_security_config.xml`, and simplified profile editor UI (`ByorProfileDialogHelper`).
- **Token Saver, Smart Network Routing & Selection Auto-Hide (`#24`)**:
  - Added shared 1,024-entry normalized RAM `LruCache` with deduplication (`TranslationManager`), `NetworkStatusHelper` (Online BYOR when Wi-Fi/Data active → seamless Offline fallback), invalid text filter (`TranslationTextValidator`), and 5-second Auto-Hide bottom action bar during selection with live corner countdown (`Menu · 5s`).

### Improved & Fixed
- **Material You 3 Expressive QoL Redesign**:
  - Simplified `TranslationTabBuilder` main card to `Offline (Fast & Accurate)` vs `Online (BYOR)` (defaulting to fast ML Kit) and moved ONNX / PaddleOCR / Tesseract options into a collapsible **Advanced Settings** section (`UiKit.createCollapsibleSection`).
  - Made Visual & Text Search engine lists collapsible (`Manage Engines ▾`) in `SearchTabBuilder`.
- **Visual Search Upload & Browser Respect**:
  - Preserved user-chosen external browsers (Firefox, Iceraven, etc.) in `LensIntegrationManager` with clipboard + URI permission handoff, and fixed duplicate image submission in `VisualSearchWebActivity` (`window.__bubbleAutoUploadDone` guard + smart form-submit check).
- **Selection Stability**:
  - Added `selectionGeneration` race guards, strict selection-scoped OCR filtering, and anti-merge height checks in `TranslationContextProcessor`.

## [1.2.1] — Imported Model Manager, Smart Detection Controls, AUTO CJK & Engine Delete (`versionCode = 19`, Released 2026-12-01)

### Added
- **Imported Model Manager `[NEW]` (`#18`)**:
  - Dedicated management view inside PaddleOCR ONNX settings showing currently active Detection & Recognition models, switching between built-in and imported models, clean paired deletion, built-in downloads, and HTTP `HEAD` update checking.
  - Binds imported Recognition `.onnx` + `.txt` dictionaries together as **1 validated model entry** (checking ONNX output `vocabSize` against dictionary line count on import) with automatic legacy `rec_custom.onnx` + `dict_custom.txt` migration and an auto-dismissing `NEW` badge (`BADGE_IMPORTED_MODEL_MANAGER`).
- **Persistent Unified PaddleOCR Import Dialog (`#18`)**:
  - Users choose **Detection (`.onnx`)** or **Recognition (`.onnx` + `.txt`)** first inside a persistent dialog with live filename preview; **Import** enables only once all required files are chosen.
- **Smart Detection Controls & Standalone Button (`#16`)**:
  - Added optional **Pause Auto-Translate when Smart Detection finds items** toggle in the **Detection** tab (manual Translate tap still translates immediately).
  - Added standalone **`SMART_DETECT`** button to the customizable Action Panel so users can run Smart Detection independently of Translate and Visual Search.
  - Added **`All (N) ▾`** (`btnQrViewAll`) pill directly to the QR result card.
- **Search Engine Delete Button (`#19`)**:
  - Added Delete button with confirmation dialog for both custom and built-in Visual/Text Search Engines with a strict minimum-1-engine safeguard per category and full recovery via **Reset to Defaults**.

### Fixed & Improved
- **Smart Detection Popup Deduplication & Auto-Search Timer Cancel (`#16`)**:
  - Tapping **All / Semua (N)** or interacting with Smart Detection cards immediately cancels the Visual Search auto-search countdown timer.
  - Enforced **maximum 1 popup per selection** with unified dismissal, full QR/URL/Email/Phone deduplication, and hyphenated wrapped-URL stitching (`ScreenLinkDetector`).
- **Enhanced `AUTO` Non-Latin (CJK) Detection & PaddleOCR Fallback (`#17`)**:
  - Parallel Japanese, Korean, and Chinese ML Kit recognition in `AUTO` translate mode, relaxed mixed-script detection in `ScriptLanguageResolver`, automatic ML Kit CJK fallback when a Latin-only PaddleOCR pack is active, and PaddleOCR DBNet BGR / crop padding / softmax-safe CTC improvements.
- **Donation Reminder Policy Alignment (`#19`)**:
  - Extended the non-intrusive 72-hour Donation Reminder consistently across the 6 settings tabs (**Translation, Search, Detection, Selection, Panel, Appearance**) while preserving the exact same 72-hour grace & shared global cooldown mechanism.
- **Release APKs (`< 20 MB`)**: `Bubble-v1.2.1-arm64-v8a-release.apk` (`18.27 MB`) and `Bubble-v1.2.1-armeabi-v7a-release.apk` (`16.80 MB`), fully localized across `EN / ID / AR`.

## [1.2.0] — Adaptive In-Place Translation, Offline Neural Engines, Smart Detection & UX Polish (`versionCode = 18`, Released 2026-12-01)

### Added
- **Seamless In-Place Adaptive Translation Overlay (`#7`)**:
  - Samples real background colors behind each detected text block (median color + vertical gradient detection) with automatic WCAG 4.5:1 text contrast selection and `StaticLayout` auto-fitting so translated overlays blend naturally into any app or webpage.
- **Optional Offline PaddleOCR Mobile (PP-OCRv4 ONNX) (`#9`)**:
  - On-demand downloadable ONNX OCR packs (5 language packs + custom `.onnx`/`.txt` import) running alongside built-in ML Kit OCR and permanent Tesseract 5.
- **Smart Translation Bridge & Optional Offline Neural NMT (Opus-MT INT8 ONNX) (`#10`)**:
  - Deterministic Unicode Script-First language detection, active OCR pack hints, short UI text guards, and zero failed-result caching.
  - Pure-Kotlin SentencePiece `UnigramTokenizer` with 8 on-demand quantized INT8 Opus-MT ONNX packs supporting direct pairs and automatic English pivot (e.g. `JA → EN → ID` offline) with transparent ML Kit fallback.
- **Dedicated `Detection` Tab & Smart Content Detection Expansion (`#5`, `#15`)**:
  - New non-gated **`Detection`** tab (placed after `Search`) housing all passive/automatic detectors cleanly: **QR Code & Smart Links**, **Offline Email & Phone Detection**, **Exact Offline Unit & Temperature Converter** (`°C/°F/K`, `km/mi`, `cm/in`, `kg/lb`, `mph/km/h`, `L/gal`), and **Offline-First Currency Converter** (25 built-in baseline currencies + optional ~3 KB public rate cache sync, 100% offline in overlay with transparent rate dates).
- **Multi-Line Wrapped URL Stitching & Material 3 Expressive `All (N)` Popup (`#15`)**:
  - Spatial multi-line URL reassembly and OCR slash-spacing repair recover links split across wrapped lines or OCR gaps.
  - Upgraded overlay cards and pickers to solid ~94-96% dark surfaces with a discoverable **`All (N) ▾`** pill opening a unified Material 3 Expressive popup with category filter chips, subtle dividers, per-row **Copy**, and **Copy All**.
- **Local JSON Settings Backup & Restore via Android SAF (`#6`)**:
  - Versioned (`schemaVersion = 1`), 100% local human-readable JSON export/import covering all Bubble preferences without cloud sync or broad storage permissions.
- **Arabic (`ar`) Full RTL Support & Community Localization Studio (`#4`, `#8`)**:
  - Complete Arabic localization (contributed by [@Ultrate](https://github.com/Ultrate)) + RTL layout mirroring across app & overlay, localized Live Pipeline Preview across `EN / ID / AR`, and automated placeholder validation (`I18nPlaceholderValidationTest`).
- **UX Polish, Download Guard, Safe Mode App Picker & Privacy-Safe Diagnostics (`#12`, `#13`, `#15`)**:
  - **Model Download Confirmation Guard** (`~30 MB` in-overlay confirmation prompt before downloading missing ML Kit language models).
  - **Privacy-Safe In-App Diagnostic Logs (`BubbleLogger`)**: async bounded local ring buffer (max 400 lines) recording only technical metrics/crashes — never screen text or images — with in-app viewer (*All / Errors*), Copy, Clear, and `.txt` SAF export.
  - **Cumulative `NEW` Tab Pills & One-Time Post-Update *"What's New"* Dialog** (never interrupts fresh installs; surfaces missed features on version jumps like `v1.0 → v1.2` and clears old highlights on step upgrades).
  - **Smart 3-Day Support Reminder** (`SHOW_ON_FIRST_USE = false`, preserved across updates and reinstalls via privacy-safe `sharedpref/bubble_preferences.xml` Auto Backup and JSON Backup).
  - **Safe Mode Installed Apps Picker**: real-time searchable app picker with real app icons & labels using only `ACTION_MAIN` + `CATEGORY_LAUNCHER` `<queries>` (zero `QUERY_ALL_PACKAGES`).

### Fixed & Optimized
- **Multi-Script ML Kit OCR (Japanese / Korean / Chinese) & Strict Inside-Selection Scoping**: added unbundled Google Play Services ML Kit CJK thin clients (`ja` / `ko` / `zh`, ~10 KB APK delta) with automatic script cascade, strict region fallback guards rejecting oversized WebView containers, high-resolution cropped region scanning + OCR spacing repair for Links & Emails, and strictly scoped QR / Link / Smart Content detection strictly inside the active selection box.
- **Critical Stability & Browser Compatibility (`#11`)**: fixed stale overlay lifecycle, added Firefox/Brave Custom Tabs support, fixed `Translate → Search` delay bypass, fixed drag-to-reorder scroll hijacking, and scoped **Select Text** strictly to active selection bounds with auto-hiding empty action bar.
- **Release APK Optimization (< 20 MB Target) (`#14`)**: migrated ML Kit Language-ID to unbundled Play Services, hardened ONNX Runtime JNI R8 Full Mode rules, async `BubbleLogger` I/O, session-cached currency `RateTable`, and zero-flicker Settings refresh while keeping Tesseract 5 + ONNX Runtime permanently built-in (`18.23 MB` `arm64-v8a` / `16.77 MB` `armeabi-v7a`).

## [1.1.1] — Personalization, Smart Links & Material 3 Expressive Update (`versionCode = 10`)

### Added
- **Material 3 Expressive Main UI Redesign**:
  - Clean minimalist header with Bubble logo, dynamic build version & theme/variant badge (`BuildConfig.VERSION_NAME`), and tagline.
  - **Top Scrollable 7-Segment Tab Bar** (`General`, `Translation`, `Search`, `Selection`, `Panel`, `Appearance`, `More`) with preserved per-tab vertical scroll state and no bottom navigation bar.
  - Plain Material Surface background, rounded 20dp expressive cards, dynamically-sized pill buttons (`minHeight="44dp"`, zero text clipping), and reduced-motion respect.
- **General Segment Enhancements**:
  - Real-time device status summary (Default Digital Assistant, Accessibility Service, Screen Capture mode, Visual Search status, Default Engine, Offline Language count, Overlay Permission).
  - Consolidated core settings right in **General**: **App Interface Language**, **Default Action Mode**, **Auto-Scan QR Codes**, **Auto-Detect Links on Screen**, Safe Mode toggle, Excluded Apps, Quick Settings shortcuts, and Usage Guide.
  - Live preview of the user's currently saved Action Panel configuration.
- **Auto Link Detection & Smart Select Text Links**:
  - Pure-Kotlin `ScreenLinkDetector` automatically detects safe `http://`/`https://` URLs and valid public domains when Bubble opens or when selecting a region, presenting a non-blocking **"Link found. Open link?"** quick card (yielding priority to QR cards to prevent overlap).
  - In **Select Text** mode, link blocks are visually highlighted with cyan accent framing and underline, clickable directly inside the preview card (`FLAG_ACTIVITY_NEW_TASK` safe in Assistant & Accessibility overlays), copyable as clean URLs (**Copy Link**), and openable directly (**Open Link** replacing *Web Search* when a link is selected).
- **Feature 1 — Advanced Selection Customization**:
  - Live interactive `SelectionOverlayView` preview supporting direct drag, resize, and Freeform drawing.
  - 5 selection shapes: **Rectangle**, **Rounded Rectangle**, **Ellipse**, **Freeform** (with optional quadratic Bezier smoothing), and **Custom Curved** (configurable superellipse curvature).
  - 4 border styles: **Solid**, **Dashed**, **Dotted**, **Dash-Dot** with optional reduced-motion-aware border animation.
  - Border color (Material You accent or custom HEX/RGB picker), thickness (`dp`), corner radius (`dp`), curvature level, selection fill tint opacity, outer dim intensity, resize handle visibility/size/color, edge smoothing, minimum selection size, and Reset to Default.
  - Unified `SelectionPathBuilder` shared across Preview, Overlay, and `BitmapCropHelper` so non-rectangular clipping/masking matches visual bounds for both OCR (background-filled outside mask) and Visual Search (transparent mask).
- **Feature 2 — Advanced Translation Customization**:
  - 3 genuinely differentiated **Translation Quality Modes** (`Fast`, `Accurate`, `Natural`) backed by `OcrImagePreprocessor` and `TranslationContextProcessor`.
  - **Context Reconstruction Profiles** (`General`, `Literal`, `Natural`, `Manga / Game`) with spatial paragraph & speech-bubble merging, vertical Japanese/CJK right-to-left column reconstruction, de-hyphenation, OCR glitch cleanup, and mixed-script splitting.
  - Preferred Source Languages, Fallback Source Language, Recently Used Language quick chips, and **Delete Unused Offline Models** cleanup with estimated storage display.
  - Strict separation between ML Kit offline translation packs and Tesseract `.traineddata` OCR models (with header/size validation), vector swap icon, and Live Pipeline Preview.
- **Feature 3 — Advanced Search Engine Customization**:
  - Modular `SearchEngineRegistry` cleanly separating Visual (Image) Search Engines (**Google Lens**, **Yandex Images**, **TinEye**, **Bing Visual Search**, **SauceNAO**, **trace.moe**, **Open With**) and Selected-Text Search Engines (**Google**, **DuckDuckGo**, **Bing**, **Wikipedia**).
  - Enable/disable, set default, vector **`=`** drag-to-reorder handles (with tap-to-pick-position fallback), remember last engine, and validated Custom Visual & Text Search Engine creation/editing/deletion (documented in `docs/Custom-Engine.md` & `docs/Custom-Engine_ID.md`).
  - Search image pipeline optimization: **Original / Balanced / Data Saver** presets, max resolution & compression sliders, format conversion (`Auto` / `PNG` / `JPEG` / `WebP`), optional **Confirm Before Upload**, external browser vs in-app WebView option, and offline/invalid-URL/missing-app error handling.
- **Feature 4 — GitHub Automatic Update Checker (Play-Protect-Friendly)**:
  - Checks `https://api.github.com/repos/AprionoN-Officials/Bubble-Android/releases/latest` (or `/releases` when prereleases enabled) with Semantic Versioning (`SemVer`), ETag caching (`304 Not Modified`), rate-limit cooldown handling, and ABI-aware asset matching (`arm64-v8a` / `armeabi-v7a` / universal).
  - Settings for Auto Check, Check on Launch, Interval (`6h` / `12h` / `24h` / `7d`), Wi-Fi Only, and Include Prerelease (default OFF), scheduled via lightweight Android `JobScheduler` (no foreground service, no embedded tokens).
  - Opens official GitHub Releases directly in the user's browser for transparent downloading — completely eliminating `REQUEST_INSTALL_PACKAGES` and replacing `QUERY_ALL_PACKAGES` with explicit `<queries>` entries to prevent Google Play Protect false positives.
- **Feature 5 — Voluntary Donation Reminder**:
  - Centralized `DonationConfig` & `DonationReminderManager` gated exclusively on in-app customization menus (**Search**, **Selection**, **Panel**, **Appearance** — never on app launch, General/Translation/More, Safe Mode, permissions, update checks, or overlay triggers via gestures/Accessibility/shortcuts).
  - Displays once on first install upon entering an eligible customization tab, then applies a **global 72-hour cooldown** across all eligible tabs once the user taps `Continue` (after the silent 5-second delay). `X` / Back / `Donate` (linking to `https://trakteer.id/apriononurhakim`) never reset cooldown.
- **Feature 6 — Material 3 Expressive & Theme Customization**:
  - `ThemeManager` & `ThemePaletteGenerator` supporting **Follow System**, **Light**, **Dark**, and **AMOLED Black** modes, Android 12+ **Material You Dynamic Color**, 7 curated manual seed palettes + custom HEX/RGB picker, WCAG contrast compliance, **Theme Scope** toggles (Main UI / Overlay / Selection without overwriting manual selection colors), and a Live Theme Preview card.
- **Feature 7 — Custom Action Panel**:
  - Preserves Bubble's iconic minimalist **two-button default** (`Translate` & `Search Image` at Bottom) on fresh installs and after reset.
  - Shared `ActionPanelView` rendering identically in Live Overlay and Main App previews (`Bubble → Panel`).
  - 6 focused, working overlay actions: **Translate**, **Search Image**, **Select Text**, **Copy Image**, **Save Image**, and **Share Image** (QR detection runs automatically without needing a dedicated button).
  - Button enable/disable (minimum 1 active), vector **`=`** drag-to-reorder handles, multi-button layouts (**Horizontal Scroll**, **Two Rows**, **Icon Only**), docking (**Bottom / Top / Left / Right / Custom** with interactive drag-to-position editor & insets-clamped relative coordinates), scale, opacity, spacing, padding, radii, margins, custom colors, and Search Engine Selector toggle.

### Preserved & Verified
- Zero ads, zero paywalls, zero accounts, zero AI chatbots, zero tracking, zero redeem codes.
- All v1.0.0 Safe Mode protections (`FLAG_SECURE`, excluded banking/authenticator apps, password-field skip, RAM-only screenshots) and `BUG-01..BUG-06` fixes preserved intact.

## [1.0.0] — Initial Public Release (`versionCode = 8`)
- Default Digital Assistant (`VoiceInteractionService`), Accessibility Service, and Quick Settings Tile triggers.
- Live on-screen offline translation (31 ML Kit languages), custom Tesseract 5 `.traineddata` OCR, full-screen Select Text, automatic QR/QRIS scanner, multi-engine Visual Search (Google Lens, Yandex, TinEye, Open With), Bubble Safe Mode, and bilingual EN/ID UI.
- Resolved `BUG-01..BUG-06` in live emulator QA.
