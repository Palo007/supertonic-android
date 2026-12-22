package com.brahmadeo.supertonic.tts.utils

import java.text.Normalizer

/**
 * Port of the Windows reader's caps.py (two-layer ALL-CAPS normalization).
 *
 * Layer 1: NFKC fold of the token core (stylised math-font caps -> plain letters).
 * Layer 2: per-token length rule on the punctuation-stripped core:
 *   - digit in core -> preserved verbatim
 *   - >= 5 cased letters -> lowercased
 *   - 2..4 cased letters -> preserved (acronyms)
 *
 * Works on any fragment (including newlines); whitespace runs pass through
 * byte-identical. Never throws. The len rule is language-agnostic.
 */
object CapsNormalizer {

    // Not \S+: without a flag the JVM's \s is ASCII only, Android's also covers \p{Z} (see UnicodeRegex).
    private val TOKEN_RE = Regex("[^\\s\\p{Z}\\u0085]+")

    fun normalize(text: String): String = TOKEN_RE.replace(text) { normalizeToken(it.value) }

    private fun isNumberType(cp: Int): Boolean = when (Character.getType(cp)) {
        Character.DECIMAL_DIGIT_NUMBER.toInt(),
        Character.LETTER_NUMBER.toInt(),
        Character.OTHER_NUMBER.toInt() -> true
        else -> false
    }

    // Python str.isalnum(): alpha or decimal/digit/numeric
    internal fun isAlnum(cp: Int): Boolean = Character.isLetter(cp) || isNumberType(cp)

    private fun normalizeToken(token: String): String {
        val len = token.length
        // leading run of non-word chars (\w = alnum or '_')
        var start = 0
        while (start < len) {
            val cp = token.codePointAt(start)
            if (isAlnum(cp) || cp == '_'.code) break
            start += Character.charCount(cp)
        }
        var end = start
        while (end < len) {
            val cp = token.codePointAt(end)
            if (!isAlnum(cp)) break
            end += Character.charCount(cp)
        }
        if (end == start) return token

        val core = token.substring(start, end)
        val folded = Normalizer.normalize(core, Normalizer.Form.NFKC)
        val cps = folded.codePoints().toArray()
        val cased = cps.filter { Character.isLetter(it) } // Python str.isalpha(): categories L*
        val allCaps = cased.size >= 2 && cased.all { Character.isUpperCase(it) }
        if (allCaps && cps.any { isNumberType(it) }) return token
        val out = if (allCaps && cased.size >= 5) folded.lowercase() else folded
        return if (out == core) token else token.substring(0, start) + out + token.substring(end)
    }
}
