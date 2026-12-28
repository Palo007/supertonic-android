package com.brahmadeo.supertonic.tts.a11y

data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top

    fun contains(x: Int, y: Int): Boolean = x >= left && x < right && y >= top && y < bottom
}

/**
 * One piece of on-screen text. [para] groups pieces of the same paragraph: on web pages every
 * link and text run is its own node, so a sentence arrives as several pieces with one parent.
 */
data class TextBlock(val text: String, val box: Box, val para: Int = 0)

/**
 * Pure ordering/selection logic for text collected from the screen.
 * Blocks arrive in accessibility-tree (document) order, which is the reading order apps and
 * web pages define; it is kept as is. Sorting by position breaks web text, whose run boxes
 * span several lines.
 */
object ScreenTextLayout {
    private val WS = Regex("\\s+")
    private val SENTENCE_END = Regex("[.!?:\u2026][\"'\u201D\u2019\u00BB)\\]]*$")

    private val FOOTNOTE_WHOLE = Regex("^\\[\\s*(\\d{1,3}|[a-z]|note \\d{1,3})\\s*]$")
    private val FOOTNOTE_INNER = Regex("^(\\d{1,3}|[a-z])$")

    /** The source link after a paragraph in Meta AI: "Citation reuters.com +1". */
    private val CITATION = Regex("\\s*\\bCitation \\S+\\.\\S+( \\+\\d+)?")

    /**
     * Length of a web footnote mark starting at [i] ("[7]" as one block, or "[", "7", "]"
     * as three), 0 when there is none. Footnote marks are skipped when reading.
     */
    internal fun footnoteRun(blocks: List<TextBlock>, i: Int): Int {
        val t = collapse(blocks[i].text)
        if (FOOTNOTE_WHOLE.matches(t)) return 1
        if (t == "[" && i + 2 < blocks.size &&
            FOOTNOTE_INNER.matches(collapse(blocks[i + 1].text)) && collapse(blocks[i + 2].text) == "]"
        ) return 3
        return 0
    }

    /** Footnote run that ends at [i] (inclusive), 0 when there is none. */
    private fun footnoteRunEndingAt(blocks: List<TextBlock>, i: Int): Int {
        if (i >= 0 && footnoteRun(blocks, i) == 1) return 1
        if (i >= 2 && footnoteRun(blocks, i - 2) == 3) return 3
        return 0
    }

    private fun collapse(s: String): String = s.replace(WS, " ").trim()
    private fun compact(s: String): String = s.replace(WS, "")

    private fun Box.encloses(o: Box): Boolean =
        left <= o.left && top <= o.top && right >= o.right && bottom >= o.bottom

    private fun Box.area(): Long = maxOf(0, width).toLong() * maxOf(0, height).toLong()

    /** Drop empty and duplicate blocks; keeps document order. */
    fun order(blocks: List<TextBlock>): List<TextBlock> {
        val cleaned = blocks.mapNotNull {
            val t = collapse(it.text)
            if (t.isEmpty()) null else it.copy(text = t)
        }

        // 1) Same text on parent and child (links, WebView text runs): keep the inner one.
        val deduped = ArrayList<TextBlock>()
        for (i in cleaned.indices) {
            val a = cleaned[i]
            var drop = false
            for (j in cleaned.indices) {
                if (i == j) continue
                val b = cleaned[j]
                if (b.text != a.text || !a.box.encloses(b.box)) continue
                if (a.box != b.box || j < i) { drop = true; break }
            }
            if (!drop) deduped.add(a)
        }

        // 2) Outer block whose text is just its children's texts concatenated.
        val keep = ArrayList<TextBlock>(deduped.size)
        for (i in deduped.indices) {
            val a = deduped[i]
            val sb = StringBuilder()
            var children = 0
            for (j in deduped.indices) {
                if (i == j) continue
                val b = deduped[j]
                if (b.box != a.box && a.box.encloses(b.box)) {
                    sb.append(compact(b.text)); children++
                }
            }
            if (children > 0 && sb.toString() == compact(a.text)) continue
            keep.add(a)
        }
        return keep
    }

    /** Blocks (already ordered) that fall in the dragged area. */
    fun inArea(blocks: List<TextBlock>, area: Box): List<TextBlock> {
        val strict = inAreaStrict(blocks, area)
        if (strict.isNotEmpty()) return strict
        return blocks.filter { b ->
            minOf(b.box.right, area.right) > maxOf(b.box.left, area.left) &&
                minOf(b.box.bottom, area.bottom) > maxOf(b.box.top, area.top)
        }
    }

    private fun inAreaStrict(blocks: List<TextBlock>, area: Box): List<TextBlock> = blocks.filter { b ->
        val bx = b.box
        if (area.contains((bx.left + bx.right) / 2, (bx.top + bx.bottom) / 2)) return@filter true
        val w = minOf(bx.right, area.right) - maxOf(bx.left, area.left)
        val h = minOf(bx.bottom, area.bottom) - maxOf(bx.top, area.top)
        if (w <= 0 || h <= 0) return@filter false
        val total = bx.area()
        total > 0 && w.toLong() * h.toLong() * 2 >= total
    }

    /**
     * Blocks (already ordered) from the start of the tapped paragraph to the end of the screen.
     * A tap on empty space starts at the nearest block below it (or to its right on that line).
     */
    fun fromPoint(blocks: List<TextBlock>, x: Int, y: Int): List<TextBlock> {
        val start = startIndex(blocks, x, y)
        return if (start < 0) emptyList() else blocks.subList(start, blocks.size).toList()
    }

    /** Index of the block where [fromPoint] starts, -1 when there is none. */
    fun startIndex(blocks: List<TextBlock>, x: Int, y: Int): Int {
        var best = -1
        var bestArea = Long.MAX_VALUE
        for (i in blocks.indices) {
            val b = blocks[i].box
            if (b.contains(x, y) && b.area() < bestArea) { best = i; bestArea = b.area() }
        }
        if (best >= 0) {
            // Back up to the first piece of the same paragraph.
            // Footnote marks ("[7]") in between are their own elements; step over them.
            val para = blocks[best].para
            while (best > 0) {
                if (blocks[best - 1].para == para) { best--; continue }
                val run = footnoteRunEndingAt(blocks, best - 1)
                if (run > 0 && best - 1 - run >= 0 && blocks[best - 1 - run].para == para) {
                    best -= run + 1
                    continue
                }
                break
            }
        } else {
            var bestKey: Pair<Int, Int>? = null
            for (i in blocks.indices) {
                val b = blocks[i].box
                val sameRowRight = b.top <= y && y < b.bottom && b.left >= x
                if (!sameRowRight && b.top < y) continue
                val key = (if (sameRowRight) y else b.top) to b.left
                if (bestKey == null || key.first < bestKey.first ||
                    (key.first == bestKey.first && key.second < bestKey.second)) {
                    bestKey = key; best = i
                }
            }
        }
        return best
    }

    /**
     * Text to speak. Pieces of one paragraph are joined with a space; a new paragraph, or a
     * finished sentence that continues on a new line, starts a new line (a layout pause).
     */
    fun join(blocks: List<TextBlock>): String {
        val sb = StringBuilder()
        var prev: TextBlock? = null
        var i = 0
        while (i < blocks.size) {
            val run = footnoteRun(blocks, i)
            if (run > 0) { i += run; continue }
            val b = blocks[i++]
            val t = collapse(b.text.replace(CITATION, ""))
            if (t.isEmpty()) continue
            val p = prev
            if (p != null) {
                val newLine = b.para != p.para ||
                    (SENTENCE_END.containsMatchIn(p.text) && b.box.top >= p.box.bottom - LINE_TOLERANCE)
                when {
                    newLine -> sb.append('\n')
                    // Web text runs split at punctuation: "nižšie" + ")" must not become "nižšie )".
                    t[0] in NO_SPACE_BEFORE || p.text.last() in NO_SPACE_AFTER -> {}
                    else -> sb.append(' ')
                }
            }
            sb.append(t)
            prev = b.copy(text = t)
        }
        // A selection can start mid-sentence right after a comma; don't read the stray mark.
        return sb.toString().trimStart { it.isWhitespace() || it in LEADING_JUNK }
    }

    private const val LINE_TOLERANCE = 4
    private const val LEADING_JUNK = ".,;:)]}\u2026\u00BB\u201D\u2019-\u2013\u2014"
    private const val NO_SPACE_BEFORE = ".,;:!?)]}\u2026\u00BB\u201D\u2019"
    private const val NO_SPACE_AFTER = "([{\u00AB\u201E\u201C"
}
