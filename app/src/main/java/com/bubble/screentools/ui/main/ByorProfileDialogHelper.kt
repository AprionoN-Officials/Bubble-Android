package com.bubble.screentools.ui.main

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.bubble.screentools.R
import com.bubble.screentools.data.BubblePreferences
import com.bubble.screentools.translation.byor.ByorPresetType
import com.bubble.screentools.translation.byor.ByorPresets
import com.bubble.screentools.translation.byor.ByorProfile
import com.bubble.screentools.translation.byor.ByorSecretStore
import com.bubble.screentools.translation.byor.ByorTranslationClient
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Simple-first BYOR Online Translation dialog (Issue #22).
 * - Quick starter template chips (Google Gemini, ChatGPT, DeepL, LibreTranslate, Custom).
 * - Auto-detects available models as soon as an API key is pasted for Gemini or ChatGPT/OpenAI-compatible.
 * - Uses {{model}} placeholder so changing Model Name always takes effect cleanly.
 */
object ByorProfileDialogHelper {

    fun showEditorDialog(
        context: Context,
        preferences: BubblePreferences,
        existing: ByorProfile?,
        onSaved: () -> Unit
    ) {
        val secretStore = ByorSecretStore(context)
        val density = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * density).toInt()

        val dialogScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        var modelFetchJob: Job? = null
        var detectedModels: List<String> = emptyList()
        var lastFetchedKeySignature = ""

        var selectedPreset = existing?.preset ?: ByorPresetType.GEMINI
        val initial = existing ?: ByorPresets.createTemplate(selectedPreset)
        var advancedExpanded = (selectedPreset == ByorPresetType.CUSTOM)
        var userEditedAdvanced = (existing != null && selectedPreset == ByorPresetType.CUSTOM)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(12f), dp(20f), dp(8f))
        }

        fun makeLabel(text: String): TextView = TextView(context).apply {
            this.text = text
            textSize = 12f
            alpha = 0.78f
            setPadding(0, dp(8f), 0, dp(2f))
        }

        // --- Quick Template Chips (Gemini, ChatGPT, DeepL, LibreTranslate, Custom) ---
        val chipScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
        }
        val chipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4f), 0, dp(6f))
        }
        chipScroll.addView(chipRow)
        val presetChipViews = LinkedHashMap<ByorPresetType, TextView>()

        val existingKey = existing?.let { secretStore.getApiKey(it.id) }.orEmpty()
        val etApiKey = EditText(context).apply {
            hint = if (existing != null && secretStore.hasApiKey(existing.id)) {
                context.getString(R.string.byor_hint_key_saved)
            } else {
                context.getString(R.string.byor_hint_key)
            }
            setText(existingKey)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        val tvModelLabel = makeLabel(context.getString(R.string.byor_label_model_name))
        val etModelName = EditText(context).apply {
            hint = context.getString(R.string.byor_hint_model_name)
            setText(initial.modelName)
            isSingleLine = true
        }

        val btnDetectOrPickModel = TextView(context).apply {
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(0xFF1976D2.toInt())
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = GradientDrawable().apply {
                setColor(0x181976D2)
                cornerRadius = dp(10f).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4f)
            }
        }

        // --- Advanced Section (Collapsible) ---
        val advancedContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (advancedExpanded) View.VISIBLE else View.GONE
        }

        val etName = EditText(context).apply {
            hint = context.getString(R.string.byor_hint_name)
            setText(initial.name)
            isSingleLine = true
        }
        val etUrl = EditText(context).apply {
            hint = "https://api.openai.com/v1/chat/completions"
            setText(initial.endpointUrl)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val etHeaders = EditText(context).apply {
            hint = """{"Authorization":"Bearer {{api_key}}","Content-Type":"application/json"}"""
            setText(initial.headersJson)
            minLines = 2
            maxLines = 4
        }
        val etBody = EditText(context).apply {
            hint = """{"text":"{{text}}","source":"{{source_lang}}","target":"{{target_lang}}"}"""
            setText(initial.bodyTemplate)
            minLines = 3
            maxLines = 5
        }
        val etJsonPath = EditText(context).apply {
            hint = "choices[0].message.content"
            setText(initial.responseJsonPath)
            isSingleLine = true
        }
        val cbLocalHttp = CheckBox(context).apply {
            text = context.getString(R.string.byor_allow_local_http)
            isChecked = initial.allowCleartextLocal
        }

        advancedContainer.addView(makeLabel(context.getString(R.string.byor_label_name)))
        advancedContainer.addView(etName)
        advancedContainer.addView(makeLabel(context.getString(R.string.byor_label_url)))
        advancedContainer.addView(etUrl)
        advancedContainer.addView(makeLabel(context.getString(R.string.byor_label_headers)))
        advancedContainer.addView(etHeaders)
        advancedContainer.addView(makeLabel(context.getString(R.string.byor_label_body)))
        advancedContainer.addView(etBody)
        advancedContainer.addView(makeLabel(context.getString(R.string.byor_label_json_path)))
        advancedContainer.addView(etJsonPath)
        advancedContainer.addView(cbLocalHttp)

        val btnToggleAdvanced = TextView(context).apply {
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(0xFF64748B.toInt())
            setPadding(0, dp(12f), 0, dp(6f))
        }

        val tvTestStatus = TextView(context).apply {
            textSize = 12f
            visibility = View.GONE
            setPadding(0, dp(8f), 0, dp(4f))
        }

        fun supportsModelDiscovery(): Boolean =
            selectedPreset == ByorPresetType.GEMINI || selectedPreset == ByorPresetType.OPENAI_COMPATIBLE

        fun updateChipStyles() {
            for ((preset, tv) in presetChipViews) {
                val active = (preset == selectedPreset)
                tv.setTextColor(if (active) Color.WHITE else 0xFF334155.toInt())
                tv.background = GradientDrawable().apply {
                    setColor(if (active) 0xFF1976D2.toInt() else 0x1464748B)
                    cornerRadius = dp(10f).toFloat()
                }
            }
        }

        fun updateModelPickerLabel(isLoading: Boolean = false, errorMsg: String? = null) {
            if (!supportsModelDiscovery()) {
                btnDetectOrPickModel.visibility = View.GONE
                return
            }
            btnDetectOrPickModel.visibility = View.VISIBLE
            btnDetectOrPickModel.text = when {
                isLoading -> context.getString(R.string.byor_models_detecting)
                detectedModels.isNotEmpty() -> context.getString(R.string.byor_models_pick_fmt, detectedModels.size)
                !errorMsg.isNullOrBlank() -> context.getString(R.string.byor_models_retry_fmt, errorMsg.take(42))
                else -> context.getString(R.string.byor_models_detect_btn)
            }
        }

        fun showDetectedModelPicker() {
            if (detectedModels.isEmpty()) return
            val items = detectedModels.toTypedArray()
            val currentIdx = detectedModels.indexOfFirst { it.equals(etModelName.text.toString().trim(), ignoreCase = true) }
            MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.byor_models_picker_title_fmt, selectedPreset.displayName))
                .setSingleChoiceItems(items, currentIdx) { pickerDialog, which ->
                    val chosen = detectedModels[which]
                    etModelName.setText(chosen)
                    if (!userEditedAdvanced) {
                        val prefix = if (selectedPreset == ByorPresetType.GEMINI) "Gemini" else "ChatGPT"
                        etName.setText("$prefix ($chosen)")
                    }
                    pickerDialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        fun triggerModelFetch(autoOpenPicker: Boolean, debounceMs: Long) {
            if (!supportsModelDiscovery()) return
            val key = etApiKey.text.toString().trim()
            if (selectedPreset == ByorPresetType.GEMINI && key.length < 16) return
            if (selectedPreset == ByorPresetType.OPENAI_COMPATIBLE && key.isBlank() && !cbLocalHttp.isChecked) return

            val sig = "${selectedPreset.name}|${etUrl.text.toString().trim()}|$key"
            if (!autoOpenPicker && sig == lastFetchedKeySignature && detectedModels.isNotEmpty()) return

            modelFetchJob?.cancel()
            modelFetchJob = dialogScope.launch {
                if (debounceMs > 0L) delay(debounceMs)
                updateModelPickerLabel(isLoading = true)
                val res = ByorTranslationClient.fetchAvailableModels(
                    preset = selectedPreset,
                    endpointUrl = etUrl.text.toString().trim(),
                    apiKey = key,
                    allowCleartextLocal = cbLocalHttp.isChecked
                )
                if (res.success && res.models.isNotEmpty()) {
                    detectedModels = res.models
                    lastFetchedKeySignature = sig
                    updateModelPickerLabel()
                    val typed = etModelName.text.toString().trim()
                    if (typed.isBlank() || (existing == null && typed !in detectedModels)) {
                        etModelName.setText(detectedModels.first())
                    }
                    if (autoOpenPicker) {
                        showDetectedModelPicker()
                    }
                } else {
                    detectedModels = emptyList()
                    updateModelPickerLabel(errorMsg = res.errorMessage)
                }
            }
        }

        fun updatePresetUi() {
            val needsModel = supportsModelDiscovery()
            tvModelLabel.visibility = if (needsModel) View.VISIBLE else View.GONE
            etModelName.visibility = if (needsModel) View.VISIBLE else View.GONE
            advancedContainer.visibility = if (advancedExpanded) View.VISIBLE else View.GONE
            btnToggleAdvanced.text = if (advancedExpanded) {
                context.getString(R.string.byor_advanced_hide)
            } else {
                context.getString(R.string.byor_advanced_show)
            }
            updateChipStyles()
            updateModelPickerLabel()
        }

        // Populate quick template chips
        for (preset in ByorPresetType.entries) {
            val shortLabel = when (preset) {
                ByorPresetType.GEMINI -> "Gemini"
                ByorPresetType.OPENAI_COMPATIBLE -> "ChatGPT"
                ByorPresetType.DEEPL -> "DeepL"
                ByorPresetType.LIBRETRANSLATE -> "LibreTranslate"
                ByorPresetType.CUSTOM -> "Custom"
            }
            val chip = TextView(context).apply {
                text = shortLabel
                textSize = 12.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(8f)
                }
                setOnClickListener {
                    if (selectedPreset == preset) return@setOnClickListener
                    selectedPreset = preset
                    detectedModels = emptyList()
                    lastFetchedKeySignature = ""
                    val tpl = ByorPresets.createTemplate(selectedPreset)
                    etModelName.setText(tpl.modelName)
                    etName.setText(tpl.name)
                    etUrl.setText(tpl.endpointUrl)
                    etHeaders.setText(tpl.headersJson)
                    etBody.setText(tpl.bodyTemplate)
                    etJsonPath.setText(tpl.responseJsonPath)
                    cbLocalHttp.isChecked = tpl.allowCleartextLocal
                    advancedExpanded = (selectedPreset == ByorPresetType.CUSTOM)
                    userEditedAdvanced = (selectedPreset == ByorPresetType.CUSTOM)
                    updatePresetUi()
                    triggerModelFetch(autoOpenPicker = false, debounceMs = 250L)
                }
            }
            presetChipViews[preset] = chip
            chipRow.addView(chip)
        }

        btnDetectOrPickModel.setOnClickListener {
            if (detectedModels.isNotEmpty()) {
                showDetectedModelPicker()
            } else {
                triggerModelFetch(autoOpenPicker = true, debounceMs = 0L)
            }
        }

        etApiKey.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val len = s?.toString()?.trim()?.length ?: 0
                if (len >= 16) {
                    triggerModelFetch(autoOpenPicker = false, debounceMs = 650L)
                }
            }
        })

        btnToggleAdvanced.setOnClickListener {
            advancedExpanded = !advancedExpanded
            if (advancedExpanded) userEditedAdvanced = true
            updatePresetUi()
        }

        root.addView(makeLabel(context.getString(R.string.byor_pick_preset_title)))
        root.addView(chipScroll)
        root.addView(makeLabel(context.getString(R.string.byor_label_api_key)))
        root.addView(etApiKey)
        root.addView(tvModelLabel)
        root.addView(etModelName)
        root.addView(btnDetectOrPickModel)
        root.addView(btnToggleAdvanced)
        root.addView(advancedContainer)
        root.addView(tvTestStatus)
        updatePresetUi()

        if (existingKey.length >= 16 && supportsModelDiscovery()) {
            triggerModelFetch(autoOpenPicker = false, debounceMs = 300L)
        }

        val scroll = ScrollView(context).apply { addView(root) }

        fun buildCandidate(): ByorProfile {
            val model = etModelName.text.toString().trim()
            if (!userEditedAdvanced && selectedPreset != ByorPresetType.CUSTOM) {
                val generated = ByorPresets.createTemplate(selectedPreset, modelOverride = model)
                return generated.copy(id = existing?.id ?: generated.id)
            }
            // Even when Advanced was expanded, keep endpointUrl/bodyTemplate aligned with typed modelName
            val rawUrl = etUrl.text.toString().trim()
            val rawBody = etBody.text.toString().trim()
            val syncedUrl = if (selectedPreset == ByorPresetType.GEMINI && model.isNotBlank() && !rawUrl.contains("{{model}}")) {
                rawUrl.replace(Regex("/models/[^:/?]+:generateContent"), "/models/{{model}}:generateContent")
            } else {
                rawUrl
            }
            val syncedBody = if (selectedPreset == ByorPresetType.OPENAI_COMPATIBLE && model.isNotBlank() && !rawBody.contains("{{model}}")) {
                rawBody.replace(Regex("\"model\"\\s*:\\s*\"[^\"]+\""), "\"model\":\"{{model}}\"")
            } else {
                rawBody
            }
            val fallbackName = if (model.isNotBlank() && selectedPreset == ByorPresetType.GEMINI) {
                "Gemini ($model)"
            } else if (model.isNotBlank() && selectedPreset == ByorPresetType.OPENAI_COMPATIBLE) {
                "ChatGPT ($model)"
            } else {
                selectedPreset.displayName
            }
            return ByorProfile(
                id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                name = etName.text.toString().trim().ifBlank { fallbackName },
                preset = selectedPreset,
                modelName = model,
                endpointUrl = syncedUrl,
                method = "POST",
                headersJson = etHeaders.text.toString().trim().ifBlank { "{}" },
                bodyTemplate = syncedBody,
                responseJsonPath = etJsonPath.text.toString().trim(),
                allowCleartextLocal = cbLocalHttp.isChecked
            )
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(
                if (existing == null) context.getString(R.string.byor_add_profile)
                else context.getString(R.string.byor_edit_profile)
            )
            .setView(scroll)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(context.getString(R.string.byor_test_connection), null)
            .setPositiveButton(context.getString(R.string.byor_save_profile), null)
            .create()

        dialog.setOnDismissListener { dialogScope.cancel() }

        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener { btn ->
                val candidate = buildCandidate()
                val validation = ByorTranslationClient.validateEndpointUrl(candidate.endpointUrl, candidate.allowCleartextLocal)
                if (!validation.valid) {
                    tvTestStatus.visibility = View.VISIBLE
                    tvTestStatus.text = validation.reason
                    return@setOnClickListener
                }
                btn.isEnabled = false
                tvTestStatus.visibility = View.VISIBLE
                tvTestStatus.text = context.getString(R.string.byor_testing_connection)
                dialogScope.launch {
                    val res = ByorTranslationClient.testConnection(
                        profile = candidate,
                        apiKey = etApiKey.text.toString().trim(),
                        sourceLang = "en",
                        targetLang = preferences.targetLanguageCode.ifBlank { "id" }
                    )
                    btn.isEnabled = true
                    tvTestStatus.text = if (res.success) {
                        context.getString(
                            R.string.byor_test_pass_fmt,
                            res.translatedTexts.firstOrNull().orEmpty(),
                            res.latencyMs
                        )
                    } else {
                        context.getString(
                            R.string.byor_test_fail_fmt,
                            res.errorMessage ?: "Unknown error"
                        )
                    }
                }
            }

            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val candidate = buildCandidate()
                val validation = ByorTranslationClient.validateEndpointUrl(candidate.endpointUrl, candidate.allowCleartextLocal)
                if (!validation.valid) {
                    Toast.makeText(context, validation.reason ?: "Invalid URL", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val list = preferences.getByorProfiles().toMutableList()
                val idx = list.indexOfFirst { it.id == candidate.id }
                if (idx >= 0) {
                    list[idx] = candidate
                } else {
                    list.add(candidate)
                }
                preferences.saveByorProfiles(list)
                preferences.activeByorProfileId = candidate.id
                secretStore.saveApiKey(candidate.id, etApiKey.text.toString().trim())
                dialog.dismiss()
                onSaved()
            }
        }
        dialog.show()
    }
}
