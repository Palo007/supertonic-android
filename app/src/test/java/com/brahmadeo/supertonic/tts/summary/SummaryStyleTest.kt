package com.brahmadeo.supertonic.tts.summary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryStyleTest {
    private fun prompt(chars: Int) = buildPrompt(SummaryStyle.MEDIUM, SourceKind.PLAIN, chars, listOf("English"), "English")

    @Test fun aShortTextGetsAShortSummary() {
        assertEquals(32, wordLimit(SummaryStyle.MEDIUM, 586))
        assertEquals(12, wordLimit(SummaryStyle.MEDIUM, 160))
        assertTrue("at most 32 words" in prompt(586))
        assertFalse("100 to 150 words" in prompt(586))
    }

    @Test fun aLongTextKeepsTheLengthOfItsStyle() {
        assertNull(wordLimit(SummaryStyle.SHORT, 1000))
        assertNull(wordLimit(SummaryStyle.MEDIUM, 4475))
        assertTrue("100 to 150 words" in prompt(4475))
    }
}
