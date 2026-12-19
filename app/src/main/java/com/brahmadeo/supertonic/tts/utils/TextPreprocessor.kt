package com.brahmadeo.supertonic.tts.utils

import java.util.regex.Pattern

/**
 * Port of the Windows reader's preprocess.py `preprocess_text` path
 * (markdown / terminal-noise filter run before TTS). `display_text` is not ported.
 *
 * Rules in order: a ANSI, a2 backslash escapes (protected until the end), a3 HTML
 * (comments, tags, entities), b fenced code (``` and ~~~), c whole-line drops (tables,
 * rules, diff, box drawing), d0 links / images / autolinks / reference definitions,
 * d URLs, e paths -> basename, f inline markdown (task lists, headings, bullets,
 * emphasis `*x*` `_x_` `~~x~~`, `foo()` -> foo, `--flag` -> flag), h citations /
 * superscripts, a2' escapes restored, g whitespace collapse.
 *
 * Beyond the Windows original: a2, a3, ~~~ fences, d0 and the emphasis / code-ish parts of f.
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
    // Only a fence that starts a line swallows the rest of the text.
    private val UNCLOSED_FENCE_RE = rx("^[ ]{0,3}```.*$", Pattern.DOTALL or Pattern.MULTILINE)

    // ~~~ is a fence only with an info string AND a closing bare ~~~ line (bare ~~~ = scene break).
    private val TILDE_FENCE_RE = rx(
        "^[ ]{0,3}~~~[ \\t]*[^\\s~][^~\\n]*\\n.*?^[ ]{0,3}~{3,}[ \\t]*$",
        Pattern.DOTALL or Pattern.MULTILINE
    )
    private val TILDE_HR_RE = rx("""^[ \t]*~{3,}[ \t]*$""")
    private val HUNK_RE = rx("""^[ \t]*@@ -\d+(?:,\d+)? \+\d+(?:,\d+)? @@""")

    // Backslash escapes: swapped for private-use placeholders until the end.
    private const val ESC_CHARS = "*_#[]`~><!|"
    private const val ESC_BASE = 0xFDD0 // noncharacters: never in real text, unlike private-use
    private val ESCAPE_RE = rx("""\\([*_#\[\]`~><!|])""")

    private val HTML_COMMENT_RE = rx("<!--.*?-->", Pattern.DOTALL)
    private val HTML_NEWLINE_RE = rx(
        """<br\s*/?>|</(?:p|div|li|h[1-6]|tr|ul|ol|table|blockquote)\s*>""",
        Pattern.CASE_INSENSITIVE
    )
    private val HTML_SPACE_RE = rx("""</t[dh]\s*>""", Pattern.CASE_INSENSITIVE)
    // <sup> is left for the citation rules.
    private val HTML_TAG_RE = rx(
        // Known HTML tag names only, so code generics like Vec<String> or List<T> survive.
        """</?(?:a|abbr|b|blockquote|body|br|caption|center|cite|code|col|colgroup|dd|del|details|""" +
            """dfn|div|dl|dt|em|figcaption|figure|font|footer|h[1-6]|head|header|hr|html|i|img|ins|""" +
            """kbd|label|li|main|mark|nav|ol|p|pre|q|s|samp|section|small|span|strike|strong|sub|""" +
            """summary|table|tbody|td|tfoot|th|thead|time|tr|tt|u|ul|var|wbr)\b(?:\s[^<>]*)?/?>""",
        Pattern.CASE_INSENSITIVE
    )
    private val HTML_ENTITY_RE = rx("""&(#\d{1,7}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z]{2,8});""")
    private val ENTITIES = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "nbsp" to " ", "quot" to "\"", "apos" to "'"
    )

    private const val LINK_DEST =
        """\(\s*(?:<[^>\n]*>|(?:[^()\s]|\([^()\s]*\))*)(?:\s+(?:"[^"\n]*"|'[^'\n]*'))?\s*\)"""
    private val REF_DEF_RE = rx(
        """^[ ]{0,3}\[(?!\^)[^\]\n]+\]:[ \t]*(?:<[^>\n]*>|(?:https?://|mailto:|/|\.{1,2}/|#)\S*)[^\n]*\n?""",
        Pattern.MULTILINE
    )
    private val IMAGE_RE = rx("""!\[([^\]\n]*)\]""" + LINK_DEST)
    private val LINK_RE = rx("""\[([^\]\n]*)\]""" + LINK_DEST)
    private val REF_LINK_RE = rx("""(?<![\w\]])\[([^\]\n]+)\]\[(?:[A-Za-z][^\]\n]*)?\]""")
    private val AUTOLINK_RE = rx("""<[A-Za-z][A-Za-z0-9+.\-]*:[^>\s]+>""")

    private val TASK_RE = rx("""^[ \t]*[-*+][ \t]+\[[ xX]\][ \t]+""", Pattern.MULTILINE)
    private val STRIKE_RE = rx("""~~(?=\S)([^~\n]*?\S)~~""")
    private val STAR_EM_RE = rx("""(?<![\w*/])\*(?![\s*./])([^*\n]*?[^\s*/])\*(?![\w*])""")
    private val UNDER_EM_RE = rx("""(?<![\w/])_(?![\s_])([^_\n]*?[^\s_/])_(?![\w/])""")
    private val EMPTY_CALL_RE = rx("""(?<=\w)\(\)""")
    private val CLI_FLAG_RE = rx("""(?<![^\s(\["'`])--(?=[A-Za-z])""")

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

    private val HEADING_RE = rx("""^[ \t]*#{1,6}[ \t]+""", Pattern.MULTILINE)
    private val HEADING_TRAIL_RE = rx("""[ \t]+#{1,6}[ \t]*$""", Pattern.MULTILINE)
    private val BULLET_RE = rx("""^[ \t]*[-*+][ \t]+""", Pattern.MULTILINE)
    private val QUOTE_RE = rx("""^[ \t]*>+[ \t]?""", Pattern.MULTILINE)
    private val ORDERED_RE = rx("""^[ \t]*\d{1,2}\.[ \t]+""", Pattern.MULTILINE)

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
            t = protectEscapes(t)
            t = stripHtml(t)
            t = dropFences(t)
            t = dropLines(t)
            t = stripLinks(t)
            t = stripUrls(t)
            t = pathsToBasenames(t)
            t = stripInlineMarkdown(t)
            t = stripCitations(t)
            t = restoreEscapes(t)
            collapseWhitespace(t)
        } catch (e: Exception) {
            text
        } catch (e: StackOverflowError) {
            text
        }
    }

    private fun stripAnsi(text: String) = ANSI_RE.replace(text, "")

    private fun protectEscapes(text: String): String {
        if ('\\' !in text) return text
        return ESCAPE_RE.replace(text) { (ESC_BASE + ESC_CHARS.indexOf(it.groupValues[1][0])).toChar().toString() }
    }

    private fun restoreEscapes(text: String): String {
        if (text.none { it.code in ESC_BASE until ESC_BASE + ESC_CHARS.length }) return text
        val sb = StringBuilder(text.length)
        for (c in text) {
            val i = c.code - ESC_BASE
            sb.append(if (i in ESC_CHARS.indices) ESC_CHARS[i] else c)
        }
        return sb.toString()
    }

    private fun decodeEntity(m: MatchResult): String {
        val body = m.groupValues[1]
        if (body[0] != '#') return ENTITIES[body.lowercase()] ?: m.value
        val cp = (if (body.length > 1 && (body[1] == 'x' || body[1] == 'X'))
            body.substring(2).toIntOrNull(16) else body.substring(1).toIntOrNull())
            ?: return m.value
        if (cp == 0 || !Character.isValidCodePoint(cp) || cp in 0xD800..0xDFFF) return m.value
        return String(Character.toChars(cp))
    }

    private fun stripHtml(text: String): String {
        if ('<' !in text && '&' !in text) return text
        var t = HTML_COMMENT_RE.replace(text, "")
        t = HTML_NEWLINE_RE.replace(t, "\n")
        t = HTML_SPACE_RE.replace(t, " ")
        t = HTML_TAG_RE.replace(t, "")
        return HTML_ENTITY_RE.replace(t) { decodeEntity(it) }
    }

    private fun dropFences(text: String): String {
        var t = FENCE_RE.replace(text, "")
        t = UNCLOSED_FENCE_RE.replace(t, "")
        t = t.replace("```", "")
        t = TILDE_FENCE_RE.replace(t, "")
        return t
    }

    private fun stripLinks(text: String): String {
        var t = REF_DEF_RE.replace(text, "")
        t = IMAGE_RE.replace(t) { it.groupValues[1] }
        t = LINK_RE.replace(t) { it.groupValues[1] }
        t = REF_LINK_RE.replace(t) { it.groupValues[1] }
        return AUTOLINK_RE.replace(t, "")
    }

    private fun isHunk(line: String) = HUNK_RE.containsMatchIn(line)

    private fun isLoneDashHeader(line: String): Boolean {
        val s = line.trimStart()
        if (HR_RE.containsMatchIn(line)) return false
        if (!(s.startsWith("+++") || s.startsWith("---")) || s.trim().length <= 3) return false
        // Only a path-like header ("--- a/x.py", "+++ /dev/null"); "--- Chapter 2 ---" is prose.
        val rest = s.substring(3).trim()
        return !rest.contains(' ') && (rest.contains('/') || rest.contains('.'))
    }

    /** Lines that are real diff headers: hunk, `diff --git`, or an adjacent `---`/`+++` pair. */
    private fun diffHeaderIndices(lines: List<String>): List<Int> {
        val out = ArrayList<Int>()
        for (i in lines.indices) {
            val s = lines[i].trimStart()
            val next = if (i + 1 < lines.size) lines[i + 1].trimStart() else ""
            if (isHunk(lines[i]) || s.startsWith("diff --git") ||
                (s.startsWith("---") && s.trim().length > 3 && next.startsWith("+++") && next.trim().length > 3)
            ) out.add(i)
            else if (s.startsWith("+++") && s.trim().length > 3 && i > 0 &&
                lines[i - 1].trimStart().startsWith("---")
            ) out.add(i)
        }
        return out
    }

    private fun isDiffBody(line: String) =
        line.isNotBlank() && (line[0] == '+' || line[0] == '-' || line[0] == ' ' || line.trimStart().startsWith("@@"))

    private fun markDiffLines(lines: List<String>): BooleanArray {
        val drop = BooleanArray(lines.size)
        for (h in diffHeaderIndices(lines)) {
            drop[h] = true
            var j = h + 1
            // Context lines (leading space) continue the run but are kept: they are real text.
            while (j < lines.size && isDiffBody(lines[j])) { if (lines[j][0] != ' ') drop[j] = true; j++ }
            j = h - 1
            while (j >= 0 && h - j <= 3 && lines[j].isNotBlank()) {
                val c = lines[j].trimStart().firstOrNull()
                if (c == '+' || c == '-') drop[j] = true else break
                j--
            }
        }
        return drop
    }

    private fun dropLines(text: String): String {
        val lines = text.split("\n")
        val diffDrop = markDiffLines(lines)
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
            if (HR_RE.containsMatchIn(line) || TILDE_HR_RE.containsMatchIn(line)) continue
            if (diffDrop[i] || isLoneDashHeader(line) || line.trimStart().startsWith("@@")) continue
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
        var t = TASK_RE.replace(text, "")
        t = HEADING_RE.replace(t, "")
        t = HEADING_TRAIL_RE.replace(t, "")
        t = BULLET_RE.replace(t, "")
        t = ORDERED_RE.replace(t, "")
        t = QUOTE_RE.replace(t, "")
        t = t.replace("**", "").replace("__", "")
        t = STRIKE_RE.replace(t) { it.groupValues[1] }
        t = STAR_EM_RE.replace(t) { it.groupValues[1] }
        t = UNDER_EM_RE.replace(t) { it.groupValues[1] }
        t = CLI_FLAG_RE.replace(t, "")
        t = t.replace("`", "")
        return EMPTY_CALL_RE.replace(t, "")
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
            val before = afterFoot.substring(maxOf(0, m.range.first - 4), m.range.first)
            if (SUP23_RE.matches(run) && KEEP_TAIL_RE.containsMatchIn(before)) run else ""
        }
        val afterSup = t
        t = SUB_RUN_RE.replace(afterSup) { m ->
            val before = afterSup.substring(maxOf(0, m.range.first - 2), m.range.first)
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
