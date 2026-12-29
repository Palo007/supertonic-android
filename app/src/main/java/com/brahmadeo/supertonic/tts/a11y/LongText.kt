package com.brahmadeo.supertonic.tts.a11y

/** A copy of one accessibility node, so that the rules below can be tested without a phone. */
class UiNode(
    val text: String = "",
    val box: Box = Box(0, 0, 0, 0),
    val visible: Boolean = true,
    /** A button, or outside web pages (where links are clickable too) anything clickable. */
    val pressable: Boolean = false,
    val editable: Boolean = false,
    /** Scrolls up and down. */
    val scroller: Boolean = false,
    /** Part of its text is selected. */
    val selected: Boolean = false,
    val web: Boolean = false,
    /** [text] is the description of an icon or image, not a text on the screen. */
    val described: Boolean = false,
    val heading: Boolean = false,
    val children: List<UiNode> = emptyList(),
    val ref: Any? = null,
)

/** A text, a control ("Copy", "Like"), a bar of icons or an input field, in document order. */
data class Piece(
    val kind: Kind,
    val text: String,
    val box: Box,
    val para: Int,
    val visible: Boolean = true,
    /** The scrolling containers around it, outermost first. */
    val scrollers: List<UiNode> = emptyList(),
    val selected: Boolean = false,
    val web: Boolean = false,
    val heading: Boolean = false,
    /** The outermost button or pressable row around it, null when there is none. */
    val action: Action? = null,
) {
    data class Action(val id: Int, val box: Box)

    enum class Kind { TEXT, CONTROL, BAR, INPUT }

    val isText get() = kind == Kind.TEXT
}

/**
 * Rules for "To end" and "Section": which text belongs to the block, off-screen parts included, and where it ends.
 * For "To end" a block ends at a row of controls, at a wide bar of icons, at an input field, or where its container cannot scroll further.
 */
object LongText {
    private const val CONTROL_MAX_CHARS = 40
    /** An editor with more text than this holds the text itself; a shorter one is a message field. */
    private const val INPUT_MAX_CHARS = 200
    /** One or two buttons are often inside a text ("Copy" on a code block). */
    private const val CONTROL_ROW = 3
    /** Share buttons between a title and its article do not end the text. */
    private const val MIN_CHARS_BEFORE_END = 200
    /** The time under a chat message. */
    private val TIME = Regex("^\\d{1,2}[:.]\\d{2}(\\s?[AaPp][Mm])?$")
    private const val MAX_OVERLAP = 40
    private const val MAX_CHANGED_TAIL = 3
    private const val NEEDLE_CHARS = 60
    private val SHORT_NEEDLES = listOf(24, 12)
    private val SENTENCE_END = Regex("[.!?\u2026][\"'\u201D\u2019\u00BB)\\]]*$")
    /** The number beside a Like button. */
    private val COUNT = Regex("^[\\d.,\\s]+[KkMmB]?$")

    /**
     * How many icon descriptions a low button as wide as the list has, 0 when it is something else or
     * also has a text. Chats with an assistant put such a bar ("Ran 1 command, Read 2 files") between messages.
     */
    private fun iconsInBar(node: UiNode, scroller: UiNode?): Int {
        if (!node.pressable || node.web || node.text.isNotBlank() || scroller == null || node.box.width * 5 < scroller.box.width * 4) return 0
        fun labels(n: UiNode): List<UiNode> = (if (n.text.isBlank()) emptyList() else listOf(n)) + n.children.flatMap(::labels)
        return labels(node).let { all -> if (all.all { it.described }) all.size else 0 }
    }

    /** Compose shows a button with a text as a plain view with the text and an empty button of the same size in it. */
    private fun isComposeButton(node: UiNode) = node.children.size >= 2 && node.children.any {
        val b = it.box
        it.pressable && it.children.isEmpty() && it.text.isBlank() && b.left == node.box.left && b.right == node.box.right &&
            // One edge can be cut off by the edge of the screen.
            (b.top == node.box.top || b.bottom == node.box.bottom) && b.height * 2 >= node.box.height
    }

    private fun compact(s: String) = s.filterNot { it.isWhitespace() }

    fun flatten(root: UiNode, firstPara: Int = 0): List<Piece> {
        var nextPara = firstPara
        fun visit(node: UiNode, para: Int, outer: List<UiNode>, outerHeading: Boolean, outerAction: Piece.Action?): List<Piece> {
            val heading = outerHeading || node.heading
            val action = outerAction ?: if (node.pressable || isComposeButton(node)) Piece.Action(++nextPara, node.box) else null
            val scrollers = if (node.scroller) outer + node else outer
            // Same paragraph rule as ScreenTextCollector: a node with several children is a paragraph.
            val childPara = if (node.children.size >= 2) ++nextPara else para
            val inner = node.children.flatMap { visit(it, childPara, scrollers, heading, action) }
            val own = node.text.trim()
            val innerText = compact(inner.joinToString("") { it.text })
            fun piece(kind: Piece.Kind, text: String = "") =
                Piece(kind, text, node.box, para, node.visible, scrollers, node.selected, node.web, heading, action)
            if (node.editable && maxOf(own.length, innerText.length) <= INPUT_MAX_CHARS) return listOf(piece(Piece.Kind.INPUT))
            val icons = iconsInBar(node, scrollers.lastOrNull())
            // With one icon it can be a bar that is partly off the screen.
            if (icons > 0) return listOf(piece(if (icons > 1) Piece.Kind.BAR else Piece.Kind.CONTROL))
            if (node.pressable && inner.all { it.isText } && maxOf(own.length, innerText.length) <= CONTROL_MAX_CHARS) {
                return listOf(piece(Piece.Kind.CONTROL))
            }
            val ownCompact = compact(own)
            return when {
                ownCompact.isEmpty() || ownCompact == innerText -> inner
                innerText.isEmpty() -> listOf(piece(Piece.Kind.TEXT, own)) + inner
                // The parent has the whole text, its children only the links in it.
                inner.all { !it.isText || compact(it.text) in ownCompact } ->
                    listOf(piece(Piece.Kind.TEXT, own)) + inner.filterNot { it.isText }
                else -> listOf(piece(Piece.Kind.TEXT, own)) + inner
            }
        }
        return visit(root, nextPara, emptyList(), false, null)
    }

    /** Index of the piece where a tap starts the reading, -1 when there is none. */
    fun startAt(pieces: List<Piece>, x: Int, y: Int): Int {
        val shown = pieces.indices.filter { pieces[it].isText && pieces[it].visible }
        // Only web pages split a paragraph into pieces. Elsewhere the text before it is a heading or a date.
        val blocks = shown.map { TextBlock(pieces[it].text, pieces[it].box, if (pieces[it].web) pieces[it].para else -1 - it) }
        val start = ScreenTextLayout.startIndex(blocks, x, y)
        return shown.getOrElse(start) { -1 }
    }

    /**
     * The piece and the position in its text where [selected] starts. The same words can be on screen
     * more than once: the piece that reports a selection wins, then whole words in the scrolling text.
     */
    fun findSelection(pieces: List<Piece>, selected: String): Pair<Int, Int>? {
        val all = StringBuilder()
        val places = ArrayList<Pair<Int, Int>>()
        pieces.forEachIndexed { i, p ->
            if (p.isText) p.text.forEachIndexed { at, c -> if (!c.isWhitespace()) { all.append(c); places.add(i to at) } }
        }
        val whole = compact(selected)
        // List marks and image descriptions are not in the selected text: then a shorter start has to do.
        val needles = listOf(whole.take(NEEDLE_CHARS), compact(selected.trim().lineSequence().first()).take(NEEDLE_CHARS)) +
            SHORT_NEEDLES.map(whole::take)
        for (needle in needles.distinct().filter { it.isNotEmpty() }) {
            fun isWhole(hit: Int): Boolean {
                val (first, from) = places[hit]
                val (last, to) = places[hit + needle.length - 1]
                val cutsStart = needle.first().isLetterOrDigit() && pieces[first].text.getOrNull(from - 1)?.isLetterOrDigit() == true
                val cutsEnd = needle == whole && needle.last().isLetterOrDigit() && pieces[last].text.getOrNull(to + 1)?.isLetterOrDigit() == true
                return !cutsStart && !cutsEnd
            }
            fun rank(hit: Int): Int {
                val p = pieces[places[hit].first]
                return (if (p.selected) 8 else 0) + (if (p.visible) 4 else 0) + (if (isWhole(hit)) 2 else 0) + (if (p.scrollers.isNotEmpty()) 1 else 0)
            }
            val hits = generateSequence(all.indexOf(needle)) { all.indexOf(needle, it + 1) }.takeWhile { it >= 0 }.toList()
            hits.maxByOrNull(::rank)?.let { return places[it] }
        }
        return null
    }

    /** Chats that grow upwards list the newest message first; [children] of a scroller from top to bottom. */
    fun topToBottom(children: List<UiNode>): List<UiNode> {
        val shown = children.filter { it.visible }
        if (shown.size < 2 || shown.first().box.top <= shown.last().box.top) return children
        return if (shown.size == children.size) children.sortedBy { it.box.top } else children.asReversed()
    }

    /** One text fills the container: scrolling through it shows nothing new for a while. */
    fun isFilledByOneText(pieces: List<Piece>, container: Box): Boolean = pieces.any {
        it.isText && it.visible && minOf(it.box.bottom, container.bottom) - maxOf(it.box.top, container.top) >= container.height * 0.8
    }

    /** The container to scroll for [piece]: the innermost one that is not just a small box in the page. */
    fun containerOf(piece: Piece, windowHeight: Int): UiNode? =
        piece.scrollers.lastOrNull { it.box.height * 5 >= windowHeight * 2 } ?: piece.scrollers.firstOrNull()

    /** Adds what [next] (the same container, scrolled further) has after the end of [read]. */
    fun merge(read: List<Piece>, next: List<Piece>): List<Piece> {
        // Controls after the last text are in [next] again.
        val old = read.dropLastWhile { !it.isText }
        val oldText = old.filter { it.isText }.map { it.text }
        val at = next.indices.filter { next[it].isText }
        for (changed in 0..minOf(MAX_CHANGED_TAIL, oldText.size - 1)) {
            val tail = oldText.dropLast(changed)
            var best = 0
            var bestEnd = -1
            for (end in at.indices) {
                var n = 0
                while (n < MAX_OVERLAP && n <= end && n < tail.size && next[at[end - n]].text == tail[tail.size - 1 - n]) n++
                if (n > best) { best = n; bestEnd = end }
            }
            if (best == 0) continue
            val rest = next.drop(at[bestEnd] + 1)
            if (changed == 0) return old + rest
            // The last pieces are gone or were still growing: keep those that [rest] does not have.
            val cut = old.indices.filter { old[it].isText }[tail.size - 1] + 1
            return old.take(cut) + old.drop(cut).filter { o -> o.isText && rest.none { it.isText && it.text.startsWith(o.text) } } + rest
        }
        val known = oldText.takeLast(MAX_OVERLAP).toSet()
        return read + next.filterNot { it.isText && it.text in known }
    }

    /** [pieces] up to the end of the block, and whether that end was found. */
    fun cut(pieces: List<Piece>): Pair<List<Piece>, Boolean> {
        var chars = 0
        var lastText = ""
        var controls = 0
        var rowStart = 0
        fun upTo(end: Int): Pair<List<Piece>, Boolean> {
            val block = pieces.take(end)
            return block.filterIndexed { i, p -> i == 0 || i < block.size - 1 || !TIME.matches(p.text.trim()) } to true
        }
        fun mayEnd() = chars >= MIN_CHARS_BEFORE_END || SENTENCE_END.containsMatchIn(lastText)
        pieces.forEachIndexed { i, p ->
            when {
                p.kind == Piece.Kind.INPUT || p.kind == Piece.Kind.BAR -> if (chars > 0) return upTo(if (controls > 0) rowStart else i)
                p.kind == Piece.Kind.CONTROL -> {
                    if (controls++ == 0) rowStart = i
                    if (controls >= CONTROL_ROW && mayEnd()) return upTo(rowStart)
                }
                controls > 0 && COUNT.matches(p.text) -> {}
                else -> { controls = 0; chars += p.text.length; lastText = p.text.trim() }
            }
        }
        return pieces to false
    }

    /**
     * The section that starts with the first of [pieces], and whether its end was found. It ends at the next heading,
     * at a button nearly as wide as the page (the choices under a story) and wherever [cut] ends a text.
     * Labels of buttons are left out. A tapped button or row is a section of its own.
     */
    fun section(pieces: List<Piece>, pageWidth: Int): Pair<List<Piece>, Boolean> {
        val own = pieces.first().action
        if (own != null) return pieces.takeWhile { it.action?.id == own.id } to true
        val (block, ended) = cut(pieces)
        val read = ArrayList<Piece>()
        var chars = 0
        var hasBody = false
        /** Wide buttons since the last text. */
        val wide = HashSet<Int>()
        for (p in block) {
            val action = p.action
            if (action != null) {
                if (action.box.width * 5 >= pageWidth * 3) {
                    wide.add(action.id)
                    // One wide button ("Listen to this article") can stand between a title and its text.
                    val done = chars >= MIN_CHARS_BEFORE_END || SENTENCE_END.containsMatchIn(read.last().text.trim())
                    if (done || wide.size > 1) return read to true
                }
                continue
            }
            if (!p.isText) continue
            if (p.heading && hasBody) return read to true
            if (!p.heading) hasBody = true
            wide.clear()
            chars += p.text.length
            read.add(p)
        }
        return read to ended
    }

    /** Text to speak; the first piece is read from [offset]. */
    fun join(pieces: List<Piece>, offset: Int = 0): String =
        ScreenTextLayout.join(pieces.filter { it.isText }.mapIndexed { i, p ->
            TextBlock(if (i == 0) p.text.drop(offset) else p.text, p.box, p.para)
        })
}
