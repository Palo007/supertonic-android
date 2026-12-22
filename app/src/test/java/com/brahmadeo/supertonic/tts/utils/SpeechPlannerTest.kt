package com.brahmadeo.supertonic.tts.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechPlannerTest {
    private val all: (String) -> Boolean = { true }

    @Test fun autoCapable() {
        assertTrue(SpeechPlanner.isAutoCapable("sk"))
        assertTrue(SpeechPlanner.isAutoCapable("en"))
        assertFalse(SpeechPlanner.isAutoCapable("de"))
    }

    @Test fun splitLang() {
        assertEquals("sk", SpeechPlanner.splitLang("en", true))
        assertEquals("en", SpeechPlanner.splitLang("en", false))
        assertEquals("de", SpeechPlanner.splitLang("de", true))
    }

    @Test fun progressiveExceptKoreanJapaneseChinese() {
        assertTrue(SpeechPlanner.isProgressive("sk"))
        assertTrue(SpeechPlanner.isProgressive("en-US"))
        for (l in listOf("ko", "KO-KR", "ja", "zh")) assertFalse(l, SpeechPlanner.isProgressive(l))
    }

    @Test fun endGuard() {
        assertEquals("Ahoj svet .", SpeechPlanner.withEndGuard("  Ahoj svet\n", "sk"))
        assertEquals("Hello. .", SpeechPlanner.withEndGuard("Hello.", "en"))
        assertEquals("Hello .", SpeechPlanner.withEndGuard("Hello .", "en"))
        assertEquals("안녕", SpeechPlanner.withEndGuard(" 안녕 ", "KO"))
        assertEquals("", SpeechPlanner.withEndGuard(" \n", "en"))
    }

    @Test fun pureSlovakIsOneSpan() {
        val s = "Dnes ráno som sa zobudil skoro a pripravil raňajky pre celú rodinu, ktorá ešte spala."
        assertEquals(listOf(SpeechSpan(s, "sk")), SpeechPlanner.spans(s, "sk", true, all))
    }

    @Test fun englishInsertInSlovakSentence() {
        val s = "Povedal mi, že the quick brown fox jumps over the lazy dog, a potom odišiel domov."
        val spans = SpeechPlanner.spans(s, "sk", true, all)
        assertEquals(listOf("sk", "en", "sk"), spans.map { it.lang })
        assertEquals(s, spans.joinToString("") { it.text })
    }

    @Test fun shortInsertStaysInSlovakSpan() {
        val s = "Povedal mi, že sa to dá, \"OK\", a potom odišiel domov ako vždy."
        val spans = SpeechPlanner.spans(s, "sk", true, all)
        assertEquals(1, spans.size)
        assertEquals(s, spans[0].text)
    }

    @Test fun autoOffOrShortSentenceIsOneSpan() {
        val s = "Povedal mi, že the quick brown fox jumps over the lazy dog, a potom odišiel domov."
        assertEquals(1, SpeechPlanner.spans(s, "sk", false, all).size)
        assertEquals(1, SpeechPlanner.spans("Hello, the quick brown fox.", "sk", true, all).size)
        assertEquals(1, SpeechPlanner.spans(s, "de", true, all).size)
    }

    @Test fun unsupportedLangKeepsSentenceLang() {
        val s = "Povedal mi, že the quick brown fox jumps over the lazy dog, a potom odišiel domov."
        assertEquals(1, SpeechPlanner.spans(s, "sk", true) { it == "sk" }.size)
    }

    @Test fun sentenceLangsSticky() {
        val sentences = listOf(
            "Dnes ráno som sa zobudil skoro a pripravil raňajky.",
            "Yes.",
            "Potom sme išli na prechádzku do parku.",
        )
        assertEquals(listOf("sk", "sk", "sk"), SpeechPlanner.sentenceLangs(sentences, "sk", true, all))
    }

    @Test fun sentenceLangsDetectsEnglish() {
        val sentences = listOf(
            "Dnes ráno som sa zobudil skoro a pripravil raňajky.",
            "This is clearly English text about the weather today.",
        )
        assertEquals(listOf("sk", "en"), SpeechPlanner.sentenceLangs(sentences, "sk", true, all))
    }

    @Test fun sentenceLangsUnsupportedForcesBase() {
        val sentences = listOf(
            "Dnes ráno som sa zobudil skoro a pripravil raňajky.",
            "This is clearly English text about the weather today.",
        )
        assertEquals(listOf("en", "en"), SpeechPlanner.sentenceLangs(sentences, "en", true) { it == "en" })
        assertEquals(listOf("sk", "sk"), SpeechPlanner.sentenceLangs(sentences, "sk", true) { it == "sk" })
    }

    @Test fun sentenceLangsAutoOffOrIncapableIsBase() {
        val sentences = listOf("This is clearly English text about the weather today.")
        assertEquals(listOf("sk"), SpeechPlanner.sentenceLangs(sentences, "sk", false, all))
        assertEquals(listOf("de"), SpeechPlanner.sentenceLangs(sentences, "de", true, all))
    }

    @Test
    fun chunkWithWholeEnglishSentenceSwitchesForThatSentence() {
        val chunk = "A potom odišiel domov. This sentence is completely in English and should switch the language. Tím prišiel o štrnásť tridsať."
        val spans = SpeechPlanner.spans(chunk, "sk", true) { true }
        org.junit.Assert.assertEquals(chunk, spans.joinToString("") { it.text })
        val en = spans.filter { it.lang == "en" }
        org.junit.Assert.assertEquals(1, en.size)
        org.junit.Assert.assertTrue(en[0].text.startsWith("This sentence is completely in English"))
        org.junit.Assert.assertEquals("sk", spans.first().lang)
        org.junit.Assert.assertEquals("sk", spans.last().lang)
    }

    @Test
    fun leadingSlovakConjunctionStaysSlovak() {
        val s = "Povedal mi, že the quick brown fox jumps over the lazy dog, a potom odišiel domov."
        val spans = SpeechPlanner.spans(s, "sk", true) { true }
        org.junit.Assert.assertEquals(s, spans.joinToString("") { it.text })
        val en = spans.single { it.lang == "en" }
        org.junit.Assert.assertTrue(en.text, en.text.startsWith("the quick brown fox"))
        org.junit.Assert.assertTrue(spans.first().text.endsWith("že "))
    }

    @Test
    fun peelKeepsSharedWordsAndOneWord() {
        org.junit.Assert.assertEquals("" to "a big dog", SpeechPlanner.peelLeading("a big dog", "sk", "en"))
        org.junit.Assert.assertEquals("" to "že", SpeechPlanner.peelLeading("že", "sk", "en"))
        org.junit.Assert.assertEquals("že aby " to "you go", SpeechPlanner.peelLeading("že aby you go", "sk", "en"))
    }
}
