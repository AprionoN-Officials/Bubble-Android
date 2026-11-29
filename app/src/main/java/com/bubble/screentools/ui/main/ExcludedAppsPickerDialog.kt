package com.bubble.screentools.ui.main

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.LifecycleCoroutineScope
import com.bubble.screentools.R
import com.bubble.screentools.data.BubblePreferences
import com.bubble.screentools.theme.ThemePaletteGenerator
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Searchable Installed Apps Picker for Safe Mode Exclusions (Update-08b).
 * - Uses only ACTION_MAIN + CATEGORY_LAUNCHER <queries> (no sensitive QUERY_ALL_PACKAGES permission).
 * - Loads icons & labels asynchronously on Dispatchers.IO.
 * - Sorts excluded apps to the top and keeps a secondary "Add Manual" fallback for non-launcher packages.
 */
object ExcludedAppsPickerDialog {

    private data class AppEntry(
        val packageName: String,
        val label: String,
        val icon: Drawable?,
        val isInstalled: Boolean
    )

    fun show(
        context: Context,
        lifecycleScope: LifecycleCoroutineScope,
        preferences: BubblePreferences,
        palette: ThemePaletteGenerator.BubblePalette,
        onChanged: () -> Unit,
        onRequestManualAdd: () -> Unit
    ) {
        val dp = { v: Float -> UiKit.dp(context, v) }
        val excludedSet = preferences.excludedPackages.toMutableSet()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(16f)
            setPadding(pad, dp(10f), pad, dp(4f))
        }

        val countSummary = TextView(context).apply {
            textSize = 12f
            setTextColor(palette.onSurfaceVariant)
            setPadding(0, 0, 0, dp(8f))
            text = context.getString(R.string.excluded_picker_count_fmt, excludedSet.size)
        }
        root.addView(countSummary)

        val searchInput = EditText(context).apply {
            hint = context.getString(R.string.hint_search_installed_apps)
            textSize = 14f
            setSingleLine(true)
            setTextColor(palette.onSurface)
            setHintTextColor(palette.onSurfaceVariant)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14f).toFloat()
                setColor(palette.surfaceContainerHigh)
                setStroke(dp(1f), palette.outlineVariant)
            }
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10f) }
        }
        root.addView(searchInput)

        val loadingBar = ProgressBar(context).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(24f)
                bottomMargin = dp(24f)
            }
        }
        root.addView(loadingBar)

        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(context).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(340f)
            )
            addView(listContainer)
        }
        root.addView(scroll)

        var allEntries: List<AppEntry> = emptyList()

        fun renderFilteredList(queryRaw: String) {
            val query = queryRaw.trim().lowercase()
            listContainer.removeAllViews()

            val filtered = allEntries
                .filter { entry ->
                    query.isEmpty() ||
                        entry.label.lowercase().contains(query) ||
                        entry.packageName.lowercase().contains(query)
                }
                .sortedWith(
                    compareByDescending<AppEntry> { it.packageName in excludedSet }
                        .thenByDescending { it.isInstalled }
                        .thenBy { it.label.lowercase() }
                )

            if (filtered.isEmpty()) {
                listContainer.addView(TextView(context).apply {
                    text = context.getString(R.string.excluded_picker_no_match)
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextColor(palette.onSurfaceVariant)
                    setPadding(dp(12f), dp(24f), dp(12f), dp(24f))
                })
                return
            }

            val iconSize = dp(36f)
            for ((index, entry) in filtered.withIndex()) {
                if (index > 0) {
                    listContainer.addView(View(context).apply {
                        setBackgroundColor(palette.outlineVariant)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(0.8f).coerceAtLeast(1)
                        )
                    })
                }
                val isChecked = entry.packageName in excludedSet
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
                    isClickable = true
                    isFocusable = true
                }

                val iconView = ImageView(context).apply {
                    if (entry.icon != null) {
                        setImageDrawable(entry.icon)
                    } else {
                        setImageResource(R.drawable.ic_bubble_logo)
                        alpha = 0.55f
                    }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
                        marginEnd = dp(12f)
                    }
                }
                row.addView(iconView)

                val textCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                textCol.addView(TextView(context).apply {
                    text = entry.label
                    textSize = 13.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(palette.onSurface)
                    maxLines = 1
                })
                textCol.addView(TextView(context).apply {
                    text = if (entry.isInstalled) {
                        entry.packageName
                    } else {
                        "${entry.packageName} • ${context.getString(R.string.excluded_picker_not_installed)}"
                    }
                    textSize = 11.5f
                    setTextColor(palette.onSurfaceVariant)
                    maxLines = 1
                })
                row.addView(textCol)

                val checkBox = CheckBox(context).apply {
                    this.isChecked = isChecked
                    isClickable = false
                    isFocusable = false
                }
                row.addView(checkBox)

                row.setOnClickListener {
                    val nowExcluded = entry.packageName !in excludedSet
                    if (nowExcluded) {
                        excludedSet.add(entry.packageName)
                        preferences.addExcludedPackage(entry.packageName)
                    } else {
                        excludedSet.remove(entry.packageName)
                        preferences.removeExcludedPackage(entry.packageName)
                    }
                    checkBox.isChecked = nowExcluded
                    countSummary.text = context.getString(R.string.excluded_picker_count_fmt, excludedSet.size)
                    onChanged()
                }
                listContainer.addView(row)
            }
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (allEntries.isNotEmpty()) {
                    renderFilteredList(s?.toString().orEmpty())
                }
            }
        })

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.dialog_excluded_title))
            .setView(root)
            .setNeutralButton(context.getString(R.string.btn_add_manual_pkg)) { _, _ ->
                onRequestManualAdd()
            }
            .setPositiveButton(context.getString(R.string.overlay_done), null)
            .show()

        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                loadAppEntries(context, excludedSet)
            }
            if (!dialog.isShowing) return@launch
            allEntries = loaded
            loadingBar.visibility = View.GONE
            scroll.visibility = View.VISIBLE
            renderFilteredList(searchInput.text?.toString().orEmpty())
        }
    }

    private fun loadAppEntries(context: Context, excludedPackages: Set<String>): List<AppEntry> {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching { pm.queryIntentActivities(launcherIntent, 0) }.getOrDefault(emptyList())

        val map = LinkedHashMap<String, AppEntry>(resolved.size + excludedPackages.size)
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == selfPkg || pkg in map) continue
            val label = runCatching { ri.loadLabel(pm)?.toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
            val icon = runCatching { ri.loadIcon(pm) }.getOrNull()
            map[pkg] = AppEntry(packageName = pkg, label = label, icon = icon, isInstalled = true)
        }

        // Ensure all currently excluded packages (including defaults or manually added non-launcher pkgs) remain visible
        for (pkg in excludedPackages) {
            if (pkg in map) continue
            val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
            if (appInfo != null) {
                val label = runCatching { pm.getApplicationLabel(appInfo)?.toString() }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: pkg
                val icon = runCatching { pm.getApplicationIcon(appInfo) }.getOrNull()
                map[pkg] = AppEntry(packageName = pkg, label = label, icon = icon, isInstalled = true)
            } else {
                map[pkg] = AppEntry(packageName = pkg, label = pkg, icon = null, isInstalled = false)
            }
        }
        return map.values.toList()
    }
}
