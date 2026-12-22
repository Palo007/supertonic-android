package com.brahmadeo.supertonic.tts.utils

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Port of tests/test_caps.py. test_caps_regression.py is skipped: it needs the
 * Python engine's validate_text (model load).
 */
class CapsNormalizerTest {

    private fun n(t: String) = CapsNormalizer.normalize(t)

    private val mathBoldHello = "\uD835\uDC07\uD835\uDC04\uD835\uDC0B\uD835\uDC0B\uD835\uDC0E"

    @Test fun nfkcStylizedHello() = assertEquals("hello", n(mathBoldHello))
    @Test fun nfkcStylizedSingleChar() = assertEquals("H", n("\u210d"))

    @Test fun vencekWithDiacritics() = assertEquals("venček", n("VENČEK"))
    @Test fun vencekWithoutDiacritics() = assertEquals("vencek", n("VENCEK"))

    @Test fun acronymsPreserved() {
        assertEquals("NASA", n("NASA"))
        assertEquals("USA", n("USA"))
        assertEquals("FAQ", n("FAQ"))
        assertEquals("NASA USA FAQ", n("NASA USA FAQ"))
    }

    @Test fun digitRule() {
        assertEquals("B2B", n("B2B"))
        assertEquals("PRM423GDDML2354", n("PRM423GDDML2354"))
        assertEquals("A1B2", n("A1B2"))
    }

    @Test fun punctuationAttached() {
        assertEquals("hello!", n("HELLO!"))
        assertEquals("world?", n("WORLD?"))
        assertEquals("hello! world?", n("HELLO! WORLD?"))
        assertEquals("\u201chello\u201d", n("\u201cHELLO\u201d"))
    }

    @Test fun lenAtLeast5Lowercased() {
        assertEquals("smallest", n("SMALLEST"))
        assertEquals("unesco", n("UNESCO"))
        assertEquals("smallest NASA vencek", n("SMALLEST NASA VENCEK"))
    }

    @Test fun mixedContentUntouched() {
        assertEquals("Hello world", n("Hello world"))
        assertEquals("A", n("A"))
        assertEquals("12345", n("12345"))
    }

    @Test fun emptyAndWhitespace() {
        assertEquals("", n(""))
        assertEquals("   ", n("   "))
    }

    @Test fun newlineSeparatedTokens() {
        assertEquals(
            "This is a normal line.\nshouting starts a new line and should be lowered.",
            n("This is a normal line.\nSHOUTING starts a new line and should be lowered.")
        )
        assertEquals("smallest\n\nNASA\nvencek", n("SMALLEST\n\nNASA\nVENCEK"))
    }

    @Test fun idempotent() {
        for (s in listOf("SMALLEST", "HELLO!", "SMALLEST NASA VENCEK HELLO! WORLD?", mathBoldHello)) {
            val t1 = n(s)
            assertEquals(t1, n(t1))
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
