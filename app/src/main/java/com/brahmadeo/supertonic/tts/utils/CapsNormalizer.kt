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
 * byte-identical. Never throws. The len rule is language-agnostic, [lang] is
 * accepted for API parity.
 */
object CapsNormalizer {

    fun normalize(text: String, @Suppress("UNUSED_PARAMETER") lang: String = "en"): String =
        normalizeWithCount(text).first

    /** Returns (normalized text, number of whitespace tokens whose surface changed). */
    fun normalizeWithCount(text: String): Pair<String, Int> {
        if (text.isEmpty()) return Pair(text, 0)
        return try {
            run(text)
        } catch (e: Exception) {
            Pair(text, 0)
        }
    }

    // ---- Python-compatible character predicates (code point based) ----

    // Python str.isspace() / re \s
    private fun isPySpace(cp: Int): Boolean = when (cp) {
        0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x1C, 0x1D, 0x1E, 0x1F, 0x20, 0x85, 0xA0,
        0x1680, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000 -> true
        else -> cp in 0x2000..0x200A
    }

    private fun isNumberType(cp: Int): Boolean = when (Character.getType(cp)) {
        Character.DECIMAL_DIGIT_NUMBER.toInt(),
        Character.LETTER_NUMBER.toInt(),
        Character.OTHER_NUMBER.toInt() -> true
        else -> false
    }

    // Python str.isalpha(): categories L*
    private fun isPyAlpha(cp: Int): Boolean = Character.isLetter(cp)

    // Python str.isalnum(): alpha or decimal/digit/numeric
    private fun isPyAlnum(cp: Int): Boolean = Character.isLetter(cp) || isNumberType(cp)

    // Python str.isdigit() (approximation: Nd or No)
    private fun isPyDigit(cp: Int): Boolean {
        val t = Character.getType(cp)
        return t == Character.DECIMAL_DIGIT_NUMBER.toInt() || t == Character.OTHER_NUMBER.toInt()
    }

    private fun codePoints(s: String): IntArray = s.codePoints().toArray()

    private data class Core(val prefix: String, val core: String, val suffix: String)

    private fun splitCore(token: String): Core {
        val len = token.length
        // leading run of non-word chars (\w = alnum or '_')
        var i = 0
        while (i < len) {
            val cp = token.codePointAt(i)
            if (isPyAlnum(cp) || cp == '_'.code) break
            i += Character.charCount(cp)
        }
        val leadEnd = i
        var j = leadEnd
        while (j < len) {
            val cp = token.codePointAt(j)
            if (!isPyAlnum(cp)) break
            j += Character.charCount(cp)
        }
        if (j == leadEnd) return Core(token, "", "")
        return Core(token.substring(0, leadEnd), token.substring(leadEnd, j), token.substring(j))
    }

    private fun run(text: String): Pair<String, Int> {
        val out = StringBuilder(text.length)
        var count = 0
        var pos = 0
        val len = text.length
        while (pos < len) {
            val startCp = text.codePointAt(pos)
            val ws = isPySpace(startCp)
            var end = pos
            while (end < len) {
                val cp = text.codePointAt(end)
                if (isPySpace(cp) != ws) break
                end += Character.charCount(cp)
            }
            val token = text.substring(pos, end)
            pos = end
            if (ws) {
                out.append(token)
                continue
            }
            val (prefix, core0, suffix) = splitCore(token)
            if (core0.isEmpty()) {
                out.append(token)
                continue
            }
            var core = core0
            val folded = Normalizer.normalize(core, Normalizer.Form.NFKC)
            val nfkcChanged = folded != core
            if (nfkcChanged) core = folded

            val cps = codePoints(core)
            val cased = cps.filter { isPyAlpha(it) }
            val allCaps = cased.size >= 2 && cased.all { Character.isUpperCase(it) }

            if (!allCaps) {
                if (nfkcChanged) {
                    val o = prefix + core + suffix
                    out.append(o)
                    if (o != token) count++
                } else {
                    out.append(token)
                }
                continue
            }
            if (cps.any { isPyDigit(it) }) {
                out.append(token)
                continue
            }
            if (cased.size >= 5) {
                val o = prefix + core.lowercase() + suffix
                out.append(o)
                if (o != token) count++
                continue
            }
            if (nfkcChanged) {
                val o = prefix + core + suffix
                out.append(o)
                if (o != token) count++
            } else {
                out.append(token)
            }
        }
        return Pair(out.toString(), count)
    }
}
