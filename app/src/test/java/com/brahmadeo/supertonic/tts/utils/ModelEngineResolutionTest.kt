package com.brahmadeo.supertonic.tts.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelEngineResolutionTest {

    @Test
    fun testIsLanguageSupported() {
        // v1: English only
        assertTrue(AssetManager.isLanguageSupported("v1", "en"))
        assertTrue(AssetManager.isLanguageSupported("v1", "en-US"))
        assertFalse(AssetManager.isLanguageSupported("v1", "fr"))
        assertFalse(AssetManager.isLanguageSupported("v1", "hi"))
        assertFalse(AssetManager.isLanguageSupported("v1", "ko"))

        // v3: supports all languages
        assertTrue(AssetManager.isLanguageSupported("v3", "en"))
        assertTrue(AssetManager.isLanguageSupported("v3", "fr"))
        assertTrue(AssetManager.isLanguageSupported("v3", "hi"))
        assertTrue(AssetManager.isLanguageSupported("v3", "ja"))
        assertTrue(AssetManager.isLanguageSupported("v3", "ar"))
    }

    @Test
    fun testSanitizeLanguageForModel() {
        // When model is v1, non-English must sanitize to "en"
        assertEquals("en", AssetManager.sanitizeLanguageForModel("v1", "en"))
        assertEquals("en", AssetManager.sanitizeLanguageForModel("v1", "hi"))
        assertEquals("en", AssetManager.sanitizeLanguageForModel("v1", "fr"))

        // When model is v3, all languages remain intact
        assertEquals("hi", AssetManager.sanitizeLanguageForModel("v3", "hi"))
        assertEquals("ja", AssetManager.sanitizeLanguageForModel("v3", "ja"))
        assertEquals("en", AssetManager.sanitizeLanguageForModel("v3", "en"))
    }

    @Test
    fun testAutomaticPrefersV3() {
        // "v2", saved by an older version of the app, and "" count as "default"
        for (engine in listOf("default", "", "v2")) {
            for (ready in listOf(emptySet(), setOf("v3"), setOf("v1", "v3"))) {
                for (lang in listOf("en", "en-US", "fr", "sk")) {
                    assertEquals("v3", AssetManager.resolveModelVersion(engine, lang, ready))
                }
            }
            // v1 is the only model there: it keeps reading English, other languages need v3
            assertEquals("v1", AssetManager.resolveModelVersion(engine, "en", setOf("v1")))
            assertEquals("v3", AssetManager.resolveModelVersion(engine, "fr", setOf("v1")))
        }
    }

    @Test
    fun testChosenEngine() {
        val both = setOf("v1", "v3")
        assertEquals("v1", AssetManager.resolveModelVersion("v1", "en", both))
        assertEquals("v3", AssetManager.resolveModelVersion("v1", "hi", both))
        assertEquals("v3", AssetManager.resolveModelVersion("v3", "en", both))
        // a choice that is not downloaded yet stays, so that it gets downloaded
        assertEquals("v1", AssetManager.resolveModelVersion("v1", "en", setOf("v3")))
        assertEquals("v3", AssetManager.resolveModelVersion("v3", "en", setOf("v1")))
    }
}
