# Bubble — Technical Architecture (`com.bubble.screentools`)

This document describes the verified runtime architecture of **Bubble v1.2.0** (`versionCode = 18`, `minSdk = 24`, `targetSdk = 35`, `compileSdk = 35`) directly audited from the source code.

---

## 1. High-Level Architecture

Bubble follows a **lightweight, modular, single-module Android architecture** written in Kotlin using Android Views, Material 3 Expressive (`Theme.Material3.DayNight.NoActionBar` + Android 12+ Material You `DynamicColors`), and Kotlin Coroutines—without heavy DI, Compose, or generative LLM frameworks—to keep memory overhead and signed APK size under 20 MB (`18.23 MB` `arm64-v8a` / `16.77 MB` `armeabi-v7a`).

```mermaid
flowchart TD
    subgraph ModeA["Mode A — Companion App & 8-Segment Personalization Hub"]
        MA["MainActivity\n(Top Scrollable 8-Tab Material 3 Expressive UI + NEW Pills)"]
        TABS["8 Tab Builders\nGeneral | Translation | Search | Detection | Selection | Panel | Appearance | More"]
        LM["LanguageManagerActivity\n(59 ML Kit Languages + Tesseract 5 + PaddleOCR ONNX + Opus-MT Neural NMT)"]
        DON["DonationReminderManager + DonationReminderDialog\n(SHOW_ON_FIRST_USE=false, Smart 3-Day Cooldown)"]
        UPD["UpdateManager + UpdateCheckJobService\n(GitHub Releases API + JobScheduler -> Browser Release Handoff)"]
        BKP["SettingsBackupManager + BubbleLogger\n(SAF JSON Backup + Privacy-Safe 400-Line Diagnostics)"]
        PREFS["BubblePreferences\n(SharedPreferences + JSON Registries)"]
        MA --> TABS
        MA --> LM
        MA --> DON
        MA --> UPD
        MA --> BKP
        TABS <--> PREFS
        LM <--> PREFS
    end

    subgraph Triggers["Entry Points (Zero Recording Prompt on Supported Modes)"]
        DA["Default Digital Assistant\nBubbleVoiceInteractionService\n+ BubbleVoiceInteractionSession\n+ BubbleRecognitionService"]
        AS["Accessibility Service\nBubbleAccessibilityService\n(A11y Button / Shortcut)"]
        QS["Quick Settings Tile\nBubbleTileService\n-> OverlayTriggerActivity"]
        QS --> AS
    end

    subgraph Security["Privacy & Fail-Safe Gate"]
        SM["SafeModeManager\n(Searchable Installed App Picker + Protected Window Check)"]
    end

    subgraph ModeB["Mode B — Interactive Screen Session"]
        BAA["BubbleAssistantActivity\n(Fullscreen Session via SessionSnapshotStore)"]
        BOC["BubbleOverlayController\n(TYPE_ACCESSIBILITY_OVERLAY / WindowManager)"]
        UI["Shared Overlay Views\nSelectionOverlayView + SelectionPathBuilder\nActionPanelView (2-Button Default / 7 Real Tools)\nSelectableTextOverlayView (Scoped) | TranslationOverlayRenderer (Adaptive WCAG 4.5:1)\nOverlayLanguageBarHelper (Unified All (N) Popup)"]
        BAA --> UI
        BOC --> UI
    end

    subgraph Engines["Processing Engines (Strict Inside-Selection Scoping)"]
        CAP["ScreenCaptureManager + BitmapCropHelper + OcrImagePreprocessor\n(All 5 Selection Shapes + High-Res Region Crop)"]
        OCR["OCRManager + TextBlockRegionFilter\n(ML Kit Latin+CJK / PaddleOCR ONNX / Tesseract 5)"]
        A11Y["ScreenTextExtractor / AssistStructure\n(Strict Selection-Scoped Fallback, skips password nodes)"]
        TR["TranslationManager + ScriptLanguageResolver + NeuralNmtOnnxManager\n(Opus-MT INT8 ONNX Pivot + ML Kit 59 Langs + ~30 MB Guard)"]
        QR["QrCodeScanner + QrCodeParser + QrActionHelper\n(Scoped ML Kit Barcode -> QRIS/EMVCo/Wi-Fi/URL/vCard)"]
        LNK["ScreenLinkDetector + SmartContentDetector + CurrencyRateManager\n(Multi-Line URL Stitcher + Email/Phone/Units + 25 Offline Currencies)"]
        VS["SearchEngineRegistry + LensIntegrationManager + VisualSearchWebActivity\n(7 Built-in + Custom Engines, Firefox/Brave Custom Tabs, AdBlock WebView)"]
        EXT["OverlayExtraActionsHelper\n(Copy/Save/Share Image)"]
    end

    DA --> SM
    AS --> SM
    SM -->|Allowed| BAA
    SM -->|Allowed| BOC
    SM -->|Blocked| STOP["Halt, Recycle Bitmaps & Dismiss"]

    BAA --> CAP
    BOC --> CAP
    CAP --> OCR
    OCR -->|Empty Fallback| A11Y
    OCR --> TR
    A11Y --> TR
    CAP --> QR
    CAP --> LNK
    CAP --> VS
    CAP --> EXT
```

---

## 2. Package & Component Map

| Package | Key Classes | Responsibility |
| --- | --- | --- |
| `com.bubble.screentools` | `BubbleApp` | Applies saved locale (`en` / `id` / `ar` RTL), applies saved `ThemeMode`, initializes async `BubbleLogger`, and purges stale temp cache on startup. |
| `ui.main` & `ui.main.tabs` | `MainActivity`, `UiKit`, `LanguageManagerActivity`, `GeneralTabBuilder`, `TranslationTabBuilder`, `SearchTabBuilder`, `DetectionTabBuilder`, `SelectionTabBuilder`, `PanelTabBuilder`, `AppearanceTabBuilder`, `MoreTabBuilder` | Material 3 Expressive **8-tab** top scrollable settings hub (with dedicated **`Detection`** tab), cumulative `NEW` pills, 1× post-update What's New dialog, conflict-free `=` drag-to-reorder handles, live previews, and 4-tab offline model manager (ML Kit, Tesseract 5, PaddleOCR ONNX, Neural NMT ONNX). |
| `ui.overlay` | `BubbleAssistantActivity`, `BubbleOverlayController`, `ActionPanelView`, `OverlayExtraActionsHelper`, `OverlayLanguageBarHelper`, `OverlayRootFrameLayout`, `SelectionOverlayView`, `SelectionPathBuilder`, `SelectionGestureHandler`, `SelectableTextOverlayView`, `TranslationOverlayRenderer` | Full-screen Assistant & Accessibility overlay runtime with **Seamless Adaptive In-Place Translation (`WCAG 4.5:1`)**, 5 selection shapes, 4 border styles, 7 overlay tools, strict inside-selection QR/Link/Smart Content cards + unified solid **`All (N) ▾`** popup, and Scoped Select Text. |
| `theme` | `ThemeManager`, `ThemePaletteGenerator` | Follow System / Light / Dark / AMOLED Black modes, Android 12+ Material You `DynamicColors`, pure-Kotlin WCAG-compliant tonal seed palette synthesis, Theme Scope isolation, and reduced-motion detection. |
| `service` | `BubbleVoiceInteractionService`, `BubbleVoiceInteractionSessionService`, `BubbleVoiceInteractionSession`, `BubbleRecognitionService`, `BubbleAccessibilityService`, `BubbleTileService`, `OverlayTriggerActivity`, `MediaProjectionService` | OS integration entry points (Default Digital Assistant, Accessibility Service, Quick Settings Tile, legacy Android 7–10 MediaProjection fallback). |
| `capture` | `ScreenCaptureManager`, `BitmapCropHelper`, `SessionSnapshotStore`, `MediaProjectionConsentActivity` | In-memory screenshot acquisition, non-rectangular shape masking, high-resolution region cropping, and quality-mode OCR preprocessing. |
| `ocr` | `OCRManager`, `OcrImagePreprocessor`, `TextBlockRegionFilter`, `PaddleOcrOnnxManager`, `TesseractOcrManager`, `ScreenTextExtractor` | 3-Engine Hybrid OCR (unbundled ML Kit Latin+CJK cascade, optional PaddleOCR `PP-OCRv4` ONNX, permanent Tesseract 5 `.traineddata`) + strict selection-bounds fallback filtering. |
| `translation` | `TranslationManager`, `TranslationContextProcessor`, `ScriptLanguageResolver`, `NeuralNmtOnnxManager`, `UnigramTokenizer`, `LanguageDetectionManager`, `SupportedLanguages` | Script-First language detection, pure-Kotlin SentencePiece `UnigramTokenizer` + quantized Opus-MT INT8 ONNX with automatic offline English pivot (`JA → EN → ID`), ML Kit 59-language fallback with `~30 MB` download confirmation guard, and 256-entry `LruCache`. |
| `qr` & `util` | `QrCodeScanner`, `QrCodeParser`, `QrActionHelper`, `ScreenLinkDetector`, `SmartContentDetector`, `CurrencyRateManager`, `SettingsBackupManager`, `BubbleLogger` | Scoped QR/QRIS/Wi-Fi parsing, multi-line wrapped URL stitcher & OCR spacing repair, offline Email/Phone/Unit/Temperature + 25-Currency conversion, SAF JSON backup (`schemaVersion = 1`), and privacy-safe async 400-line diagnostic logger. |
| `lens` | `SearchEngineRegistry`, `LensIntegrationManager`, `TemporaryImageProvider`, `VisualSearchWebActivity`, `WebViewAdBlocker` | Visual & Text search engine registry (7 built-in + custom engines), Firefox/Brave Custom Tabs support, isolated-task WebView with local AdBlocker, image quality presets, and 5-minute `FileProvider` temp cache. |
| `update` | `SemVer`, `GitHubReleaseParser`, `UpdateAssetSelector`, `UpdateManager`, `UpdateCheckJobService` | GitHub Releases API checker with SemVer comparison, ETag caching, rate-limit handling, ABI matching, lightweight `JobScheduler` scheduling, and direct browser handoff to GitHub Releases (zero `REQUEST_INSTALL_PACKAGES` permission). |
| `donation` | `DonationConfig`, `DonationReminderManager`, `DonationReminderDialog` | Voluntary reminder triggered once on fresh install in customization menus (`Search`, `Selection`, `Panel`, `Appearance`) with a shared 72-hour global cooldown after Continue (never during overlay triggers), injectable clock for testing, and lifecycle-aware 5-second silent Continue delay. |
| `security` | `SafeModeManager` | Evaluates foreground package against editable excluded list (14 default banking/e-wallet/authenticator/ID apps) and checks protected windows to halt scanning fail-safely. |
| `data` & `model` | `BubblePreferences`, `BubbleState` | Backward-compatible `SharedPreferences` repository and strongly-typed configuration models. |
| `util` | `CompatibilityHelper`, `LocaleHelper`, `PerformanceManager`, `ScreenLinkDetector` | API 24–35 compatibility guards, per-app single-tag locale switching, debounce timings, volatile cache cleanup, and safe URL extraction/launch. |

---

## 3. Screen Capture Hierarchy

Bubble prioritizes capture mechanisms that require **no MediaProjection "Start recording or casting?" dialog**:

1. **Default Digital Assistant (Android 7–15 / API 24–35)**
   - Triggered via `VoiceInteractionService` (`BubbleVoiceInteractionSession`).
   - Android directly supplies both the screen `Bitmap` (`onHandleScreenshot`) and `AssistStructure` (`onHandleAssist`).
   - Hardware bitmaps are copied to software `ARGB_8888`, checked against `SafeModeManager`, transferred via `SessionSnapshotStore` (single-consume, cleared immediately), and displayed in `BubbleAssistantActivity`.
   - Requires **neither** `AccessibilityService` **nor** `SYSTEM_ALERT_WINDOW`.
2. **Silent Accessibility Screenshot (Android 11+ / API 30+)**
   - Triggered via Accessibility Button/Shortcut or Quick Settings Tile (`BubbleAccessibilityService`).
   - Calls `AccessibilityService.takeScreenshot(Display.DEFAULT_DISPLAY, ...)` (`android:canTakeScreenshot="true"`).
   - Converts `HardwareBuffer` to software `ARGB_8888`, closes the buffer immediately, and respects `ERROR_TAKE_SCREENSHOT_SECURE_WINDOW` (`FLAG_SECURE`).
   - Uses `WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY` when invoked from `BubbleAccessibilityService`.
3. **Legacy MediaProjection Fallback (Android 7–10 / API 24–29)**
   - Used only when Accessibility silent screenshots are unsupported (`API < 30`) and the user activates via Accessibility/Tile rather than Default Assistant.
   - `MediaProjectionService.startWithGrant()` enters foreground mode (`foregroundServiceType="mediaProjection"`) *before* calling `getMediaProjection()` to avoid Android `SecurityException` races.
   - Captures frames strictly in RAM via `VirtualDisplay` + `ImageReader` and releases them when the session ends.

---

## 4. Hybrid Text Detection, OCR & Translation Pipeline

```mermaid
sequenceDiagram
    participant U as User
    participant O as Overlay / Assistant UI
    participant C as BitmapCropHelper
    participant T as OCRManager (Tesseract / ML Kit)
    participant A as ScreenTextExtractor / AssistStructure
    participant TR as TranslationManager (ML Kit)

    U->>O: Select region (or Entire Screen)
    O->>O: Wait 650 ms debounce (canceled on touch/resize)
    O->>C: Crop region (+2x upscale & 16px pad for OCR)
    C-->>O: CroppedBitmapResult (bitmap, offsets, scaleX/Y, padPx)
    O->>T: recognizeBitmap()
    alt Custom Tesseract 5 enabled & .traineddata installed
        T->>T: TessBaseAPI line-level recognition
    end
    alt Tesseract disabled or empty
        T->>T: ML Kit Play Services Text Recognition
    end
    alt OCR returns empty
        O->>A: Fallback to Accessibility / AssistStructure (skips password fields)
    end
    O->>TR: translateBlocks(blocks, source, target, autoDetect, cache=true)
    TR->>TR: Check 256-entry LruCache -> On-device ML Kit Translate
    TR-->>O: TranslatedBlock list (mapped to view coordinates)
    O->>U: Render TranslationOverlayRenderer + auto-hide bottom controls
```

---

## 5. Multi-Engine Visual Search & Temporary Image Lifecycle

- **Delay Protection**: Selecting a region in Visual Search mode starts a **1,800 ms** (`PerformanceManager.getVisualSearchDebounceMs()`) cancelable countdown (`2s → 1s`). Touching any selection handle immediately cancels the countdown so users can adjust framing before external apps open.
- **Dispatch Targets**:
  - **Google Lens (Default)**: Targeted `Intent.ACTION_SEND` (`image/png`) to `com.google.ar.lens`, falling back to `com.google.android.googlequicksearchbox`, then native Android `ACTION_VIEW` (*Open With*) chooser.
  - **Yandex Images / TinEye**: Opened in-app via `VisualSearchWebActivity` (`WebView`) with JavaScript `DataTransfer` file injection and top engine-switcher chips.
  - **Open With (`SHARESHEET` enum)**: Opens Android's native `ACTION_VIEW` chooser (`Pilih aplikasi untuk membuka`).
- **Temporary Cache Cleanup**: `TemporaryImageProvider` writes cropped PNGs solely to `cacheDir/lens_temp/bubble_lens_<timestamp>.png` (never MediaStore/gallery). Files expire after **5 minutes** and are purged automatically on next capture or immediately via *Clear Cache* in Settings.

---

## 6. Privacy & Safe Mode Enforcement

- **Default Excluded List**: Ships with 14 common mobile banking, e-wallet, password manager, authenticator, and digital ID packages (`BubblePreferences.DEFAULT_EXCLUDED_PACKAGES`), fully editable by the user.
- **Runtime Monitoring**: `BubbleAccessibilityService` listens to `TYPE_WINDOW_STATE_CHANGED` and invokes `BubbleOverlayController.haltAllAndDismiss()` immediately if an excluded app enters the foreground.
- **Password & Secure Content Protection**:
  - `ScreenTextExtractor` skips nodes where `node.isPassword == true`.
  - `BubbleVoiceInteractionSession` skips `AssistStructure.ViewNode` fields with text/number password `inputType` flags.
  - Android `FLAG_SECURE` windows are respected without workaround attempts.
- **Zero Persistent Screenshot Storage**: Full-screen snapshots are kept exclusively in RAM and recycled immediately on overlay dismissal. The **only** user-initiated gallery write is when the user explicitly taps *Save QR* (or selects a payment app that requires gallery QRIS import), saving a cropped QR PNG to `Pictures/BubbleQR`.

---

## 7. Build & APK Size Architecture

Configured in `app/build.gradle.kts` and `gradle.properties`:
- **R8 Full Mode**: `android.enableR8.fullMode=true`, `isMinifyEnabled = true`, `isShrinkResources = true`.
- **ABI Splits**: Separate `arm64-v8a` and `armeabi-v7a` APKs (`isUniversalApk = false`).
- **Compressed Native Libraries**: `packaging.jniLibs.useLegacyPackaging = true` compresses Tesseract/Leptonica & ML Kit `.so` binaries inside the APK.
- **Unbundled Play Services ML Kit**: `play-services-mlkit-text-recognition:19.0.1` and `play-services-mlkit-barcode-scanning:18.3.1` keep vision models out of the base APK, while ML Kit translation models (~30 MB each) and Tesseract `.traineddata` packs are downloaded on demand.
- **Resource Pruning**: `resourceConfigurations += listOf("id", "in", "en")` strips unused library translations.
