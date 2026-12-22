package com.brahmadeo.supertonic.tts.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class TextNormalizerTest {

    @Test
    fun testOtherLanguagesKeepNumbers() {
        val normalizer = TextNormalizer()
        assertEquals("-5% 10-15", normalizer.normalize("-5% 10-15", "de"))
        assertEquals("25 000", normalizer.normalize("25 000", "bg"))
        assertEquals("53.3", normalizer.normalize("५३.३", "hi"))
    }

    @Test
    fun testEnglishNumberNormalization() {
        val normalizer = TextNormalizer()
        assertEquals("minus zero point three", normalizer.normalize("-0.3", "en"))
        assertEquals("minus zero point one five", normalizer.normalize("-0.15", "en"))
    }

    @Test
    fun testYearAndCenturyNormalization() {
        val normalizer = TextNormalizer()
        assertEquals("fifteen hundred", normalizer.normalize("1500", "en"))
        assertEquals("fifteen oh six", normalizer.normalize("1506", "en"))
        assertEquals("fifteen fifty six", normalizer.normalize("1556", "en"))
        assertEquals("sixteen hundred", normalizer.normalize("1600", "en"))
        assertEquals("sixteen forty two", normalizer.normalize("1642", "en"))
        assertEquals("seventeen hundred", normalizer.normalize("1700", "en"))
        assertEquals("seventeen ninety eight", normalizer.normalize("1798", "en"))
        assertEquals("eighteen hundred", normalizer.normalize("1800", "en"))
        assertEquals("eighteen oh five", normalizer.normalize("1805", "en"))
        assertEquals("eighteen forty two", normalizer.normalize("1842", "en"))
        assertEquals("nineteen hundred", normalizer.normalize("1900", "en"))
        assertEquals("nineteen oh five", normalizer.normalize("1905", "en"))
        assertEquals("nineteen ninety nine", normalizer.normalize("1999", "en"))
        assertEquals("two thousand", normalizer.normalize("2000", "en"))
        assertEquals("two thousand nine", normalizer.normalize("2009", "en"))
        assertEquals("twenty twenty four", normalizer.normalize("2024", "en"))

        // Centuries
        assertEquals("fifteen hundreds", normalizer.normalize("1500s", "en"))
        assertEquals("eighteen hundreds", normalizer.normalize("1800s", "en"))
        assertEquals("nineteen hundreds", normalizer.normalize("1900s", "en"))
        assertEquals("two thousands", normalizer.normalize("2000s", "en"))
    }

    @Test
    fun testSoftHyphenStripping() {
        val normalizer = TextNormalizer()
        // Unicode soft hyphen is \u00AD. Both words inherently and political contain soft hyphens.
        val text = "in\u00ADher\u00ADent\u00ADly po\u00ADlit\u00ADi\u00ADcal"
        val expected = "inherently political"
        assertEquals(expected, normalizer.normalize(text, "en"))
    }

    @Test
    fun testMcMacFitzNamesNormalization() {
        val normalizer = TextNormalizer()
        
        // Mc names
        assertEquals("Mcdonald", normalizer.normalize("McDonald", "en"))
        assertEquals("Mcgrath", normalizer.normalize("McGrath", "en"))
        assertEquals("Mcclean", normalizer.normalize("McClean", "en"))
        assertEquals("Mckenzie", normalizer.normalize("McKenzie", "en"))
        assertEquals("Mccarthy", normalizer.normalize("McCarthy", "en"))
        assertEquals("Mcguire", normalizer.normalize("McGuire", "en"))
        
        // Mac names
        assertEquals("Macdonald", normalizer.normalize("MacDonald", "en"))
        assertEquals("Macarthur", normalizer.normalize("MacArthur", "en"))
        
        // Fitz names
        assertEquals("Fitzgerald", normalizer.normalize("FitzGerald", "en"))
        
        // A complex sentence containing these names (from user's request)
        val originalText = "Douglas McGrath and Fiona McDonald corporate-sponsored the event alongside Arthur McClean, Brenda McKenzie, Garrett McCarthy, and Seamus McGuire."
        val expectedText = "Douglas Mcgrath and Fiona Mcdonald corporate-sponsored the event alongside Arthur Mcclean, Brenda Mckenzie, Garrett Mccarthy, and Seamus Mcguire."
        assertEquals(expectedText, normalizer.normalize(originalText, "en"))
    }

    @Test
    fun testGodOfWoodsPart1Normalization() {
        val file = java.io.File("src/test/resources/part1_text.txt")
        assert(file.exists())
        val text = file.readText(Charsets.UTF_8)
        val normalizer = TextNormalizer()
        val chunks = normalizer.splitIntoSentences(text, "en")
        
        println("Normalizing ${chunks.size} chunks...")
        val startTime = System.currentTimeMillis()
        for (i in chunks.indices) {
            val chunk = chunks[i]
            try {
                val normalized = normalizer.normalize(chunk, "en", isAdvancedEnabled = true)
                // Just a basic check
                if (i < 5) {
                    println("Chunk $i normalized: $normalized")
                }
            } catch (e: Exception) {
                println("Failed on chunk $i: '$chunk'")
                throw e
            }
        }
        val endTime = System.currentTimeMillis()
        println("Normalized ${chunks.size} chunks in ${endTime - startTime} ms")
    }
}
