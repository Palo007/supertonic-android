package com.brahmadeo.supertonic.tts.utils

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Ported from supertonic-reader/tests/test_structure.py (regex path only).
 * Skipped (need markdown-it or the Python splitter/preprocess): hash inside a fence,
 * enabled=False, end-to-end split_with_pauses tests.
 */
class LayoutPlannerTest {
    private val a = LayoutPlanner::annotate

    @Test fun fenceLinesNeverJoined() =
        assertEquals("Text\n~~~js\nlet x\n~~~\nafter", a("Text\n~~~js\nlet x\n~~~\nafter"))
    @Test fun headingGetsTwoBlankLines() = assertEquals("# Title\n\n\nBody", a("# Title\nBody"))
    @Test fun headingBlankLinesNotDoubled() = assertEquals("# Title\n\n\nBody", a("# Title\n\n\n\nBody"))
    @Test fun setextHeadingFound() = assertEquals("Title\n=====\n\n\nBody", a("Title\n=====\nBody"))
    @Test fun plainTextLeftAlone() = assertEquals("Just one line.", a("Just one line."))

    @Test fun headingEndsNamesLastLine() =
        assertEquals(setOf(0, 2), LayoutPlanner.headingEnds("# One\nbody\n## Two\n".split("\n")))

    @Test fun wrappedSentenceJoined() =
        assertEquals("a sentence that keeps going over the edge.", a("a sentence that keeps\ngoing over the edge."))

    @Test fun sentenceEndNotJoined() {
        val t = "One sentence.\nAnother line."
        assertEquals(t, a(t))
    }

    @Test fun capitalStartNotJoined() {
        val t = "No full stop here\nBut a capital starts."
        assertEquals(t, a(t))
    }

    @Test fun bulletsNeverJoined() {
        val t = "- bullet one\n- bullet two"
        assertEquals(t, a(t))
    }

    @Test fun quoteNeverJoined() {
        val t = "some words\n> quoted line"
        assertEquals(t, a(t))
    }

    @Test fun wrapJoinStopsAtBlankLine() {
        val t = "some words\n\nand more words"
        assertEquals(t, a(t))
    }

    @Test fun blocksCountNewlines() {
        assertEquals(listOf("a" to 1, "b" to 0), LayoutPlanner.blocks("a\nb"))
        assertEquals(listOf("a" to 2, "b" to 0), LayoutPlanner.blocks("a\n\nb"))
        assertEquals(listOf("a" to 3, "b" to 0), LayoutPlanner.blocks("a\n\n\nb"))
        assertEquals(listOf("a" to 2, "b" to 0), LayoutPlanner.blocks("a  \n   \n  b"))
    }

    @Test fun blocksDropEmptyLines() = assertEquals(listOf("a" to 2), LayoutPlanner.blocks("\n\na\n\n"))

    @Test fun pauseOrdering() {
        assert(LayoutPlanner.PAUSE_SENTENCE < LayoutPlanner.PAUSE_LINE)
        assert(LayoutPlanner.PAUSE_LINE < LayoutPlanner.PAUSE_PARAGRAPH)
        assert(LayoutPlanner.PAUSE_PARAGRAPH < LayoutPlanner.PAUSE_HEADING)
    }

    @Test fun pauseFor() {
        assertEquals(LayoutPlanner.PAUSE_SENTENCE, LayoutPlanner.pauseFor(0), 0f)
        assertEquals(LayoutPlanner.PAUSE_LINE, LayoutPlanner.pauseFor(1), 0f)
        assertEquals(LayoutPlanner.PAUSE_PARAGRAPH, LayoutPlanner.pauseFor(2), 0f)
        assertEquals(LayoutPlanner.PAUSE_HEADING, LayoutPlanner.pauseFor(3), 0f)
        assertEquals(LayoutPlanner.PAUSE_HEADING, LayoutPlanner.pauseFor(7), 0f)
    }

    // Slovak / Android additions

    @Test fun slovakHeadingPlan() = assertEquals(
        listOf("# Nadpis" to 3, "Prvý odsek." to 2, "Druhý odsek." to 0),
        LayoutPlanner.plan("# Nadpis\nPrvý odsek.\n\nDruhý odsek.")
    )

    @Test fun hardWrappedSlovakIsOneBlock() = assertEquals(
        listOf("Toto je dlhá veta, ktorá pokračuje na ďalšom riadku." to 0),
        LayoutPlanner.plan("Toto je dlhá veta, ktorá\npokračuje na ďalšom riadku.")
    )

    @Test fun slovakBulletsTwoBlocks() = assertEquals(
        listOf("- prvá položka" to 1, "- druhá položka" to 0),
        LayoutPlanner.plan("- prvá položka\n- druhá položka")
    )

    @Test fun windowsLineEndingsTreatedAsLf() {
        assertEquals(LayoutPlanner.plan("a\nb\n\nc"), LayoutPlanner.plan("a\r\nb\r\n\r\nc"))
        assertEquals(LayoutPlanner.plan("a\nb"), LayoutPlanner.plan("a\rb"))
        assertEquals("# T\n\n\nBody", LayoutPlanner.annotate("# T\r\nBody"))
    }
}
