package com.brahmadeo.supertonic.tts.a11y

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LongTextTest {
    private val box = Box(0, 0, 100, 1000)
    private fun t(s: String, visible: Boolean = true, box: Box = this.box) = UiNode(s, box, visible)
    private fun button(s: String = "") = UiNode(s, box, pressable = true)
    private fun group(vararg c: UiNode, scroller: Boolean = false, pressable: Boolean = false, text: String = "") =
        UiNode(text, box, scroller = scroller, pressable = pressable, children = c.toList())
    private fun texts(p: List<Piece>) = p.filter { it.isText }.map { it.text }
    private fun pieces(vararg c: UiNode) = LongText.flatten(group(*c))
    private val row = arrayOf(button("Copy"), button(), button("Share"))

    @Test fun offScreenTextIsKept() =
        assertEquals(listOf("One.", "Two."), texts(pieces(t("One."), t("Two.", visible = false))))

    @Test fun parentWithTheSameTextIsDropped() =
        assertEquals(listOf("Hello", "world"), texts(pieces(group(t("Hello"), t("world"), text = "Hello world"))))

    @Test fun parentWithMoreTextThanItsLinksWins() =
        assertEquals(listOf("See this page now"), texts(pieces(group(t("this page"), text = "See this page now"))))

    @Test fun endsAtARowOfControls() {
        val (block, ended) = LongText.cut(pieces(t("The answer is yes."), *row, t("Next message")))
        assertEquals(listOf("The answer is yes."), texts(block))
        assertTrue(ended)
    }

    @Test fun controlsInOnePressableRowAreCountedOneByOne() =
        assertTrue(LongText.cut(pieces(t("Done."), group(*row, pressable = true))).second)

    @Test fun countsBesideControlsDoNotBreakTheRow() {
        val (block, ended) = LongText.cut(pieces(t("Done."), button(), t("1.2K"), button(), t("34"), button(), t("Next")))
        assertEquals(listOf("Done."), texts(block))
        assertTrue(ended)
    }

    @Test fun copyButtonOnACodeBlockDoesNotEndTheText() {
        val (block, ended) = LongText.cut(pieces(t("Run this:"), button("Copy"), t("ls"), t("Then stop.")))
        assertEquals(listOf("Run this:", "ls", "Then stop."), texts(block))
        assertFalse(ended)
    }

    @Test fun shareButtonsUnderATitleDoNotEndTheText() =
        assertEquals(listOf("A title", "The article."), texts(LongText.cut(pieces(t("A title"), *row, t("The article."))).first))

    @Test fun endsAtTheMessageField() {
        val field = UiNode("Ask anything", box, editable = true)
        assertEquals(listOf("Hello"), texts(LongText.cut(pieces(t("Hello"), field, t("Menu"))).first))
    }

    @Test fun aLongEditorIsText() {
        val note = "word ".repeat(100).trim()
        assertEquals(listOf(note), texts(pieces(UiNode(note, box, editable = true))))
    }

    @Test fun mergeAddsOnlyWhatIsNew() {
        val read = pieces(t("a"), t("b"), t("c"), button())
        assertEquals(listOf("a", "b", "c", "d"), texts(LongText.merge(read, pieces(t("b"), t("c"), button(), button(), t("d")))))
        assertEquals(1, LongText.merge(read, pieces(t("c"), button())).count { !it.isText })
    }

    @Test fun mergeUsesTheLongestOverlap() =
        assertEquals(listOf("x", "yes", "a", "yes", "b"),
            texts(LongText.merge(pieces(t("x"), t("yes"), t("a"), t("yes")), pieces(t("yes"), t("a"), t("yes"), t("b")))))

    @Test fun mergeWithoutOverlapAddsAll() =
        assertEquals(listOf("a", "b"), texts(LongText.merge(pieces(t("a")), pieces(t("b")))))

    @Test fun mergeReplacesATextThatWasStillGrowing() =
        assertEquals(listOf("a", "b and more", "c"), texts(LongText.merge(pieces(t("a"), t("b")), pieces(t("a"), t("b and more"), t("c")))))

    @Test fun selectionStartsInsideItsPiece() {
        val p = pieces(t("First."), t("One two three."), t("Four."))
        val (piece, offset) = LongText.findSelection(p, "two  three. Four")!!
        assertEquals("two three. Four.", LongText.join(p.drop(piece), offset))
        assertNull(LongText.findSelection(p, "five"))
    }

    @Test fun selectionPrefersTheMatchOnScreen() =
        assertEquals(1, LongText.findSelection(pieces(t("same", visible = false), t("same")), "same")!!.first)

    @Test fun tapStartsAtTheTappedText() {
        val p = pieces(button(), group(t("a", box = Box(0, 0, 100, 20)), button()), group(t("b", box = Box(0, 30, 100, 50)), button()))
        assertEquals("b", p[LongText.startAt(p, 5, 40)].text)
        assertEquals(-1, LongText.startAt(emptyList(), 5, 40))
    }

    @Test fun containerIsNotASmallBoxInThePage() {
        val code = UiNode("", Box(0, 0, 100, 100), scroller = true, children = listOf(t("code")))
        val list = group(code, t("text"), scroller = true)
        assertEquals(list, LongText.containerOf(LongText.flatten(list).first(), 1000))
        assertNull(LongText.containerOf(pieces(t("a"))[0], 1000))
    }

    @Test fun aSelectedWordIsNotFoundInsideAnotherWord() =
        assertEquals(1 to 4, LongText.findSelection(pieces(t("Restart now"), t("The art of it")), "art"))

    @Test fun theNodeWithTheSelectionWins() =
        assertEquals(1, LongText.findSelection(pieces(t("art"), UiNode("art", box, selected = true)), "art")!!.first)

    @Test fun aWordInTheScrollingTextWinsOverTheToolbar() =
        assertEquals(1, LongText.findSelection(pieces(t("Chat"), group(t("Chat with me"), t("b"), scroller = true)), "Chat")!!.first)

    @Test fun selectionAcrossListMarksIsFoundByItsStart() =
        assertEquals(0, LongText.findSelection(pieces(t("The first point"), t("\u2022"), t("the second")), "The first point\nthe second")!!.first)

    @Test fun aChatThatListsTheNewestFirstIsTurnedAround() {
        val old = t("old", box = Box(0, 0, 100, 20))
        val new = t("new", box = Box(0, 30, 100, 50))
        assertEquals(listOf(old, new), LongText.topToBottom(listOf(new, old)))
        assertEquals(listOf(old, new), LongText.topToBottom(listOf(old, new)))
    }

    @Test fun oneTextFillingTheContainer() {
        assertTrue(LongText.isFilledByOneText(pieces(t("long", box = Box(0, -500, 100, 900))), box))
        assertFalse(LongText.isFilledByOneText(pieces(t("short", box = Box(0, 0, 100, 300))), box))
    }

    @Test fun aTapStartsAtTheTextNotAtTheDateAboveIt() {
        fun list(web: Boolean) = pieces(
            UiNode("Today", Box(0, 0, 100, 20), web = web), UiNode("The news", Box(0, 30, 100, 900), web = web))
        assertEquals("The news", list(false).let { it[LongText.startAt(it, 5, 400)].text })
        // On a web page these are two pieces of one paragraph.
        assertEquals("Today", list(true).let { it[LongText.startAt(it, 5, 400)].text })
    }

    @Test fun citationsAreNotRead() =
        assertEquals("One truce. Two talks. A Citation Jet.", LongText.join(pieces(
            t("One truce. Citation reuters.com +1\n\nTwo talks. Citation isp.netscape.co... +1\n\nA Citation Jet."))))

    private fun icon(s: String) = UiNode(s, box, described = true)
    private fun chat(vararg c: UiNode) = LongText.flatten(group(*c, scroller = true))
    private val bar = group(icon("Ran 3 commands,Read 2 files,Thought 1 time"), icon("Show activity details"), pressable = true)

    @Test fun endsAtAWideBarOfIcons() {
        val (block, ended) = LongText.cut(chat(t("I will do this:"), t("Test it"), t("12:11"), bar, t("Next message")))
        assertEquals(listOf("I will do this:", "Test it"), texts(block))
        assertTrue(ended)
    }

    @Test fun aBarPartlyOffTheScreenIsNotRead() {
        val clipped = group(icon("Ran 3 commands,Read 2 files,Thought 1 time"), pressable = true)
        assertEquals(listOf("Hello"), texts(chat(t("Hello"), clipped)))
    }

    @Test fun otherPressableRowsDoNotEndTheText() {
        val link = group(icon("Picture"), icon("Open"), t("A long title of a story that is linked from here"), pressable = true)
        val small = UiNode("", Box(0, 0, 30, 20), pressable = true, children = listOf(icon("Copy"), icon("Expand")))
        for (row in listOf(link, small)) assertFalse(LongText.cut(chat(t("Done."), row, t("More"))).second)
    }

    /** A button as Compose shows it: the text and an empty button of the same size, here with its top cut off. */
    private fun choice(s: String, box: Box = this.box) = UiNode("", box, children = listOf(
        UiNode(s, Box(5, 5, 60, 20)), UiNode("", box.copy(top = box.top + 10), pressable = true)))
    private fun heading(s: String) = UiNode(s, box, heading = true)
    private fun section(from: Int, vararg c: UiNode) = LongText.section(pieces(*c).drop(from), box.width).let { texts(it.first) to it.second }

    @Test fun aSectionEndsAtTheChoicesBelowIt() {
        val long = "Go down to the spring by the old mill and fill all the jugs"
        assertEquals(listOf("The well", "It rained.") to true, section(0, t("The well"), t("It rained."), choice("Climb down"), choice(long)))
        assertEquals(listOf("He says") to true, section(0, t("He says"), choice("Climb down"), choice(long)))
    }

    @Test fun aSectionEndsAtTheNextHeading() =
        assertEquals(listOf("Chapter", "One", "Text", "More") to true,
            section(0, heading("Chapter"), heading("One"), t("Text"), t("More"), heading("Two"), t("Other")))

    @Test fun aSmallButtonDoesNotEndASection() =
        assertEquals(listOf("Run this.", "ls") to false, section(0, t("Run this."), choice("Copy", Box(0, 0, 30, 100)), t("ls")))

    @Test fun aWideButtonUnderATitleDoesNotEndASection() =
        assertEquals(listOf("A title", "The article.") to false, section(0, t("A title"), choice("Listen"), t("The article.")))

    @Test fun aTappedChoiceIsASectionOfItsOwn() =
        assertEquals(listOf("Climb down") to true, section(1, t("It rained."), choice("Climb down"), choice("Tie a knot")))
}
