package com.brahmadeo.supertonic.tts.a11y

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTextLayoutTest {
    private fun b(t: String, l: Int, tp: Int, r: Int, bt: Int, para: Int = 0) = TextBlock(t, Box(l, tp, r, bt), para)
    private fun texts(l: List<TextBlock>) = l.map { it.text }

    @Test fun blankDropped() =
        assertEquals(listOf("a"), texts(ScreenTextLayout.order(listOf(b("  ", 0, 0, 10, 10), b(" a ", 0, 20, 10, 30)))))

    @Test fun parentChildSameTextKeepsInner() {
        val out = ScreenTextLayout.order(listOf(b("Hello", 0, 0, 100, 100), b("Hello", 10, 10, 50, 30)))
        assertEquals(listOf(Box(10, 10, 50, 30)), out.map { it.box })
    }

    @Test fun concatenatedParentDropped() {
        val out = ScreenTextLayout.order(listOf(
            b("Hello world", 0, 0, 200, 20),
            b("Hello", 0, 0, 90, 20),
            b("world", 100, 0, 200, 20),
        ))
        assertEquals(listOf("Hello", "world"), texts(out))
    }

    @Test fun orderKeepsInputOrder() {
        val out = ScreenTextLayout.order(listOf(
            b("lower", 0, 100, 50, 120),
            b("right", 100, 2, 150, 22),
            b("left", 0, 0, 50, 20),
        ))
        assertEquals(listOf("lower", "right", "left"), texts(out))
    }

    private val blocks = listOf(
        b("one", 0, 0, 100, 20, 1),
        b("two", 0, 30, 100, 50, 2),
        b("three", 0, 60, 100, 80, 3),
    )

    @Test fun inAreaCenterInside() {
        assertEquals(listOf("two"), texts(ScreenTextLayout.inArea(blocks, Box(40, 35, 60, 45))))
    }

    @Test fun inAreaHalfOverlap() {
        assertEquals(listOf("two"), texts(ScreenTextLayout.inArea(blocks, Box(0, 30, 100, 40))))
    }

    @Test fun inAreaOutside() {
        assertTrue(ScreenTextLayout.inArea(blocks, Box(200, 200, 300, 300)).isEmpty())
    }

    @Test fun fromPointInside() =
        assertEquals(listOf("two", "three"), texts(ScreenTextLayout.fromPoint(blocks, 10, 40)))

    @Test fun fromPointBetween() =
        assertEquals(listOf("two", "three"), texts(ScreenTextLayout.fromPoint(blocks, 10, 25)))

    @Test fun fromPointBelowAll() =
        assertTrue(ScreenTextLayout.fromPoint(blocks, 10, 500).isEmpty())

    @Test fun fromPointPrefersSmallest() {
        val l = listOf(b("outer", 0, 0, 200, 200, 1), b("inner", 10, 10, 50, 50, 2))
        assertEquals(listOf("inner"), texts(ScreenTextLayout.fromPoint(l, 20, 20)))
    }

    @Test fun joinCollapsesWhitespace() =
        assertEquals("a b\nc d", ScreenTextLayout.join(listOf(b("a \n  b", 0, 0, 1, 1, 1), b("c\t d", 0, 0, 1, 1, 2))))

    @Test fun inAreaFallsBackToAnyIntersection() {
        val l = listOf(b("para", 0, 0, 100, 100))
        assertEquals(listOf("para"), texts(ScreenTextLayout.inArea(l, Box(0, 0, 100, 10))))
    }

    @Test fun inAreaFallbackNotUsedWhenStrictMatches() {
        val l = listOf(b("small", 0, 0, 10, 10), b("big", 0, 50, 100, 150))
        assertEquals(listOf("small"), texts(ScreenTextLayout.inArea(l, Box(0, 0, 10, 10))))
    }

    @Test fun fromPointSameRowToTheRight() {
        val l = listOf(b("a", 0, 0, 40, 20), b("b", 60, 0, 100, 20), b("c", 0, 30, 100, 50))
        assertEquals(listOf("b", "c"), texts(ScreenTextLayout.fromPoint(l, 50, 10)))
    }

    @Test fun fromPointBacksUpToParagraphStart() {
        val l = listOf(
            b("before", 0, 0, 100, 20, para = 1),
            b("start", 0, 30, 50, 50, para = 2),
            b("mid", 50, 30, 100, 50, para = 2),
            b("tapped", 0, 60, 100, 80, para = 2),
            b("next", 0, 90, 100, 110, para = 3),
        )
        assertEquals(listOf("start", "mid", "tapped", "next"), texts(ScreenTextLayout.fromPoint(l, 10, 70)))
    }

    @Test fun fromPointEmptySpacePicksClosestBelowNotListOrder() {
        val l = listOf(b("far", 0, 200, 100, 220), b("near", 0, 100, 100, 120))
        assertEquals(listOf("near"), texts(ScreenTextLayout.fromPoint(l, 10, 90)))
    }

    @Test fun joinSameParaUsesSpace() =
        assertEquals("a b", ScreenTextLayout.join(listOf(b("a", 0, 0, 10, 20, 1), b("b", 10, 0, 20, 20, 1))))

    @Test fun joinNewParaUsesNewline() =
        assertEquals("a\nb", ScreenTextLayout.join(listOf(b("a", 0, 0, 10, 20, 1), b("b", 10, 0, 20, 20, 2))))

    @Test fun joinSentenceEndOnNextLineUsesNewline() =
        assertEquals("One.\nTwo", ScreenTextLayout.join(listOf(b("One.", 0, 0, 100, 20, 1), b("Two", 0, 20, 100, 40, 1))))

    @Test fun joinCommaOnNextLineUsesSpace() =
        assertEquals("One, Two", ScreenTextLayout.join(listOf(b("One,", 0, 0, 100, 20, 1), b("Two", 0, 20, 100, 40, 1))))

    @Test fun joinSentenceEndOnSameLineUsesSpace() =
        assertEquals("One. Two", ScreenTextLayout.join(listOf(b("One.", 0, 0, 50, 20, 1), b("Two", 50, 0, 100, 20, 1))))

    @Test fun joinSkipsFootnoteMarks() {
        val l = listOf(
            b("obyvateľov,", 0, 0, 100, 10, 1), b("[", 100, 0, 105, 10, 2), b("7", 105, 0, 110, 10, 2),
            b("]", 110, 0, 115, 10, 2), b("pričom", 0, 12, 50, 22, 1), b("[8]", 50, 12, 60, 22, 3), b("kraj.", 60, 12, 90, 22, 1)
        )
        assertEquals("obyvateľov, pričom kraj.", ScreenTextLayout.join(l))
    }

    @Test fun joinNoSpaceBeforeClosingPunctuation() {
        val l = listOf(b("pozri (", 0, 0, 50, 10, 1), b("nižšie", 50, 0, 90, 10, 1), b(") je", 90, 0, 120, 10, 1))
        assertEquals("pozri (nižšie) je", ScreenTextLayout.join(l))
    }

    @Test fun fromPointBacksUpOverFootnote() {
        val l = listOf(
            b("intro", 0, 0, 100, 10, 9),
            b("Bratislava je", 0, 20, 100, 30, 1), b("[6]", 100, 20, 110, 30, 2), b("hlavné mesto", 0, 32, 100, 42, 1)
        )
        assertEquals(listOf("Bratislava je", "[6]", "hlavné mesto"), texts(ScreenTextLayout.fromPoint(l, 10, 35)))
    }

    @Test fun joinDropsLeadingPunctuation() =
        assertEquals("zahŕňajúci okrem", ScreenTextLayout.join(listOf(b(", zahŕňajúci okrem", 0, 0, 100, 10, 1))))
}
