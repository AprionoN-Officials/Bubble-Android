package com.bubble.screentools.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationTextValidatorTest {

    @Test
    fun isTranslatable_skipsStatusMetricsUrlsHandlesAndSingleLatinNoise() {
        assertFalse(TranslationTextValidator.isTranslatable("09:08"))
        assertFalse(TranslationTextValidator.isTranslatable("5G"))
        assertFalse(TranslationTextValidator.isTranslatable("84%"))
        assertFalse(TranslationTextValidator.isTranslatable("Rp 50.000"))
        assertFalse(TranslationTextValidator.isTranslatable("https://bubble.is-a.si"))
        assertFalse(TranslationTextValidator.isTranslatable("user@example.com"))
        assertFalse(TranslationTextValidator.isTranslatable("@apriononurhakim_"))
        assertFalse(TranslationTextValidator.isTranslatable("v1.2.2"))
        assertFalse(TranslationTextValidator.isTranslatable("X6837-OP"))
        assertFalse(TranslationTextValidator.isTranslatable("X"))
        assertFalse(TranslationTextValidator.isTranslatable("•"))

        assertTrue(TranslationTextValidator.isTranslatable("Save"))
        assertTrue(TranslationTextValidator.isTranslatable("Settings & Privacy"))
        assertTrue(TranslationTextValidator.isTranslatable("出口"))
        assertTrue(TranslationTextValidator.isTranslatable("戻"))
    }

    @Test
    fun sanitizeOutput_cleansLlmWrappersAndRejectsHallucinations() {
        assertEquals(
            "Simpan Perubahan",
            TranslationTextValidator.sanitizeOutput("Save Changes", "Translation: \"Simpan Perubahan\"")
        )
        assertNull(
            TranslationTextValidator.sanitizeOutput("Save", "I am sorry, I cannot translate that text right now.")
        )
        assertNull(
            TranslationTextValidator.sanitizeOutput(
                "OK",
                "Here is a very long explanation of what OK means in English and how it is commonly translated in Indonesian contexts."
            )
        )
    }

    @Test
    fun shouldSkipOverlayRender_skipsIdenticalBrandNames() {
        assertTrue(TranslationTextValidator.shouldSkipOverlayRender("YouTube", "youtube"))
        assertTrue(TranslationTextValidator.shouldSkipOverlayRender("WhatsApp", "WhatsApp "))
        assertFalse(TranslationTextValidator.shouldSkipOverlayRender("Settings", "Pengaturan"))
    }
}
