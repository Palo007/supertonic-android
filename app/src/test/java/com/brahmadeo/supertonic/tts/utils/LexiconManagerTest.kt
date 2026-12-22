package com.brahmadeo.supertonic.tts.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.json.JSONException

class LexiconManagerTest {

    @Test
    fun testParseImportJson_standardFields() {
        val json = """
            [
              {
                "term": "LLMs",
                "replacement": "L L Ems",
                "ignoreCase": true,
                "isRegex": false
              }
            ]
        """.trimIndent()

        val result = LexiconManager.parseImportJson(json)
        assertEquals(1, result.items.size)
        assertEquals(0, result.skippedCount)

        val item = result.items[0]
        assertEquals("LLMs", item.term)
        assertEquals("L L Ems", item.replacement)
        assertTrue(item.ignoreCase)
        assertEquals(false, item.isRegex)
    }

    @Test
    fun testParseImportJson_withAliases() {
        val json = """
            [
              {
                "word": "read",
                "pronunciation": "red",
                "ignoreCase": false
              },
              {
                "word": "cat",
                "ipa": "kat"
              }
            ]
        """.trimIndent()

        val result = LexiconManager.parseImportJson(json)
        assertEquals(2, result.items.size)
        assertEquals(0, result.skippedCount)

        assertEquals("read", result.items[0].term)
        assertEquals("red", result.items[0].replacement)
        assertEquals(false, result.items[0].ignoreCase)

        assertEquals("cat", result.items[1].term)
        assertEquals("kat", result.items[1].replacement)
        assertTrue(result.items[1].ignoreCase) // Default to true
    }

    @Test
    fun testParseImportJson_missingRequiredFields() {
        val json = """
            [
              {
                "term": "LLMs"
              },
              {
                "replacement": "L L Ems"
              },
              {
                "term": "valid",
                "replacement": "value"
              },
              {
                "word": "another_valid",
                "ipa": "replacement_val"
              },
              {
                "other": "garbage"
              }
            ]
        """.trimIndent()

        val result = LexiconManager.parseImportJson(json)
        assertEquals(2, result.items.size)
        assertEquals(3, result.skippedCount)

        assertEquals("valid", result.items[0].term)
        assertEquals("another_valid", result.items[1].term)
    }

    @Test
    fun testParseImportJson_invalidJsonString() {
        val json = "{ invalid json }"
        try {
            LexiconManager.parseImportJson(json)
            fail("Expected JSONException")
        } catch (e: JSONException) {
            // Expected
        }
    }

    private fun rule(
        term: String, rep: String, ci: Boolean = true, regex: Boolean = false,
        lang: String = "", enabled: Boolean = true
    ) = LexiconItem(term = term, replacement = rep, ignoreCase = ci, isRegex = regex, lang = lang, enabled = enabled)

    private fun run(rules: List<LexiconItem>, text: String, lang: String = "") =
        LexiconManager.applyRules(rules, text, lang)

    @Test
    fun testLangFiltering() {
        val rules = listOf(rule("ahoj", "SK", lang = "sk"), rule("ahoj2", "ALL"), rule("hi", "EN", lang = "en"))
        assertEquals("SK ALL hi", run(rules, "ahoj ahoj2 hi", "sk-SK"))
        assertEquals("ahoj ALL EN", run(rules, "ahoj ahoj2 hi", "en_US"))
        assertEquals("ahoj ALL hi", run(rules, "ahoj ahoj2 hi"))
    }

    @Test
    fun testDisabledRowSkipped() {
        assertEquals("foo", run(listOf(rule("foo", "bar", enabled = false)), "foo"))
    }

    @Test
    fun testLongestFirstSinglePass() {
        val rules = listOf(rule("New", "X"), rule("New York", "NY"))
        assertEquals("NY and X", run(rules, "New York and New"))
    }

    @Test
    fun testNoRescan() {
        assertEquals("b", run(listOf(rule("a", "b"), rule("b", "c")), "a"))
    }

    @Test
    fun testSlovakWordBoundary() {
        val rules = listOf(rule("čas", "chas"))
        assertEquals("Mám chas.", run(rules, "Mám čas."))
        assertEquals("časopis", run(rules, "časopis"))
        assertEquals("začas", run(rules, "začas"))
    }

    @Test
    fun testTermEndingWithDotAndSymbols() {
        assertEquals("na príklad dnes", run(listOf(rule("napr.", "na príklad")), "napr. dnes"))
        assertEquals("1 stupeň celzia", run(listOf(rule("°C", "stupeň celzia")), "1 °C"))
        assertEquals("kapitola", run(listOf(rule("č.", "kapitola")), "č."))
    }

    @Test
    fun testCaseSensitivityMixed() {
        val rules = listOf(rule("Read", "Red", ci = false), rule("cat", "kat", ci = true))
        assertEquals("Red read kat", run(rules, "Read read CAT"))
    }

    @Test
    fun testNfcNormalization() {
        val decomposed = "c\u030Cas" // c + combining caron
        assertEquals("chas", run(listOf(rule("čas", "chas")), decomposed))
    }

    @Test
    fun testLiteralReplacement() {
        assertEquals("a\$1b", run(listOf(rule("x", "a\$1b")), "x"))
    }

    @Test
    fun testRegexRunsAfterPlain() {
        val rules = listOf(rule("a+", "<\$0>", regex = true), rule("foo", "aaa"))
        assertEquals("<aaa>", run(rules, "foo"))
    }

    @Test
    fun testOldJsonWithoutLangEnabled() {
        val items = LexiconManager.parseRulesJson(
            """[{"id":"1","term":"x","replacement":"y","ignoreCase":false,"isRegex":false}]"""
        )
        assertEquals(1, items.size)
        assertEquals("", items[0].lang)
        assertTrue(items[0].enabled)
        assertEquals(false, items[0].ignoreCase)
    }

    @Test
    fun testJsonRoundTripKeepsLangAndEnabled() {
        val json = LexiconManager.toJsonArray(listOf(rule("x", "y", lang = "sk", enabled = false))).toString()
        val back = LexiconManager.parseRulesJson(json)[0]
        assertEquals("sk", back.lang)
        assertEquals(false, back.enabled)
    }

    @Test
    fun testImportReadsLangAndEnabled() {
        val r = LexiconManager.parseImportJson(
            """[{"term":"a","replacement":"b","lang":"SK-sk","enabled":false}]"""
        )
        assertEquals("sk", r.items[0].lang)
        assertEquals(false, r.items[0].enabled)
    }

    @Test
    fun mergeImportAddsAndUpdates() {
        val current = listOf(rule("a", "1"), rule("b", "2"))
        val (merged, counts) = LexiconManager.mergeImport(current, listOf(rule("a", "1"), rule("b", "3"), rule("c", "4")))
        assertEquals(1 to 1, counts)
        assertEquals(listOf("1", "3", "4"), merged.map { it.replacement })
        assertEquals(current[1].id, merged[1].id)
    }

    @Test
    fun idsStayUnique() {
        val json = """[{"id":"1","term":"x","replacement":"y"},{"id":"1","term":"z","replacement":"w"}]"""
        assertEquals(2, LexiconManager.parseRulesJson(json).map { it.id }.distinct().size)
        assertTrue(LexiconManager.parseImportJson(json).items.none { it.id == "1" })
    }
}
