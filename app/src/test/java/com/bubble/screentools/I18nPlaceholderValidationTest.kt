package com.bubble.screentools

import com.bubble.screentools.util.LocaleHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Automated localization safety test (Issue #4 and #8):
 * Verifies every translated values-<lang>/strings.xml file parses cleanly and matches
 * every printf format placeholder (%1$s, %1$d, etc.) in default English values/strings.xml.
 */
class I18nPlaceholderValidationTest {

    private val placeholderRegex = Regex("""%\d+\$(?:\.\d+)?[sdf]|%[sdf]""")

    private fun resolveResDir(): File {
        val candidates = listOf(
            File("src/main/res"),
            File("app/src/main/res")
        )
        return candidates.first { it.isDirectory }
    }

    private fun parseStrings(file: File): Map<String, Pair<String, Boolean>> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val map = LinkedHashMap<String, Pair<String, Boolean>>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as org.w3c.dom.Element
            val name = el.getAttribute("name")
            val formatted = el.getAttribute("formatted") != "false"
            map[name] = (el.textContent ?: "") to formatted
        }
        return map
    }

    @Test
    fun allLocalizedStringsMatchEnglishPlaceholders() {
        val resDir = resolveResDir()
        val enFile = File(resDir, "values/strings.xml")
        assertTrue("Default values/strings.xml must exist", enFile.isFile)
        val enStrings = parseStrings(enFile)
        assertTrue("English strings must be populated", enStrings.size >= 380)

        val localeDirs = resDir.listFiles { f ->
            f.isDirectory && f.name.startsWith("values-") && File(f, "strings.xml").isFile
        }.orEmpty()
        assertTrue("Must include at least Indonesian and Arabic translations", localeDirs.size >= 2)

        for (dir in localeDirs) {
            val localized = parseStrings(File(dir, "strings.xml"))
            val mismatches = mutableListOf<String>()
            for ((key, enPair) in enStrings) {
                val (enVal, formatted) = enPair
                if (!formatted) continue
                val locPair = localized[key] ?: continue
                val expected = placeholderRegex.findAll(enVal).map { it.value }.sorted().toList()
                val actual = placeholderRegex.findAll(locPair.first).map { it.value }.sorted().toList()
                if (expected != actual) {
                    mismatches.add("${dir.name}/$key: expected=$expected actual=$actual")
                }
            }
            assertTrue("Placeholder mismatches found: $mismatches", mismatches.isEmpty())
        }
    }

    @Test
    fun localeHelperResolvesArabicAndIndonesianCorrectly() {
        assertEquals("en", LocaleHelper.resolveLanguageTag(LocaleHelper.LANG_ENGLISH))
        assertEquals("id", LocaleHelper.resolveLanguageTag(LocaleHelper.LANG_INDONESIAN))
        assertEquals("ar", LocaleHelper.resolveLanguageTag(LocaleHelper.LANG_ARABIC))
        assertEquals("", LocaleHelper.resolveLanguageTag(LocaleHelper.LANG_SYSTEM))
    }
}
