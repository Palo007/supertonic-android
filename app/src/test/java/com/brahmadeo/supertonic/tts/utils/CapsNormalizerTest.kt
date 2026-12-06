package com.brahmadeo.supertonic.tts.utils

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Port of tests/test_caps.py. test_caps_regression.py is skipped: it needs the
 * Python engine's validate_text (model load).
 */
class CapsNormalizerTest {

    private fun n(t: String, lang: String = "en") = CapsNormalizer.normalize(t, lang)
    private fun c(t: String, lang: String = "en") = CapsNormalizer.normalizeWithCount(t)

    private val mathBoldHello = "\uD835\uDC07\uD835\uDC04\uD835\uDC0B\uD835\uDC0B\uD835\uDC0E"

    @Test fun nfkcStylizedHello() = assertEquals(Pair("hello", 1), c(mathBoldHello))
    @Test fun nfkcStylizedSingleChar() = assertEquals(Pair("H", 1), c("\u210d"))

    @Test fun vencekWithDiacritics() = assertEquals(Pair("venček", 1), c("VENČEK", "sk"))
    @Test fun vencekWithoutDiacritics() = assertEquals(Pair("vencek", 1), c("VENCEK", "sk"))

    @Test fun acronymsPreserved() {
        assertEquals(Pair("NASA", 0), c("NASA"))
        assertEquals(Pair("USA", 0), c("USA"))
        assertEquals(Pair("FAQ", 0), c("FAQ"))
        assertEquals(Pair("NASA USA FAQ", 0), c("NASA USA FAQ"))
    }

    @Test fun digitRule() {
        assertEquals(Pair("B2B", 0), c("B2B"))
        assertEquals(Pair("PRM423GDDML2354", 0), c("PRM423GDDML2354"))
        assertEquals(Pair("A1B2", 0), c("A1B2"))
    }

    @Test fun punctuationAttached() {
        assertEquals(Pair("hello!", 1), c("HELLO!", "sk"))
        assertEquals(Pair("world?", 1), c("WORLD?", "sk"))
        assertEquals(Pair("hello! world?", 2), c("HELLO! WORLD?", "sk"))
        assertEquals(Pair("\u201chello\u201d", 1), c("\u201cHELLO\u201d"))
    }

    @Test fun lenAtLeast5Lowercased() {
        assertEquals(Pair("smallest", 1), c("SMALLEST", "sk"))
        assertEquals(Pair("unesco", 1), c("UNESCO"))
        assertEquals(Pair("smallest NASA vencek", 2), c("SMALLEST NASA VENCEK", "sk"))
    }

    @Test fun mixedContentUntouched() {
        assertEquals(Pair("Hello world", 0), c("Hello world"))
        assertEquals(Pair("A", 0), c("A"))
        assertEquals(Pair("12345", 0), c("12345"))
    }

    @Test fun emptyAndWhitespace() {
        assertEquals(Pair("", 0), c(""))
        assertEquals(Pair("   ", 0), c("   "))
    }

    @Test fun newlineSeparatedTokens() {
        assertEquals(
            Pair("This is a normal line.\nshouting starts a new line and should be lowered.", 1),
            c("This is a normal line.\nSHOUTING starts a new line and should be lowered.")
        )
        assertEquals(Pair("smallest\n\nNASA\nvencek", 2), c("SMALLEST\n\nNASA\nVENCEK", "sk"))
    }

    @Test fun idempotent() {
        for (s in listOf("SMALLEST", "HELLO!", "SMALLEST NASA VENCEK HELLO! WORLD?", mathBoldHello)) {
            val t1 = n(s, "sk")
            assertEquals(Pair(t1, 0), c(t1, "sk"))
        }
    }

    @Test fun languageAgnostic() {
        for (lang in listOf("sk", "en", "de", "fr", "xx")) {
            assertEquals("smallest", n("SMALLEST", lang))
            assertEquals("NASA", n("NASA", lang))
        }
    }

    // Fragment-robustness (no Python counterpart)
    @Test fun fragmentsNeverThrow() {
        for (s in listOf("", " ", "\n", "___", "_ABCDEF", "...", "\uD835", "a\u0000b", "\n\nHELLOWORLD\n")) {
            n(s)
        }
        assertEquals("\n\nhelloworld\n", n("\n\nHELLOWORLD\n"))
    }
}
