package com.bubble.screentools.ui.main

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.bubble.screentools.R
import com.bubble.screentools.data.BubblePreferences
import com.bubble.screentools.data.ChangelogBadgeManager
import com.bubble.screentools.ocr.PaddleOnnxOcrManager
import com.bubble.screentools.ocr.TesseractOcrManager
import com.bubble.screentools.translation.LanguageDetectionManager
import com.bubble.screentools.translation.SupportedLanguages
import com.bubble.screentools.translation.TranslationManager
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Bilingual (EN/ID) Material 3 Manager for Offline ML Kit Translation Models
 * and Custom Tesseract 5 OCR `.traineddata` Import & Quick Download.
 */
class LanguageManagerActivity : AppCompatActivity() {

    private lateinit var preferences: BubblePreferences
    private lateinit var badgeManager: ChangelogBadgeManager
    private lateinit var translationManager: TranslationManager
    private lateinit var contentContainer: LinearLayout
    private lateinit var tabLayout: TabLayout
    private var badgeAutoDismissJob: Job? = null

    private var downloadedMlKitModels: Set<String> = emptySet()
    private var busyCodes: MutableSet<String> = mutableSetOf()
    private var nmtProgressMap: MutableMap<String, String> = mutableMapOf()
    private var searchQuery: String = ""
    private var selectedTab: Int = 0

    // Persistent state for v1.2.1 Unified PaddleOCR Import Dialog (never closes on type selection)
    private var pendingImportKind: PaddleOnnxOcrManager.ImportedModelKind? = null
    private var pendingImportOnnxUri: Uri? = null
    private var pendingImportDictUri: Uri? = null
    private var pendingImportOnnxName: String = ""
    private var pendingImportDictName: String = ""
    private var onImportDialogRefresh: (() -> Unit)? = null

    // Model Update Check state for Imported Model Manager [NEW]
    private var checkingModelUpdates: Boolean = false
    private var modelUpdateBannerText: String? = null
    private var updatablePaddleIds: Set<String> = emptySet()

    private val importTrainedDataLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            Toast.makeText(this@LanguageManagerActivity, getString(R.string.toast_importing_ocr), Toast.LENGTH_SHORT).show()
            val result = TesseractOcrManager.importFromUri(this@LanguageManagerActivity, uri)
            result.onSuccess { code ->
                preferences.activeTesseractLang = code
                preferences.useTesseractOcr = true
                Toast.makeText(
                    this@LanguageManagerActivity,
                    getString(R.string.toast_imported_ocr_ok, code),
                    Toast.LENGTH_LONG
                ).show()
                renderCurrentTab()
            }.onFailure { err ->
                Toast.makeText(
                    this@LanguageManagerActivity,
                    err.message ?: "Import failed.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private val pickPaddleOnnxLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        pendingImportOnnxUri = uri
        pendingImportOnnxName = PaddleOnnxOcrManager.resolveDisplayName(this, uri).ifBlank { "model.onnx" }
        onImportDialogRefresh?.invoke()
    }

    private val pickPaddleDictLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        pendingImportDictUri = uri
        pendingImportDictName = PaddleOnnxOcrManager.resolveDisplayName(this, uri).ifBlank { "dict.txt" }
        onImportDialogRefresh?.invoke()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        preferences = BubblePreferences(this)
        badgeManager = ChangelogBadgeManager.fromPreferences(preferences)
        com.bubble.screentools.theme.ThemeManager.applyToActivityBeforeContent(this, preferences)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        com.bubble.screentools.util.CompatibilityHelper.applySystemBarAppearance(window, this)

        translationManager = TranslationManager(LanguageDetectionManager(), this)
        selectedTab = intent.getIntExtra(EXTRA_INITIAL_TAB, 0)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        val toolbar = MaterialToolbar(this).apply {
            title = getString(R.string.lang_manager_title)
            setNavigationIcon(android.R.drawable.ic_menu_revert)
            setNavigationOnClickListener { finish() }
        }
        root.addView(toolbar)

        tabLayout = TabLayout(this).apply {
            tabMode = TabLayout.MODE_SCROLLABLE
            addTab(newTab().setText(getString(R.string.tab_offline_translation)))
            addTab(newTab().setText(getString(R.string.tab_custom_ocr)))
            addTab(newTab().setText(getString(R.string.tab_paddle_onnx)))
            addTab(newTab().setText(getString(R.string.tab_neural_nmt)))
            addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
                override fun onTabSelected(tab: TabLayout.Tab) {
                    selectedTab = tab.position
                    renderCurrentTab()
                }
                override fun onTabUnselected(tab: TabLayout.Tab) = Unit
                override fun onTabReselected(tab: TabLayout.Tab) = Unit
            })
        }
        root.addView(tabLayout)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            isFillViewport = true
        }
        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(16)
            setPadding(pad, dp(12), pad, dp(24))
        }
        scroll.addView(contentContainer)
        root.addView(scroll)

        setContentView(root)

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        tabLayout.getTabAt(selectedTab)?.select()
        refreshMlKitModels()
    }

    override fun onDestroy() {
        badgeAutoDismissJob?.cancel()
        translationManager.release()
        super.onDestroy()
    }

    private fun refreshMlKitModels() {
        lifecycleScope.launch {
            downloadedMlKitModels = translationManager.getDownloadedModels()
            renderCurrentTab()
        }
    }

    private fun renderCurrentTab() {
        contentContainer.removeAllViews()
        when (selectedTab) {
            0 -> renderMlKitLanguagesTab()
            1 -> renderTesseractModelsTab()
            2 -> renderPaddleOnnxModelsTab()
            else -> renderNeuralNmtModelsTab()
        }
    }

    private fun renderMlKitLanguagesTab() {
        renderOfflineReadinessCard()

        val info = TextView(this).apply {
            text = getString(R.string.lang_manager_info)
            textSize = 13f
            alpha = 0.78f
            setPadding(0, 0, 0, dp(12))
        }
        contentContainer.addView(info)

        val searchBox = EditText(this).apply {
            hint = getString(R.string.lang_search_hint)
            setText(searchQuery)
            setSelection(searchQuery.length)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    val next = s?.toString()?.trim().orEmpty()
                    if (next != searchQuery) {
                        searchQuery = next
                        renderCurrentTab()
                    }
                }
            })
        }
        contentContainer.addView(searchBox)

        val filtered = SupportedLanguages.TARGET_LANGUAGES.filter {
            searchQuery.isBlank() ||
                it.displayName.contains(searchQuery, ignoreCase = true) ||
                it.code.contains(searchQuery, ignoreCase = true)
        }

        for (lang in filtered) {
            val isDownloaded = downloadedMlKitModels.contains(lang.code)
            val isBusy = busyCodes.contains(lang.code)

            val card = createCard()
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }

            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(this).apply {
                text = lang.displayName
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
            })
            textCol.addView(TextView(this).apply {
                text = when {
                    isBusy -> getString(R.string.status_processing)
                    isDownloaded -> getString(R.string.status_downloaded_offline)
                    else -> getString(R.string.status_not_downloaded_fmt, lang.shortLabel)
                }
                textSize = 12f
                alpha = 0.72f
            })
            row.addView(textCol)

            val actionBtn = if (isDownloaded) {
                MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = if (isBusy) "..." else getString(R.string.btn_delete)
                    isEnabled = !isBusy
                    setOnClickListener {
                        busyCodes.add(lang.code)
                        renderCurrentTab()
                        lifecycleScope.launch {
                            val ok = translationManager.deleteLanguageModel(lang.code)
                            busyCodes.remove(lang.code)
                            Toast.makeText(
                                this@LanguageManagerActivity,
                                if (ok) getString(R.string.toast_lang_deleted, lang.displayName)
                                else getString(R.string.toast_lang_delete_failed),
                                Toast.LENGTH_SHORT
                            ).show()
                            refreshMlKitModels()
                        }
                    }
                }
            } else {
                MaterialButton(this).apply {
                    text = if (isBusy) getString(R.string.btn_downloading) else getString(R.string.btn_download)
                    isEnabled = !isBusy
                    setOnClickListener {
                        busyCodes.add(lang.code)
                        renderCurrentTab()
                        lifecycleScope.launch {
                            val ok = translationManager.downloadLanguageModel(lang.code)
                            busyCodes.remove(lang.code)
                            Toast.makeText(
                                this@LanguageManagerActivity,
                                if (ok) getString(R.string.toast_lang_downloaded, lang.displayName)
                                else getString(R.string.toast_lang_download_failed),
                                Toast.LENGTH_SHORT
                            ).show()
                            refreshMlKitModels()
                        }
                    }
                }
            }
            row.addView(actionBtn)
            card.addView(row)
            contentContainer.addView(card)
        }
    }

    private fun renderTesseractModelsTab() {
        val installed = TesseractOcrManager.listInstalledModels(this)

        val headerCard = createCard()
        val headerBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        headerBox.addView(TextView(this).apply {
            text = getString(R.string.ocr_card_title)
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
        })
        headerBox.addView(TextView(this).apply {
            text = getString(R.string.ocr_card_desc)
            textSize = 12.5f
            alpha = 0.78f
            setPadding(0, dp(4), 0, dp(10))
        })

        val swEnable = MaterialSwitch(this).apply {
            text = getString(R.string.switch_use_tesseract)
            isChecked = preferences.useTesseractOcr
            setOnCheckedChangeListener { _, checked ->
                if (checked && installed.isEmpty()) {
                    isChecked = false
                    Toast.makeText(
                        this@LanguageManagerActivity,
                        getString(R.string.toast_need_one_ocr_model),
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    preferences.useTesseractOcr = checked
                    if (checked && preferences.activeTesseractLang.isBlank() && installed.isNotEmpty()) {
                        preferences.activeTesseractLang = installed.first().code
                    }
                    renderCurrentTab()
                }
            }
        }
        headerBox.addView(swEnable)

        val importBtn = MaterialButton(this).apply {
            text = getString(R.string.btn_import_traineddata)
            setOnClickListener {
                importTrainedDataLauncher.launch(arrayOf("*/*"))
            }
        }
        headerBox.addView(importBtn)
        headerCard.addView(headerBox)
        contentContainer.addView(headerCard)

        contentContainer.addView(TextView(this).apply {
            text = getString(R.string.ocr_installed_header_fmt, installed.size)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(14), 0, dp(8))
        })

        if (installed.isEmpty()) {
            contentContainer.addView(TextView(this).apply {
                text = getString(R.string.ocr_none_installed)
                textSize = 13f
                alpha = 0.7f
                setPadding(0, 0, 0, dp(12))
            })
        } else {
            for (model in installed) {
                val isActive = preferences.activeTesseractLang == model.code && preferences.useTesseractOcr
                val sizeMb = String.format(Locale.US, "%.1f MB", model.sizeBytes / (1024.0 * 1024.0))

                val card = createCard()
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                }
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                col.addView(TextView(this).apply {
                    text = if (isActive) getString(R.string.ocr_active_label_fmt, model.code) else model.code
                    textSize = 15f
                    setTypeface(typeface, Typeface.BOLD)
                })
                col.addView(TextView(this).apply {
                    text = "${model.fileName} • $sizeMb"
                    textSize = 12f
                    alpha = 0.72f
                })
                row.addView(col)

                if (!isActive) {
                    row.addView(MaterialButton(this).apply {
                        text = getString(R.string.btn_use)
                        setOnClickListener {
                            preferences.activeTesseractLang = model.code
                            preferences.useTesseractOcr = true
                            Toast.makeText(
                                this@LanguageManagerActivity,
                                getString(R.string.toast_ocr_active_fmt, model.code),
                                Toast.LENGTH_SHORT
                            ).show()
                            renderCurrentTab()
                        }
                    })
                }
                row.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = getString(R.string.btn_delete)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(8) }
                    setOnClickListener {
                        AlertDialog.Builder(this@LanguageManagerActivity)
                            .setTitle(getString(R.string.dialog_delete_ocr_title))
                            .setMessage(getString(R.string.dialog_delete_ocr_msg, model.fileName))
                            .setPositiveButton(getString(R.string.btn_delete)) { _, _ ->
                                TesseractOcrManager.deleteModel(this@LanguageManagerActivity, model.code)
                                if (preferences.activeTesseractLang == model.code) {
                                    val remaining = TesseractOcrManager.listInstalledModels(this@LanguageManagerActivity)
                                    preferences.activeTesseractLang = remaining.firstOrNull()?.code.orEmpty()
                                    if (remaining.isEmpty()) preferences.useTesseractOcr = false
                                }
                                renderCurrentTab()
                            }
                            .setNegativeButton(getString(R.string.btn_cancel), null)
                            .show()
                    }
                })
                card.addView(row)
                contentContainer.addView(card)
            }
        }

        contentContainer.addView(TextView(this).apply {
            text = getString(R.string.ocr_quick_download_header)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(14), 0, dp(8))
        })

        val installedCodes = installed.map { it.code }.toSet()
        for (item in TesseractOcrManager.QUICK_DOWNLOAD_MODELS) {
            val already = installedCodes.contains(item.code)
            val isBusy = busyCodes.contains("tess_${item.code}")
            val card = createCard()
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            row.addView(TextView(this).apply {
                text = item.label
                textSize = 14f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = when {
                    isBusy -> getString(R.string.btn_downloading)
                    already -> getString(R.string.btn_installed)
                    else -> getString(R.string.btn_download)
                }
                isEnabled = !already && !isBusy
                setOnClickListener {
                    busyCodes.add("tess_${item.code}")
                    renderCurrentTab()
                    lifecycleScope.launch {
                        val res = TesseractOcrManager.downloadOfficialModel(this@LanguageManagerActivity, item.code)
                        busyCodes.remove("tess_${item.code}")
                        res.onSuccess { code ->
                            if (preferences.activeTesseractLang.isBlank()) {
                                preferences.activeTesseractLang = code
                                preferences.useTesseractOcr = true
                            }
                            Toast.makeText(
                                this@LanguageManagerActivity,
                                getString(R.string.toast_ocr_download_ok, code),
                                Toast.LENGTH_SHORT
                            ).show()
                        }.onFailure { err ->
                            Toast.makeText(
                                this@LanguageManagerActivity,
                                err.message ?: getString(R.string.toast_lang_download_failed),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        renderCurrentTab()
                    }
                }
            })
            card.addView(row)
            contentContainer.addView(card)
        }
    }

    private fun renderPaddleOnnxModelsTab() {
        PaddleOnnxOcrManager.ensureLegacyCustomMigrated(this)
        val activeDetId = PaddleOnnxOcrManager.resolveActiveDetId(this, preferences.activePaddleDetId)
        val builtinDetInstalled = PaddleOnnxOcrManager.isBuiltinDetectionInstalled(this)
        val anyDetInstalled = PaddleOnnxOcrManager.isDetectionModelInstalled(this, activeDetId)
        val builtinDetSizeMb = if (builtinDetInstalled) {
            String.format(Locale.US, "%.1f MB", PaddleOnnxOcrManager.getDetModelFile(this).length() / (1024.0 * 1024.0))
        } else "—"
        val packStatuses = PaddleOnnxOcrManager.listAllPackStatuses(this)
        val installedPacks = PaddleOnnxOcrManager.listInstalledPackIds(this)
        val importedModels = PaddleOnnxOcrManager.listImportedModels(this)
        val isPaddleActive = preferences.ocrEngineMode == com.bubble.screentools.model.OcrEngineMode.PADDLE_ONNX

        // 1. Engine Header & Enable Switch Card
        val headerCard = createCard()
        val headerBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        headerBox.addView(TextView(this).apply {
            text = getString(R.string.paddle_card_title)
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
        })
        headerBox.addView(TextView(this).apply {
            text = getString(R.string.paddle_card_desc)
            textSize = 12.5f
            alpha = 0.78f
            setPadding(0, dp(4), 0, dp(10))
        })

        val swPaddle = MaterialSwitch(this).apply {
            text = getString(R.string.switch_use_paddle_onnx)
            isChecked = isPaddleActive
            setOnCheckedChangeListener { _, checked ->
                if (checked && (!anyDetInstalled || installedPacks.isEmpty())) {
                    isChecked = false
                    Toast.makeText(
                        this@LanguageManagerActivity,
                        getString(R.string.toast_paddle_need_model),
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    preferences.ocrEngineMode = if (checked) {
                        if (!installedPacks.contains(preferences.activePaddlePack) && installedPacks.isNotEmpty()) {
                            preferences.activePaddlePack = installedPacks.first()
                        }
                        preferences.activePaddleDetId = activeDetId
                        com.bubble.screentools.model.OcrEngineMode.PADDLE_ONNX
                    } else {
                        com.bubble.screentools.model.OcrEngineMode.ML_KIT
                    }
                    renderCurrentTab()
                }
            }
        }
        headerBox.addView(swPaddle)

        val detStatus = if (builtinDetInstalled) {
            getString(R.string.paddle_det_installed_fmt, builtinDetSizeMb)
        } else {
            getString(R.string.paddle_det_missing)
        }
        headerBox.addView(TextView(this).apply {
            text = detStatus
            textSize = 12.5f
            alpha = 0.85f
            setPadding(0, dp(6), 0, dp(10))
        })

        val detRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
        }
        val detBusy = busyCodes.contains("paddle_det")
        val detHasUpdate = updatablePaddleIds.contains(PaddleOnnxOcrManager.BUILTIN_DET_ID)
        detRow.addView(MaterialButton(this).apply {
            text = when {
                detBusy -> getString(R.string.btn_downloading)
                detHasUpdate -> getString(R.string.btn_update_model)
                builtinDetInstalled -> getString(R.string.btn_installed)
                else -> getString(R.string.btn_download_det)
            }
            isEnabled = (!builtinDetInstalled || detHasUpdate) && !detBusy
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                busyCodes.add("paddle_det")
                renderCurrentTab()
                lifecycleScope.launch {
                    val res = PaddleOnnxOcrManager.downloadDetectionModel(this@LanguageManagerActivity)
                    busyCodes.remove("paddle_det")
                    res.onSuccess {
                        updatablePaddleIds = updatablePaddleIds - PaddleOnnxOcrManager.BUILTIN_DET_ID
                        Toast.makeText(this@LanguageManagerActivity, getString(R.string.toast_paddle_det_ok), Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(this@LanguageManagerActivity, err.message ?: getString(R.string.toast_lang_download_failed), Toast.LENGTH_LONG).show()
                    }
                    renderCurrentTab()
                }
            }
        })
        if (builtinDetInstalled && activeDetId != PaddleOnnxOcrManager.BUILTIN_DET_ID) {
            detRow.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = getString(R.string.btn_use)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.MATCH_PARENT
                ).apply { marginStart = dp(6) }
                setOnClickListener {
                    preferences.activePaddleDetId = PaddleOnnxOcrManager.BUILTIN_DET_ID
                    Toast.makeText(
                        this@LanguageManagerActivity,
                        getString(R.string.toast_paddle_model_switched_fmt, getString(R.string.paddle_builtin_det_row_title)),
                        Toast.LENGTH_SHORT
                    ).show()
                    renderCurrentTab()
                }
            })
        }
        headerBox.addView(detRow)
        headerCard.addView(headerBox)
        contentContainer.addView(headerCard)

        // 2. Imported Model Manager [NEW] Card (Points 4 & 6)
        val managerCard = createCard()
        val managerBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = getString(R.string.paddle_manager_title)
            textSize = 15.5f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val showManagerNewBadge = badgeManager.isBadgeVisible(ChangelogBadgeManager.BADGE_IMPORTED_MODEL_MANAGER)
        if (showManagerNewBadge) {
            badgeAutoDismissJob?.cancel()
            badgeAutoDismissJob = lifecycleScope.launch {
                delay(ChangelogBadgeManager.TAB_VIEW_AUTO_DISMISS_DELAY_MS)
                badgeManager.dismissBadge(ChangelogBadgeManager.BADGE_IMPORTED_MODEL_MANAGER)
                if (!isFinishing && selectedTab == 2) {
                    renderCurrentTab()
                }
            }
            titleRow.addView(TextView(this).apply {
                text = getString(R.string.badge_new_feature).uppercase(Locale.getDefault())
                textSize = 10.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(0xFFFFFFFF.toInt())
                setPadding(dp(8), dp(2), dp(8), dp(2))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(999).toFloat()
                    setColor(0xFF1A73E8.toInt())
                }
            })
        }
        managerBox.addView(titleRow)

        managerBox.addView(TextView(this).apply {
            text = getString(R.string.paddle_manager_subtitle)
            textSize = 12f
            alpha = 0.76f
            setPadding(0, dp(4), 0, dp(8))
        })

        val activeDetLabel = if (anyDetInstalled) {
            PaddleOnnxOcrManager.getDisplayNameForDet(this, activeDetId)
        } else "—"
        val activeRecLabel = if (installedPacks.isNotEmpty()) {
            PaddleOnnxOcrManager.getDisplayNameForPack(this, preferences.activePaddlePack)
        } else "—"
        managerBox.addView(TextView(this).apply {
            text = getString(R.string.paddle_active_summary_fmt, activeDetLabel, activeRecLabel)
            textSize = 12.5f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(0x141A73E8)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        })

        val managerActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
        }
        managerActions.addView(MaterialButton(this).apply {
            text = getString(R.string.btn_import_custom_onnx)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                badgeManager.dismissBadge(ChangelogBadgeManager.BADGE_IMPORTED_MODEL_MANAGER)
                showPaddleImportDialog()
            }
        })
        managerActions.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = if (checkingModelUpdates) getString(R.string.btn_checking_updates) else getString(R.string.btn_check_model_updates)
            isEnabled = !checkingModelUpdates
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp(6) }
            setOnClickListener {
                badgeManager.dismissBadge(ChangelogBadgeManager.BADGE_IMPORTED_MODEL_MANAGER)
                checkingModelUpdates = true
                modelUpdateBannerText = null
                renderCurrentTab()
                lifecycleScope.launch {
                    val result = PaddleOnnxOcrManager.checkModelUpdates(this@LanguageManagerActivity)
                    checkingModelUpdates = false
                    updatablePaddleIds = result.updatableIds.toSet()
                    modelUpdateBannerText = when {
                        result.checkedCount == 0 && result.online -> getString(R.string.paddle_update_none_installed)
                        !result.online -> getString(R.string.paddle_update_offline_fmt, result.errorMessage ?: "Offline")
                        result.updatableIds.isEmpty() -> getString(R.string.paddle_update_up_to_date_fmt, result.checkedCount)
                        else -> getString(R.string.paddle_update_available_fmt, result.updatableIds.size)
                    }
                    renderCurrentTab()
                }
            }
        })
        managerBox.addView(managerActions)

        modelUpdateBannerText?.let { banner ->
            managerBox.addView(TextView(this).apply {
                text = banner
                textSize = 12f
                alpha = 0.88f
                setPadding(0, dp(8), 0, dp(2))
            })
        }

        managerBox.addView(TextView(this).apply {
            text = getString(R.string.paddle_imported_list_header_fmt, importedModels.size)
            textSize = 13.5f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(12), 0, dp(6))
        })

        if (importedModels.isEmpty()) {
            managerBox.addView(TextView(this).apply {
                text = getString(R.string.paddle_imported_empty)
                textSize = 12f
                alpha = 0.72f
            })
        } else {
            for (model in importedModels) {
                val isModelActive = when (model.kind) {
                    PaddleOnnxOcrManager.ImportedModelKind.RECOGNITION ->
                        isPaddleActive && (preferences.activePaddlePack == model.id ||
                            (preferences.activePaddlePack == PaddleOnnxOcrManager.CUSTOM_PACK_ID &&
                                model.id == PaddleOnnxOcrManager.LEGACY_MIGRATED_REC_ID))
                    PaddleOnnxOcrManager.ImportedModelKind.DETECTION ->
                        activeDetId == model.id
                }
                val sizeMb = String.format(Locale.US, "%.1f MB", model.sizeBytes / (1024.0 * 1024.0))
                val itemCard = createCard()
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                col.addView(TextView(this).apply {
                    text = if (isModelActive) "${model.name}  ★" else model.name
                    textSize = 14f
                    setTypeface(typeface, Typeface.BOLD)
                })
                col.addView(TextView(this).apply {
                    text = when (model.kind) {
                        PaddleOnnxOcrManager.ImportedModelKind.RECOGNITION -> getString(
                            R.string.paddle_imported_rec_meta_fmt,
                            sizeMb,
                            model.dictCharCount,
                            model.onnxFileName,
                            model.dictFileName ?: "dict.txt"
                        )
                        PaddleOnnxOcrManager.ImportedModelKind.DETECTION -> getString(
                            R.string.paddle_imported_det_meta_fmt,
                            sizeMb,
                            model.onnxFileName
                        )
                    }
                    textSize = 11.5f
                    alpha = 0.74f
                })
                row.addView(col)

                if (!isModelActive) {
                    row.addView(MaterialButton(this).apply {
                        text = getString(R.string.btn_use)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(6) }
                        setOnClickListener {
                            when (model.kind) {
                                PaddleOnnxOcrManager.ImportedModelKind.RECOGNITION -> {
                                    preferences.activePaddlePack = model.id
                                    if (anyDetInstalled) {
                                        preferences.ocrEngineMode = com.bubble.screentools.model.OcrEngineMode.PADDLE_ONNX
                                    }
                                }
                                PaddleOnnxOcrManager.ImportedModelKind.DETECTION -> {
                                    preferences.activePaddleDetId = model.id
                                    if (installedPacks.isNotEmpty()) {
                                        preferences.ocrEngineMode = com.bubble.screentools.model.OcrEngineMode.PADDLE_ONNX
                                    }
                                }
                            }
                            Toast.makeText(
                                this@LanguageManagerActivity,
                                getString(R.string.toast_paddle_model_switched_fmt, model.name),
                                Toast.LENGTH_SHORT
                            ).show()
                            renderCurrentTab()
                        }
                    })
                }
                row.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = getString(R.string.btn_delete)
                    setOnClickListener {
                        AlertDialog.Builder(this@LanguageManagerActivity)
                            .setTitle(getString(R.string.paddle_dialog_delete_title))
                            .setMessage(getString(R.string.paddle_dialog_delete_msg_fmt, model.name))
                            .setPositiveButton(getString(R.string.btn_delete)) { _, _ ->
                                PaddleOnnxOcrManager.deleteImportedModel(this@LanguageManagerActivity, model.id)
                                if (model.kind == PaddleOnnxOcrManager.ImportedModelKind.RECOGNITION &&
                                    preferences.activePaddlePack == model.id
                                ) {
                                    val remaining = PaddleOnnxOcrManager.listInstalledPackIds(this@LanguageManagerActivity)
                                    if (remaining.isEmpty()) {
                                        if (preferences.ocrEngineMode == com.bubble.screentools.model.OcrEngineMode.PADDLE_ONNX) {
                                            preferences.ocrEngineMode = com.bubble.screentools.model.OcrEngineMode.ML_KIT
                                        }
                                    } else {
                                        preferences.activePaddlePack = remaining.first()
                                    }
                                } else if (model.kind == PaddleOnnxOcrManager.ImportedModelKind.DETECTION &&
                                    preferences.activePaddleDetId == model.id
                                ) {
                                    val fallbackDet = PaddleOnnxOcrManager.resolveActiveDetId(
                                        this@LanguageManagerActivity,
                                        PaddleOnnxOcrManager.BUILTIN_DET_ID
                                    )
                                    preferences.activePaddleDetId = fallbackDet
                                    if (!PaddleOnnxOcrManager.isDetectionModelInstalled(this@LanguageManagerActivity, fallbackDet) &&
                                        preferences.ocrEngineMode == com.bubble.screentools.model.OcrEngineMode.PADDLE_ONNX
                                    ) {
                                        preferences.ocrEngineMode = com.bubble.screentools.model.OcrEngineMode.ML_KIT
                                    }
                                }
                                Toast.makeText(
                                    this@LanguageManagerActivity,
                                    getString(R.string.toast_paddle_model_deleted_fmt, model.name),
                                    Toast.LENGTH_SHORT
                                ).show()
                                renderCurrentTab()
                            }
                            .setNegativeButton(getString(R.string.btn_cancel), null)
                            .show()
                    }
                })
                itemCard.addView(row)
                managerBox.addView(itemCard)
            }
        }
        managerCard.addView(managerBox)
        contentContainer.addView(managerCard)

        // 3. Built-in Downloadable Language Packs
        contentContainer.addView(TextView(this).apply {
            text = getString(R.string.paddle_packs_header)
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(8), 0, dp(8))
        })

        for (st in packStatuses) {
            val pack = st.pack
            val isBusy = busyCodes.contains("paddle_${pack.id}")
            val isActivePack = isPaddleActive && preferences.activePaddlePack == pack.id
            val packHasUpdate = updatablePaddleIds.contains(pack.id)
            val card = createCard()
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = if (isActivePack) "${pack.displayName}  ★" else pack.displayName
                textSize = 14.5f
                setTypeface(typeface, Typeface.BOLD)
            })
            val sub = when {
                isBusy -> getString(R.string.status_processing)
                st.installed -> {
                    val mb = String.format(Locale.US, "%.1f MB", st.sizeBytes / (1024.0 * 1024.0))
                    if (isActivePack) getString(R.string.paddle_pack_active_fmt, mb)
                    else getString(R.string.paddle_pack_installed_fmt, mb)
                }
                else -> "~${pack.approxMb} MB • ONNX"
            }
            col.addView(TextView(this).apply {
                text = sub
                textSize = 12f
                alpha = 0.74f
            })
            row.addView(col)

            if (st.installed) {
                if (packHasUpdate) {
                    row.addView(MaterialButton(this).apply {
                        text = if (isBusy) getString(R.string.btn_downloading) else getString(R.string.btn_update_model)
                        isEnabled = !isBusy
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(6) }
                        setOnClickListener {
                            busyCodes.add("paddle_${pack.id}")
                            renderCurrentTab()
                            lifecycleScope.launch {
                                val res = PaddleOnnxOcrManager.downloadPack(this@LanguageManagerActivity, pack.id)
                                busyCodes.remove("paddle_${pack.id}")
                                res.onSuccess {
                                    updatablePaddleIds = updatablePaddleIds - pack.id
                                    Toast.makeText(
                                        this@LanguageManagerActivity,
                                        getString(R.string.toast_paddle_pack_ok, pack.displayName),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }.onFailure { err ->
                                    Toast.makeText(
                                        this@LanguageManagerActivity,
                                        err.message ?: getString(R.string.toast_lang_download_failed),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                                renderCurrentTab()
                            }
                        }
                    })
                } else if (!isActivePack) {
                    row.addView(MaterialButton(this).apply {
                        text = getString(R.string.btn_use)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(6) }
                        setOnClickListener {
                            preferences.activePaddlePack = pack.id
                            if (anyDetInstalled) {
                                preferences.ocrEngineMode = com.bubble.screentools.model.OcrEngineMode.PADDLE_ONNX
                            }
                            renderCurrentTab()
                        }
                    })
                }
                row.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = getString(R.string.btn_delete)
                    setOnClickListener {
                        PaddleOnnxOcrManager.deletePack(this@LanguageManagerActivity, pack.id)
                        if (preferences.activePaddlePack == pack.id) {
                            val remaining = PaddleOnnxOcrManager.listInstalledPackIds(this@LanguageManagerActivity)
                            if (remaining.isEmpty()) {
                                if (preferences.ocrEngineMode == com.bubble.screentools.model.OcrEngineMode.PADDLE_ONNX) {
                                    preferences.ocrEngineMode = com.bubble.screentools.model.OcrEngineMode.ML_KIT
                                }
                            } else {
                                preferences.activePaddlePack = remaining.first()
                            }
                        }
                        renderCurrentTab()
                    }
                })
            } else {
                row.addView(MaterialButton(this).apply {
                    text = if (isBusy) getString(R.string.btn_downloading) else getString(R.string.btn_download)
                    isEnabled = !isBusy
                    setOnClickListener {
                        busyCodes.add("paddle_${pack.id}")
                        renderCurrentTab()
                        lifecycleScope.launch {
                            val res = PaddleOnnxOcrManager.downloadPack(this@LanguageManagerActivity, pack.id)
                            busyCodes.remove("paddle_${pack.id}")
                            res.onSuccess { id ->
                                preferences.activePaddlePack = id
                                preferences.ocrEngineMode = com.bubble.screentools.model.OcrEngineMode.PADDLE_ONNX
                                Toast.makeText(
                                    this@LanguageManagerActivity,
                                    getString(R.string.toast_paddle_pack_ok, pack.displayName),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }.onFailure { err ->
                                Toast.makeText(
                                    this@LanguageManagerActivity,
                                    err.message ?: getString(R.string.toast_lang_download_failed),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            renderCurrentTab()
                        }
                    }
                })
            }
            card.addView(row)
            contentContainer.addView(card)
        }
    }

    /**
     * Persistent v1.2.1 PaddleOCR Import Dialog (Point 4):
     * - User first chooses Detection (.onnx) or Recognition (.onnx + .txt) inside the dialog.
     * - Dialog NEVER closes prematurely when picking a type or picking files.
     * - Import button stays disabled until a type is chosen and ALL required file(s) are selected.
     */
    private fun showPaddleImportDialog() {
        pendingImportKind = null
        pendingImportOnnxUri = null
        pendingImportDictUri = null
        pendingImportOnnxName = ""
        pendingImportDictName = ""

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }

        root.addView(TextView(this).apply {
            text = getString(R.string.paddle_dialog_choose_type_label)
            textSize = 13.5f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        })

        val typeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val btnPickTypeDet = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.paddle_dialog_type_det_short)
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(4) }
        }
        val btnPickTypeRec = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.paddle_dialog_type_rec_short)
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp(4) }
        }
        typeRow.addView(btnPickTypeDet)
        typeRow.addView(btnPickTypeRec)
        root.addView(typeRow)

        val typeHintTv = TextView(this).apply {
            text = getString(R.string.paddle_dialog_choose_type_hint)
            textSize = 12f
            alpha = 0.78f
            setPadding(0, 0, 0, dp(8))
        }
        root.addView(typeHintTv)

        val fileSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val nameInput = EditText(this).apply {
            hint = getString(R.string.paddle_dialog_model_name_hint)
            setSingleLine(true)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        fileSection.addView(nameInput)

        val pairNoteTv = TextView(this).apply {
            text = getString(R.string.paddle_dialog_rec_pair_note)
            textSize = 11.5f
            alpha = 0.78f
            setPadding(0, dp(6), 0, dp(6))
        }
        fileSection.addView(pairNoteTv)

        val btnPickOnnx = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
            setOnClickListener { pickPaddleOnnxLauncher.launch(arrayOf("*/*")) }
        }
        val onnxStatusTv = TextView(this).apply {
            textSize = 11.5f
            alpha = 0.76f
            setPadding(dp(4), dp(2), 0, dp(6))
        }
        fileSection.addView(btnPickOnnx)
        fileSection.addView(onnxStatusTv)

        val btnPickDict = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.paddle_dialog_pick_dict_btn)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
            setOnClickListener { pickPaddleDictLauncher.launch(arrayOf("text/*", "*/*")) }
        }
        val dictStatusTv = TextView(this).apply {
            textSize = 11.5f
            alpha = 0.76f
            setPadding(dp(4), dp(2), 0, dp(4))
        }
        fileSection.addView(btnPickDict)
        fileSection.addView(dictStatusTv)

        val errorTv = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFFD93025.toInt())
            visibility = View.GONE
            setPadding(0, dp(6), 0, 0)
        }
        fileSection.addView(errorTv)
        root.addView(fileSection)

        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.dialog_import_paddle_title))
            .setView(root)
            .setPositiveButton(getString(R.string.btn_import_confirm), null)
            .setNegativeButton(getString(R.string.btn_cancel), null)
            .create()

        var importingNow = false

        fun refreshDialogUi() {
            val kind = pendingImportKind
            val detSelected = kind == PaddleOnnxOcrManager.ImportedModelKind.DETECTION
            val recSelected = kind == PaddleOnnxOcrManager.ImportedModelKind.RECOGNITION

            btnPickTypeDet.alpha = if (detSelected || kind == null) 1f else 0.55f
            btnPickTypeRec.alpha = if (recSelected || kind == null) 1f else 0.55f
            btnPickTypeDet.strokeWidth = dp(if (detSelected) 2 else 1)
            btnPickTypeRec.strokeWidth = dp(if (recSelected) 2 else 1)

            if (kind == null) {
                typeHintTv.visibility = View.VISIBLE
                fileSection.visibility = View.GONE
            } else {
                typeHintTv.visibility = View.GONE
                fileSection.visibility = View.VISIBLE
                btnPickOnnx.text = if (detSelected) {
                    getString(R.string.paddle_dialog_pick_det_btn)
                } else {
                    getString(R.string.paddle_dialog_pick_rec_btn)
                }
                pairNoteTv.visibility = if (recSelected) View.VISIBLE else View.GONE
                btnPickDict.visibility = if (recSelected) View.VISIBLE else View.GONE
                dictStatusTv.visibility = if (recSelected) View.VISIBLE else View.GONE

                onnxStatusTv.text = if (pendingImportOnnxUri != null) {
                    getString(R.string.paddle_dialog_file_selected_fmt, pendingImportOnnxName)
                } else {
                    getString(R.string.paddle_dialog_file_none)
                }
                dictStatusTv.text = if (pendingImportDictUri != null) {
                    getString(R.string.paddle_dialog_file_selected_fmt, pendingImportDictName)
                } else {
                    getString(R.string.paddle_dialog_file_none)
                }
            }

            val readyToImport = when (kind) {
                PaddleOnnxOcrManager.ImportedModelKind.DETECTION -> pendingImportOnnxUri != null
                PaddleOnnxOcrManager.ImportedModelKind.RECOGNITION ->
                    pendingImportOnnxUri != null && pendingImportDictUri != null
                null -> false
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = readyToImport && !importingNow
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.isEnabled = !importingNow
        }

        btnPickTypeDet.setOnClickListener {
            if (pendingImportKind != PaddleOnnxOcrManager.ImportedModelKind.DETECTION) {
                pendingImportKind = PaddleOnnxOcrManager.ImportedModelKind.DETECTION
                pendingImportOnnxUri = null
                pendingImportDictUri = null
                pendingImportOnnxName = ""
                pendingImportDictName = ""
                errorTv.visibility = View.GONE
            }
            refreshDialogUi()
        }
        btnPickTypeRec.setOnClickListener {
            if (pendingImportKind != PaddleOnnxOcrManager.ImportedModelKind.RECOGNITION) {
                pendingImportKind = PaddleOnnxOcrManager.ImportedModelKind.RECOGNITION
                pendingImportOnnxUri = null
                pendingImportDictUri = null
                pendingImportOnnxName = ""
                pendingImportDictName = ""
                errorTv.visibility = View.GONE
            }
            refreshDialogUi()
        }

        onImportDialogRefresh = {
            errorTv.visibility = View.GONE
            refreshDialogUi()
        }
        dialog.setOnDismissListener {
            onImportDialogRefresh = null
        }

        dialog.show()
        refreshDialogUi()

        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            val kind = pendingImportKind ?: return@setOnClickListener
            val onnxUri = pendingImportOnnxUri ?: return@setOnClickListener
            val dictUri = pendingImportDictUri
            val customName = nameInput.text?.toString()?.trim().orEmpty()

            importingNow = true
            errorTv.visibility = View.GONE
            refreshDialogUi()

            lifecycleScope.launch {
                val res = when (kind) {
                    PaddleOnnxOcrManager.ImportedModelKind.DETECTION ->
                        PaddleOnnxOcrManager.importDetectionModel(this@LanguageManagerActivity, customName, onnxUri)
                    PaddleOnnxOcrManager.ImportedModelKind.RECOGNITION ->
                        PaddleOnnxOcrManager.importRecognitionPack(
                            this@LanguageManagerActivity,
                            customName,
                            onnxUri,
                            dictUri!!
                        )
                }
                importingNow = false
                res.onSuccess { imported ->
                    when (imported.kind) {
                        PaddleOnnxOcrManager.ImportedModelKind.DETECTION -> {
                            preferences.activePaddleDetId = imported.id
                        }
                        PaddleOnnxOcrManager.ImportedModelKind.RECOGNITION -> {
                            preferences.activePaddlePack = imported.id
                            if (PaddleOnnxOcrManager.isDetectionModelInstalled(
                                    this@LanguageManagerActivity,
                                    preferences.activePaddleDetId
                                )
                            ) {
                                preferences.ocrEngineMode = com.bubble.screentools.model.OcrEngineMode.PADDLE_ONNX
                            }
                        }
                    }
                    Toast.makeText(
                        this@LanguageManagerActivity,
                        getString(R.string.toast_paddle_import_ok, imported.name),
                        Toast.LENGTH_LONG
                    ).show()
                    dialog.dismiss()
                    renderCurrentTab()
                }.onFailure { err ->
                    errorTv.text = err.message ?: "Import failed."
                    errorTv.visibility = View.VISIBLE
                    refreshDialogUi()
                }
            }
        }
    }

    private fun renderNeuralNmtModelsTab() {
        val statuses = com.bubble.screentools.translation.NeuralNmtOnnxManager.getPackStatuses(this)
        val installedIds = statuses.filter { it.installed }.map { it.pack.id }.toSet()
        val isNeuralActive = preferences.translationEngineMode == com.bubble.screentools.model.TranslationEngineMode.NEURAL_ONNX

        val headerCard = createCard()
        val headerBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        headerBox.addView(TextView(this).apply {
            text = getString(R.string.nmt_card_title)
            textSize = 15.5f
            setTypeface(typeface, Typeface.BOLD)
        })
        headerBox.addView(TextView(this).apply {
            text = getString(R.string.nmt_card_desc)
            textSize = 12.5f
            alpha = 0.78f
            setPadding(0, dp(4), 0, dp(10))
        })

        val swNeural = MaterialSwitch(this).apply {
            text = getString(R.string.switch_use_neural_nmt)
            isChecked = isNeuralActive
            setOnCheckedChangeListener { _, checked ->
                if (checked && installedIds.isEmpty()) {
                    isChecked = false
                    Toast.makeText(
                        this@LanguageManagerActivity,
                        getString(R.string.toast_nmt_need_pack),
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    preferences.translationEngineMode = if (checked) {
                        com.bubble.screentools.model.TranslationEngineMode.NEURAL_ONNX
                    } else {
                        com.bubble.screentools.model.TranslationEngineMode.ML_KIT
                    }
                    renderCurrentTab()
                }
            }
        }
        headerBox.addView(swNeural)
        headerCard.addView(headerBox)
        contentContainer.addView(headerCard)

        contentContainer.addView(TextView(this).apply {
            text = getString(R.string.nmt_packs_header)
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(8), 0, dp(8))
        })

        for (st in statuses) {
            val pack = st.pack
            val busyKey = "nmt_${pack.id}"
            val isBusy = busyCodes.contains(busyKey)
            val card = createCard()
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = if (st.installed && isNeuralActive) "${pack.displayName}  ★" else pack.displayName
                textSize = 14.5f
                setTypeface(typeface, Typeface.BOLD)
            })
            val sub = when {
                isBusy -> nmtProgressMap[busyKey] ?: getString(R.string.status_processing)
                st.installed -> {
                    val mb = String.format(Locale.US, "%.1f MB", st.sizeBytes / (1024.0 * 1024.0))
                    getString(R.string.nmt_pack_installed_fmt, mb)
                }
                else -> "~${pack.approxMb} MB • INT8 ONNX"
            }
            col.addView(TextView(this).apply {
                text = sub
                textSize = 12f
                alpha = 0.74f
            })
            row.addView(col)

            if (st.installed) {
                row.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = getString(R.string.btn_delete)
                    setOnClickListener {
                        com.bubble.screentools.translation.NeuralNmtOnnxManager.deletePack(this@LanguageManagerActivity, pack.id)
                        val remaining = com.bubble.screentools.translation.NeuralNmtOnnxManager.listInstalledPackIds(this@LanguageManagerActivity)
                        if (remaining.isEmpty() && preferences.translationEngineMode == com.bubble.screentools.model.TranslationEngineMode.NEURAL_ONNX) {
                            preferences.translationEngineMode = com.bubble.screentools.model.TranslationEngineMode.ML_KIT
                        }
                        renderCurrentTab()
                    }
                })
            } else {
                row.addView(MaterialButton(this).apply {
                    text = if (isBusy) getString(R.string.btn_downloading) else getString(R.string.btn_download)
                    isEnabled = !isBusy
                    setOnClickListener {
                        busyCodes.add(busyKey)
                        nmtProgressMap[busyKey] = getString(R.string.nmt_downloading_step_fmt, 1, 4)
                        renderCurrentTab()
                        lifecycleScope.launch {
                            val res = com.bubble.screentools.translation.NeuralNmtOnnxManager.downloadPack(
                                context = this@LanguageManagerActivity,
                                packId = pack.id
                            ) { step, total ->
                                nmtProgressMap[busyKey] = getString(R.string.nmt_downloading_step_fmt, step, total)
                                if (selectedTab == 3) renderCurrentTab()
                            }
                            busyCodes.remove(busyKey)
                            nmtProgressMap.remove(busyKey)
                            res.onSuccess {
                                preferences.translationEngineMode = com.bubble.screentools.model.TranslationEngineMode.NEURAL_ONNX
                                Toast.makeText(
                                    this@LanguageManagerActivity,
                                    getString(R.string.toast_nmt_pack_ok, pack.displayName),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }.onFailure { err ->
                                Toast.makeText(
                                    this@LanguageManagerActivity,
                                    err.message ?: getString(R.string.toast_lang_download_failed),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            renderCurrentTab()
                        }
                    }
                })
            }
            card.addView(row)
            contentContainer.addView(card)
        }
    }

    private fun renderOfflineReadinessCard() {
        val readiness = com.bubble.screentools.translation.OfflineReadinessChecker.evaluate(
            context = this,
            preferences = preferences,
            downloadedMlKitModels = downloadedMlKitModels
        )

        val card = createCard().apply {
            (layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = dp(12)
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(14)
            setPadding(pad, pad, pad, pad)
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val pairLabel = buildString {
            append(readiness.sourceLang.uppercase())
            if (readiness.isAutoSource) append(" (AUTO)")
            append(" -> ")
            append(readiness.targetLang.uppercase())
        }
        val tvTitle = TextView(this).apply {
            text = getString(R.string.offline_readiness_card_title_fmt, pairLabel)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val (badgeText, badgeBg, badgeFg) = when (readiness.state) {
            com.bubble.screentools.translation.OfflineReadinessChecker.OfflineReadinessState.OFFLINE_READY ->
                Triple(getString(R.string.offline_readiness_badge_ready), 0xFF1B5E20.toInt(), 0xFFFFFFFF.toInt())
            com.bubble.screentools.translation.OfflineReadinessChecker.OfflineReadinessState.MISSING_OCR ->
                Triple(getString(R.string.offline_readiness_badge_missing_ocr), 0xFFB45309.toInt(), 0xFFFFFFFF.toInt())
            com.bubble.screentools.translation.OfflineReadinessChecker.OfflineReadinessState.MISSING_TRANSLATION ->
                Triple(getString(R.string.offline_readiness_badge_missing_trans), 0xFFB45309.toInt(), 0xFFFFFFFF.toInt())
            com.bubble.screentools.translation.OfflineReadinessChecker.OfflineReadinessState.MISSING_BOTH ->
                Triple(getString(R.string.offline_readiness_badge_missing_both), 0xFFB91C1C.toInt(), 0xFFFFFFFF.toInt())
        }
        val tvBadge = TextView(this).apply {
            text = badgeText
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(badgeFg)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                setColor(badgeBg)
                cornerRadius = dp(99).toFloat()
            }
        }
        headerRow.addView(tvTitle)
        headerRow.addView(tvBadge)
        inner.addView(headerRow)

        val detailText = if (readiness.missingItems.isEmpty()) {
            getString(
                R.string.offline_readiness_detail_ready_fmt,
                readiness.ocrEngineLabel,
                readiness.translationEngineLabel
            )
        } else {
            getString(
                R.string.offline_readiness_detail_missing_fmt,
                readiness.missingItems.joinToString(", ")
            )
        }
        val tvDetail = TextView(this).apply {
            text = detailText
            textSize = 12.5f
            alpha = 0.85f
            setPadding(0, dp(6), 0, dp(10))
        }
        inner.addView(tvDetail)

        val tvResult = TextView(this).apply {
            textSize = 12.5f
            visibility = View.GONE
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(0x162196F3)
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }
        inner.addView(tvResult)

        val btnTest = MaterialButton(this).apply {
            text = getString(R.string.offline_readiness_test_btn)
            isAllCaps = false
            setOnClickListener {
                isEnabled = false
                text = getString(R.string.offline_readiness_testing)
                tvResult.visibility = View.GONE
                lifecycleScope.launch {
                    val result = com.bubble.screentools.translation.OfflineReadinessChecker.runOfflineSelfTest(
                        context = this@LanguageManagerActivity,
                        preferences = preferences,
                        translationManager = translationManager
                    )
                    isEnabled = true
                    text = getString(R.string.offline_readiness_test_btn)
                    tvResult.visibility = View.VISIBLE
                    tvResult.text = if (result.success) {
                        getString(
                            R.string.offline_readiness_test_pass_fmt,
                            result.sampleInput,
                            result.sampleOutput,
                            result.engineUsed,
                            result.latencyMs
                        )
                    } else {
                        getString(
                            R.string.offline_readiness_test_fail_fmt,
                            result.errorMessage ?: "Unknown error"
                        )
                    }
                }
            }
        }
        inner.addView(btnTest)
        card.addView(inner)
        contentContainer.addView(card)
    }

    private fun createCard(): MaterialCardView {
        return MaterialCardView(this).apply {
            radius = dp(16).toFloat()
            strokeWidth = dp(1)
            cardElevation = 0f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_INITIAL_TAB = "extra_initial_tab"
    }
}
