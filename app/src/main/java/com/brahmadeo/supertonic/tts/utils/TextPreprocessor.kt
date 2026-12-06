package com.brahmadeo.supertonic.tts.utils

import java.util.regex.Pattern

/**
 * Port of the Windows reader's preprocess.py `preprocess_text` path
 * (markdown / terminal-noise filter run before TTS). `display_text` is not ported.
 *
 * Rules in order: a ANSI, b fenced code, c whole-line drops (tables, rules, diff,
 * box drawing), d URLs, e paths -> basename, f inline markdown, h citations /
 * superscripts, g whitespace collapse.
 *
 * Works on any fragment; returns "" when nothing speakable is left. Never throws
 * (on any internal failure the input is returned unchanged).
 */
object TextPreprocessor {

    // Python's re is Unicode and only treats "\n" as a line terminator.
    private val BASE = UnicodeRegex.FLAG or Pattern.UNIX_LINES

    private fun rx(p: String, flags: Int = 0): Regex = Pattern.compile(p, BASE or flags).toRegex()

    private val ANSI_RE = rx(
        """\x1b\[[0-?]*[ -/]*[@-~]""" +
            """|\x1b\][^\x07\x1b]*(?:\x07|\x1b\\)""" +
            """|\x1b[@-_]"""
    )

    private val FENCE_RE = rx("```.*?```", Pattern.DOTALL)
    private val UNCLOSED_FENCE_RE = rx("```.*$", Pattern.DOTALL)

    private val TABLE_SEP_RE = rx("""^\s*\|?(\s*:?-+:?\s*\|)+\s*$""")
    private val HR_RE = rx("""^\s*([-*_=])\1{2,}\s*$""")

    private const val BOX_CHARS =
        "─│┌┐└┘├┤┬┴┼═║╔╗╚╝╒╓╕╖╘╙╛╜╞╟╠╡╢╣╤╥╦╧╨╩╪╫╬" +
            "░▒▓█▄▀■□▪▫"

    private val URL_RE = rx("""https?://\S+""")
    private const val URL_TRAIL_PUNCT = ".,;:!?)"

    private val PATH_LINE_RE = rx(""":\d+(:\d+)?$""")
    private val PATH_EXT_RE = rx("""\.[A-Za-z0-9]{1,5}$""")
    private val BARE_FILE_LINE_RE = rx("""^[\w.\-]+\.[A-Za-z0-9]{1,5}:\d+(:\d+)?$""")
    private val TOKEN_EDGE_RE =
        rx("""^([(\["'“‘`]*)(.+?)([.,;:!?)\]"'”’`]*)$""")
    private val PATH_SPLIT_RE = Regex("[\\\\/]")
    private val NON_SPACE_RE = rx("""\S+""")

    private val HEADING_RE = rx("""^\s*#{1,6}\s+""", Pattern.MULTILINE)
    private val HEADING_TRAIL_RE = rx("""\s+#{1,6}\s*$""", Pattern.MULTILINE)
    private val BULLET_RE = rx("""^\s*[-*+]\s+""", Pattern.MULTILINE)
    private val QUOTE_RE = rx("""^\s*>+\s?""", Pattern.MULTILINE)
    private val ORDERED_RE = rx("""^\s*\d{1,2}\.\s+""", Pattern.MULTILINE)

    private val WS_RUN_RE = Regex("[ \\t]+")

    private val SUP_DIGIT_RE =
        rx("""<sup\b[^>]*>\s*\d{1,3}\s*</sup>""", Pattern.CASE_INSENSITIVE or Pattern.DOTALL)
    private val SUP_OPEN_RE = rx("""<sup\b[^>]*>""", Pattern.CASE_INSENSITIVE)
    private val SUP_CLOSE_RE = rx("""</sup\s*>""", Pattern.CASE_INSENSITIVE)

    private val SUP_RUN_RE = rx("""[¹²³⁰⁴-⁹]+""")
    private val SUP23_RE = rx("""[²³⁲⁳]+""")
    private val KEEP_TAIL_RE =
        rx("""(?<![µμ])(?:km|cm|mm|dm|m|[A-Za-z])$""", Pattern.CASE_INSENSITIVE)
    private val SUB_RUN_RE = rx("""[₀-₉]+""")

    private val FOOTNOTE_DEF_RE =
        rx("""^[ ]{0,3}\[\^\d{1,3}\]:[^\r\n]*\r?\n?""", Pattern.MULTILINE)
    private val BRACK_CARET_RE = rx("""\[\^\d{1,3}\]""")
    private val BRACK_NUM_RE = rx("""\[\d{1,3}\]""")
    private val PUNCT_SPACE_RE = rx("""[ \t]+([.,;:!?])""")

    fun preprocess(text: String): String {
        if (text.isEmpty()) return ""
        return try {
            var t = stripAnsi(text)
            t = dropFences(t)
            t = dropLines(t)
            t = stripUrls(t)
            t = pathsToBasenames(t)
            t = stripInlineMarkdown(t)
            t = stripCitations(t)
            collapseWhitespace(t)
        } catch (e: Exception) {
            text
        } catch (e: StackOverflowError) {
            text
        }
    }

    private fun stripAnsi(text: String) = ANSI_RE.replace(text, "")

    private fun dropFences(text: String): String {
        val t = FENCE_RE.replace(text, "")
        return UNCLOSED_FENCE_RE.replace(t, "")
    }

    private fun isDiffHeader(line: String): Boolean {
        val s = line.trimStart()
        if (HR_RE.containsMatchIn(line)) return false
        return s.startsWith("@@") ||
            (s.startsWith("+++") && s.trim().length > 3) ||
            (s.startsWith("---") && s.trim().length > 3) ||
            s.startsWith("diff --git")
    }

    private fun dropLines(text: String): String {
        val lines = text.split("\n")
        val headerIdx = lines.indices.filter { isDiffHeader(lines[it]) }
        val kept = ArrayList<String>(lines.size)
        for ((i, original) in lines.withIndex()) {
            var line = original
            val s = line.trim()
            if (s.isEmpty()) {
                kept.add(line)
                continue
            }
            val pipes = line.count { it == '|' }
            if (TABLE_SEP_RE.containsMatchIn(line) || pipes >= 2) continue
            if (HR_RE.containsMatchIn(line)) continue
            if (isDiffHeader(line)) continue
            val stripped = line.trimStart()
            if (stripped.startsWith("@@")) continue
            if (stripped[0] == '+' || stripped[0] == '-') {
                if (headerIdx.any { Math.abs(i - it) <= 3 }) continue
                kept.add(line)
                continue
            }
            if (s.all { it in BOX_CHARS || it.isWhitespace() }) continue
            if (pipes == 1) line = line.replace("|", " ")
            kept.add(line)
        }
        return kept.joinToString("\n")
    }

    private fun stripUrls(text: String): String = URL_RE.replace(text) { m ->
        val url = m.value
        if (url.isNotEmpty() && url.last() in URL_TRAIL_PUNCT) url.last().toString() else ""
    }

    private fun basenameToken(token: String): String {
        val m = TOKEN_EDGE_RE.find(token) ?: return token
        val lead = m.groupValues[1]
        val core = m.groupValues[2]
        val trail = m.groupValues[3]
        if ("://" in core) return token
        if ('\\' in core || '/' in core) {
            var final = core.split(PATH_SPLIT_RE).last()
            final = PATH_LINE_RE.replace(final, "")
            return if (PATH_EXT_RE.containsMatchIn(final)) lead + final + trail else token
        }
        if (BARE_FILE_LINE_RE.containsMatchIn(core)) {
            return lead + PATH_LINE_RE.replace(core, "") + trail
        }
        return token
    }

    private fun pathsToBasenames(text: String): String =
        NON_SPACE_RE.replace(text) { basenameToken(it.value) }

    private fun stripInlineMarkdown(text: String): String {
        var t = HEADING_RE.replace(text, "")
        t = HEADING_TRAIL_RE.replace(t, "")
        t = BULLET_RE.replace(t, "")
        t = ORDERED_RE.replace(t, "")
        t = QUOTE_RE.replace(t, "")
        t = t.replace("**", "").replace("__", "")
        return t.replace("`", "")
    }

    private fun isAlnumCp(cp: Int): Boolean {
        if (Character.isLetter(cp)) return true
        val t = Character.getType(cp)
        return t == Character.DECIMAL_DIGIT_NUMBER.toInt() ||
            t == Character.LETTER_NUMBER.toInt() ||
            t == Character.OTHER_NUMBER.toInt()
    }

    private fun stripCitations(text: String): String {
        var t = FOOTNOTE_DEF_RE.replace(text, "")
        t = SUP_DIGIT_RE.replace(t, "")
        t = SUP_OPEN_RE.replace(t, "")
        t = SUP_CLOSE_RE.replace(t, "")
        val afterFoot = t
        t = SUP_RUN_RE.replace(afterFoot) { m ->
            val run = m.value
            val before = afterFoot.substring(0, m.range.first)
            if (SUP23_RE.matches(run) && KEEP_TAIL_RE.containsMatchIn(before)) run else ""
        }
        val afterSup = t
        t = SUB_RUN_RE.replace(afterSup) { m ->
            val before = afterSup.substring(0, m.range.first)
            if (before.isNotEmpty() && isAlnumCp(before.codePointBefore(before.length))) m.value else ""
        }
        t = BRACK_CARET_RE.replace(t, "")
        t = BRACK_NUM_RE.replace(t, "")
        return PUNCT_SPACE_RE.replace(t) { it.groupValues[1] }
    }

    private fun collapseWhitespace(text: String): String {
        val out = ArrayList<String>()
        var blanks = 0
        for (raw in text.split("\n")) {
            val line = WS_RUN_RE.replace(raw, " ").trim()
            if (line.isNotEmpty()) {
                out.add(line)
                blanks = 0
            } else if (out.isNotEmpty() && blanks < 2) {
                out.add(line)
                blanks++
            }
        }
        while (out.isNotEmpty() && out.last().isEmpty()) out.removeAt(out.size - 1)
        return out.joinToString("\n")
    }
}
