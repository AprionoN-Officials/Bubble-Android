package com.bubble.screentools.lens

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsService
import com.bubble.screentools.data.BubblePreferences
import com.bubble.screentools.theme.ThemeManager

/**
 * Smart browser resolver & launcher for Visual Search, Text Search, and detected links.
 * Prioritizes extension/privacy/DNS-capable browsers installed on the device
 * (Firefox, Brave, Cromite, Kiwi, Vivaldi, Edge, etc.) via Android Custom Tabs so pages
 * load cleanly with the user's extensions & Private DNS while returning seamlessly to the
 * previous app when closed.
 */
object BrowserIntegrationHelper {

    const val MODE_AUTO_PRIVACY = "auto_privacy"
    const val MODE_SYSTEM_DEFAULT = "system_default"
    const val MODE_BUBBLE_WEBVIEW = "bubble_webview"

    data class InstalledBrowser(
        val packageName: String,
        val label: String,
        val supportsCustomTabs: Boolean,
        val isPrivacyPreferred: Boolean
    )

    private val PREFERRED_ORDER = listOf(
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "org.mozilla.fenix",
        "io.github.forkmaintainers.iceraven",
        "org.mozilla.fennec_fdroid",
        "com.brave.browser",
        "com.brave.browser_beta",
        "com.brave.browser_nightly",
        "org.cromite.cromite",
        "com.kiwibrowser.browser",
        "com.vivaldi.browser",
        "com.microsoft.emmx",
        "com.opera.browser",
        "com.android.chrome"
    )

    private val PRIVACY_PRIORITY_SET = setOf(
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "org.mozilla.fenix",
        "io.github.forkmaintainers.iceraven",
        "org.mozilla.fennec_fdroid",
        "com.brave.browser",
        "com.brave.browser_beta",
        "com.brave.browser_nightly",
        "org.cromite.cromite",
        "com.kiwibrowser.browser"
    )

    fun getInstalledBrowsers(context: Context): List<InstalledBrowser> {
        val pm = context.packageManager
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(probe, PackageManager.MATCH_ALL)
        }

        val customTabPackages = queryCustomTabPackages(pm)
        val seen = HashSet<String>()
        val list = mutableListOf<InstalledBrowser>()

        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == context.packageName || !seen.add(pkg)) continue
            val label = runCatching { ri.loadLabel(pm).toString().trim() }.getOrDefault(pkg)
            if (label.isBlank()) continue
            list.add(
                InstalledBrowser(
                    packageName = pkg,
                    label = label,
                    supportsCustomTabs = customTabPackages.contains(pkg),
                    isPrivacyPreferred = PRIVACY_PRIORITY_SET.contains(pkg)
                )
            )
        }

        return list.sortedWith(
            compareBy<InstalledBrowser>(
                {
                    val idx = PREFERRED_ORDER.indexOf(it.packageName)
                    if (idx >= 0) idx else Int.MAX_VALUE
                },
                { !it.supportsCustomTabs },
                { it.label.lowercase() }
            )
        )
    }

    fun resolvePreferredBrowser(
        context: Context,
        preferredMode: String
    ): InstalledBrowser? {
        if (preferredMode == MODE_BUBBLE_WEBVIEW) return null
        val browsers = getInstalledBrowsers(context)
        if (browsers.isEmpty()) return null

        if (preferredMode != MODE_AUTO_PRIVACY && preferredMode != MODE_SYSTEM_DEFAULT) {
            browsers.firstOrNull { it.packageName == preferredMode }?.let { return it }
        }

        if (preferredMode == MODE_SYSTEM_DEFAULT) {
            val defaultPkg = getDefaultBrowserPackage(context)
            if (!defaultPkg.isNullOrBlank()) {
                browsers.firstOrNull { it.packageName == defaultPkg }?.let { return it }
            }
            return browsers.firstOrNull()
        }

        // MODE_AUTO_PRIVACY: prefer Firefox -> Brave -> Cromite/Kiwi -> default Custom Tabs browser
        for (pkg in PREFERRED_ORDER) {
            val found = browsers.firstOrNull { it.packageName == pkg }
            if (found != null) return found
        }
        return browsers.firstOrNull { it.supportsCustomTabs } ?: browsers.firstOrNull()
    }

    fun shouldUseBubbleWebView(preferences: BubblePreferences): Boolean {
        return preferences.preferredSearchBrowser == MODE_BUBBLE_WEBVIEW
    }

    /**
     * Opens a URL using Custom Tabs in the resolved preferred browser (e.g. Firefox or Brave)
     * so user extensions & Private DNS apply cleanly. Falls back to standard browser ACTION_VIEW.
     */
    fun openUrl(
        context: Context,
        url: String,
        preferences: BubblePreferences
    ): Pair<Boolean, String?> {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false to null
        val target = resolvePreferredBrowser(context, preferences.preferredSearchBrowser)

        val toolbarColor = runCatching {
            ThemeManager.resolvePalette(context, preferences.themeConfig).surfaceContainer
        }.getOrNull()

        if (target != null && target.supportsCustomTabs) {
            val builder = CustomTabsIntent.Builder().apply {
                setShowTitle(true)
                setShareState(CustomTabsIntent.SHARE_STATE_ON)
                if (toolbarColor != null) {
                    setDefaultColorSchemeParams(
                        CustomTabColorSchemeParams.Builder()
                            .setToolbarColor(toolbarColor)
                            .build()
                    )
                }
            }
            val customTabsIntent = builder.build()
            customTabsIntent.intent.setPackage(target.packageName)
            customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val ok = runCatching {
                customTabsIntent.launchUrl(context, uri)
                true
            }.getOrDefault(false)
            if (ok) return true to target.label
        }

        val viewIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (target != null) setPackage(target.packageName)
        }
        val openedSpecific = runCatching {
            context.startActivity(viewIntent)
            true
        }.getOrDefault(false)
        if (openedSpecific) return true to target?.label

        val fallbackIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val openedAny = runCatching {
            context.startActivity(fallbackIntent)
            true
        }.getOrDefault(false)
        return openedAny to null
    }

    private fun queryCustomTabPackages(pm: PackageManager): Set<String> {
        val serviceIntent = Intent(CustomTabsService.ACTION_CUSTOM_TABS_CONNECTION)
        val services = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentServices(serviceIntent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(serviceIntent, 0)
        }
        return services.mapNotNull { it.serviceInfo?.packageName }.toSet()
    }

    private fun getDefaultBrowserPackage(context: Context): String? {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
        val pm = context.packageManager
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        val pkg = resolved?.activityInfo?.packageName
        return if (pkg.isNullOrBlank() || pkg == "android" || pkg == context.packageName) null else pkg
    }
}
