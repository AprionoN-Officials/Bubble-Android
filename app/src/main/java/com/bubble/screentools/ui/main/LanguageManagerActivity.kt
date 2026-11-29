package com.bubble.screentools.ui.main

import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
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
import com.bubble.screentools.ocr.TesseractOcrManager
import com.bubble.screentools.translation.LanguageDetectionManager
import com.bubble.screentools.translation.SupportedLanguages
import com.bubble.screentools.translation.TranslationManager
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Bilingual (EN/ID) Material 3 Manager for Offline ML Kit Translation Models
 * and Custom Tesseract 5 OCR `.traineddata` Import & Quick Download.
 */
class LanguageManagerActivity : AppCompatActivity() {

    private lateinit var preferences: BubblePreferences
    private lateinit var translationManager: TranslationManager
    private lateinit var contentContainer: LinearLayout
    private lateinit var tabLayout: TabLayout

    private var downloadedMlKitModels: Set<String> = emptySet()
    private var busyCodes: MutableSet<String> = mutableSetOf()
    private var nmtProgressMap: MutableMap<String, String> = mutableMapOf()
    private var searchQuery: String = ""
    private var selectedTab: Int = 0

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

    private val importPaddleDetLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            Toast.makeText(this@LanguageManagerActivity, getString(R.string.toast_importing_ocr), Toast.LENGTH_SHORT).show()
            val res = com.bubble.screentools.ocr.PaddleOnnxOcrManager.importCustomModelFile(
                this@LanguageManagerActivity, uri, isDetection = true
            )
            res.onSuccess { name ->
                Toast.makeText(this@LanguageManagerActivity, getString(R.string.toast_paddle_import_ok, name), Toast.LENGTH_LONG).show()
                renderCurrentTab()
            }.onFailure { err ->
                Toast.makeText(this@LanguageManagerActivity, err.message ?: "Import failed.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val importPaddleRecOrDictLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            Toast.makeText(this@LanguageManagerActivity, getString(R.string.toast_importing_ocr), Toast.LENGTH_SHORT).show()
            val res = com.bubble.screentools.ocr.PaddleOnnxOcrManager.importCustomModelFile(
                this@LanguageManagerActivity, uri, isDetection = false
            )
            res.onSuccess { name ->
                if (com.bubble.screentools.ocr.PaddleOnnxOcrManager.isReadyForPack(
                        this@LanguageManagerActivity,
                        com.bubble.screentools.ocr.PaddleOnnxOcrManager.CUSTOM_PACK_ID
                    )
                ) {
                    preferences.activePaddlePack = com.bubble.screentools.ocr.PaddleOnnxOcrManager.CUSTOM_PACK_ID
                    preferences.ocrEngineMode = com.bubble.screentools.model.OcrEngineMode.PADDLE_ONNX
                }
                Toast.makeText(this@LanguageManagerActivity, getString(R.string.toast_paddle_import_ok, name), Toast.LENGTH_LONG).show()
                renderCurrentTab()
            }.onFailure { err ->
                Toast.makeText(this@LanguageManagerActivity, err.message ?: "Import failed.", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        preferences = BubblePreferences(this)
        com.bubble.screentools.theme.ThemeManager.applyToActivityBeforeContent(this, preferences)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        com.bubble.screentools.util.CompatibilityHelper.applySystemBarAppearance(window, this)

        translationManager = TranslationManager(LanguageDetectionManager())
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
        val detInstalled = com.bubble.screentools.ocr.PaddleOnnxOcrManager.isDetectionModelInstalled(this)
        val detSizeMb = if (detInstalled) {
            String.format(Locale.US, "%.1f MB", com.bubble.screentools.ocr.PaddleOnnxOcrManager.getDetModelFile(this).length() / (1024.0 * 1024.0))
        } else "—"
        val packStatuses = com.bubble.screentools.ocr.PaddleOnnxOcrManager.listAllPackStatuses(this)
        val installedPacks = com.bubble.screentools.ocr.PaddleOnnxOcrManager.listInstalledPackIds(this)
        val isPaddleActive = preferences.ocrEngineMode == com.bubble.screentools.model.OcrEngineMode.PADDLE_ONNX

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
                if (checked && (!detInstalled || installedPacks.isEmpty())) {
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
                        com.bubble.screentools.model.OcrEngineMode.PADDLE_ONNX
                    } else {
                        com.bubble.screentools.model.OcrEngineMode.ML_KIT
                    }
                    renderCurrentTab()
                }
            }
        }
        headerBox.addView(swPaddle)

        val detStatus = if (detInstalled) {
            getString(R.string.paddle_det_installed_fmt, detSizeMb)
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
        detRow.addView(MaterialButton(this).apply {
            text = when {
                detBusy -> getString(R.string.btn_downloading)
                detInstalled -> getString(R.string.btn_installed)
                else -> getString(R.string.btn_download_det)
            }
            isEnabled = !detInstalled && !detBusy
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                busyCodes.add("paddle_det")
                renderCurrentTab()
                lifecycleScope.launch {
                    val res = com.bubble.screentools.ocr.PaddleOnnxOcrManager.downloadDetectionModel(this@LanguageManagerActivity)
                    busyCodes.remove("paddle_det")
                    res.onSuccess {
                        Toast.makeText(this@LanguageManagerActivity, getString(R.string.toast_paddle_det_ok), Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(this@LanguageManagerActivity, err.message ?: getString(R.string.toast_lang_download_failed), Toast.LENGTH_LONG).show()
                    }
                    renderCurrentTab()
                }
            }
        })
        detRow.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.btn_import_custom_onnx)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp(6) }
            setOnClickListener {
                AlertDialog.Builder(this@LanguageManagerActivity)
                    .setTitle(getString(R.string.dialog_import_paddle_title))
                    .setItems(
                        arrayOf(
                            getString(R.string.dialog_import_paddle_det),
                            getString(R.string.dialog_import_paddle_rec_dict)
                        )
                    ) { _, which ->
                        if (which == 0) {
                            importPaddleDetLauncher.launch(arrayOf("*/*"))
                        } else {
                            importPaddleRecOrDictLauncher.launch(arrayOf("*/*"))
                        }
                    }
                    .show()
            }
        })
        headerBox.addView(detRow)
        headerCard.addView(headerBox)
        contentContainer.addView(headerCard)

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
                if (!isActivePack) {
                    row.addView(MaterialButton(this).apply {
                        text = getString(R.string.btn_use)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(6) }
                        setOnClickListener {
                            preferences.activePaddlePack = pack.id
                            if (detInstalled) {
                                preferences.ocrEngineMode = com.bubble.screentools.model.OcrEngineMode.PADDLE_ONNX
                            }
                            renderCurrentTab()
                        }
                    })
                }
                row.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = getString(R.string.btn_delete)
                    setOnClickListener {
                        com.bubble.screentools.ocr.PaddleOnnxOcrManager.deletePack(this@LanguageManagerActivity, pack.id)
                        if (preferences.activePaddlePack == pack.id) {
                            val remaining = com.bubble.screentools.ocr.PaddleOnnxOcrManager.listInstalledPackIds(this@LanguageManagerActivity)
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
                            val res = com.bubble.screentools.ocr.PaddleOnnxOcrManager.downloadPack(this@LanguageManagerActivity, pack.id)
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
