package com.brahmadeo.supertonic.tts.utils

/**
 * Layout -> pause length. Pure-Kotlin port of supertonic-reader/structure.py (regex path only).
 *
 * Pauses are carried by runs of newlines: 1 = line break, 2 = blank line, 3+ = heading.
 * [annotate] never removes or rewrites a word; it only adds newlines and joins hard-wrapped lines.
 *
 * Differences from the Python original:
 *  - No markdown-it: headings are found by regex only (ATX "# Title" and setext "Title\n====").
 *    Headings inside quotes/lists and "# comment" inside fenced code are NOT handled.
 *  - No `enabled` flag.
 *  - Android addition: CRLF and lone CR are normalized to LF before anything else.
 */
object LayoutPlanner {
    const val PAUSE_SENTENCE = 1.0f
    const val PAUSE_LINE = 1.6f
    const val PAUSE_PARAGRAPH = 2.5f
    const val PAUSE_HEADING = 3.5f

    // Explicit class instead of \s: Python's \s is Unicode-aware, Java's is ASCII-only by default.
    private const val SP = "[\\s\\p{Z}\\u0085]"

    private val ATX_RE = Regex("^$SP{0,3}#{1,6}($SP|\\z)")
    private val SETEXT_RE = Regex("^$SP{0,3}(=+|-{2,})$SP*\\z")
    private val ENDS_UNIT = Regex("[.!?:;…\"'’”)\\]]$SP*\\z")
    private val LIST_RE = Regex("^$SP{0,3}([-*+]|\\d{1,2}[.)])$SP")
    private val QUOTE_RE = Regex("^$SP{0,3}>")
    // [^\S\n]*\n\s*
    private val RAW_BREAK = Regex("(?:(?!\\n)$SP)*\\n$SP*")

    private fun isSpace(c: Char) =
        Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\u0085'

    private fun isBlank(s: String) = s.all { isSpace(it) }

    private fun normalizeNewlines(text: String) = text.replace("\r\n", "\n").replace('\r', '\n')

    /** Python `" ".join(s.split())`. */
    private fun collapse(s: String): String {
        val sb = StringBuilder()
        var pendingSpace = false
        for (c in s) {
            if (isSpace(c)) {
                pendingSpace = sb.isNotEmpty()
            } else {
                if (pendingSpace) sb.append(' ')
                pendingSpace = false
                sb.append(c)
            }
        }
        return sb.toString()
    }

    internal fun headingEnds(lines: List<String>): Set<Int> {
        val ends = HashSet<Int>()
        for ((i, line) in lines.withIndex()) {
            if (ATX_RE.containsMatchIn(line)) {
                ends.add(i)
            } else if (SETEXT_RE.matches(line) && i > 0 &&
                !isBlank(lines[i - 1]) && !ATX_RE.containsMatchIn(lines[i - 1])
            ) {
                ends.add(i)
            }
        }
        return ends
    }

    private fun isFence(s: String): Boolean {
        val t = s.trimStart { isSpace(it) }
        return t.startsWith("```") || t.startsWith("~~~")
    }

    private fun isWrappedTail(prev: String, line: String): Boolean {
        if (isBlank(prev) || isBlank(line)) return false
        // A fence line must stay on its own line, or the markdown filter (which runs after this)
        // can no longer find the block: "~~~\nafter" would become "~~~ after".
        if (isFence(prev) || isFence(line)) return false
        if (LIST_RE.containsMatchIn(line) || QUOTE_RE.containsMatchIn(line)) return false
        if (ATX_RE.containsMatchIn(line) || SETEXT_RE.matches(line)) return false
        if (ENDS_UNIT.containsMatchIn(prev)) return false
        val first = line.firstOrNull { !isSpace(it) } ?: return false
        return first.isLowerCase()
    }

    /** structure.annotate: headings get exactly two blank lines after them; hard-wrapped lines are joined. Never removes a word. */
    fun annotate(text: String): String {
        if (text.isEmpty()) return text
        val lines = normalizeNewlines(text).split("\n")
        val ends = headingEnds(lines)

        val out = ArrayList<String>()
        var last = -2
        var i = 0
        val n = lines.size
        while (i < n) {
            val line = lines[i]
            if (last == i - 1 && out.isNotEmpty() && (i - 1) !in ends &&
                isWrappedTail(out.last(), line)
            ) {
                out[out.size - 1] = out.last().trimEnd { isSpace(it) } + " " + line.trim { isSpace(it) }
            } else {
                out.add(line)
            }
            last = i

            if (i in ends && !isBlank(line)) {
                var j = i + 1
                while (j < n && isBlank(lines[j])) j++
                out.add("")
                out.add("")
                last = -2
                i = j
                continue
            }
            i++
        }
        return out.joinToString("\n")
    }

    /** structure.blocks: (body with internal whitespace collapsed to single spaces, number of newlines that follow it); empty bodies dropped. */
    fun blocks(text: String): List<Pair<String, Int>> {
        val t = normalizeNewlines(text)
        val out = ArrayList<Pair<String, Int>>()
        fun emit(raw: String, newlines: Int) {
            val body = collapse(raw)
            if (body.isNotEmpty()) out.add(body to newlines)
        }
        var pos = 0
        for (m in RAW_BREAK.findAll(t)) {
            emit(t.substring(pos, m.range.first), m.value.count { it == '\n' })
            pos = m.range.last + 1
        }
        emit(t.substring(pos), 0)
        return out
    }

    /** Pause multiplier for a newline run: 0 -> SENTENCE, 1 -> LINE, 2 -> PARAGRAPH, 3+ -> HEADING. */
    fun pauseFor(newlines: Int): Float = when {
        newlines <= 0 -> PAUSE_SENTENCE
        newlines == 1 -> PAUSE_LINE
        newlines == 2 -> PAUSE_PARAGRAPH
        else -> PAUSE_HEADING
    }

    /** Convenience: blocks(annotate(text)). */
    fun plan(text: String): List<Pair<String, Int>> = blocks(annotate(text))
}
