package com.brahmadeo.supertonic.tts.utils

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Port of tests/test_preprocess.py. The enabled=False bypass test is skipped
 * (the Kotlin API has no `enabled` flag; the caller decides whether to call it).
 */
class TextPreprocessorTest {

    private fun p(s: String) = TextPreprocessor.preprocess(s)
    private fun eq(expected: String, input: String) = assertEquals(expected, p(input))

    // rule a
    @Test fun codeGenericsSurviveHtmlStripping() {
        eq("Use Vec<String> and List<T> here", "Use Vec<String> and List<T> here")
        eq("a bold word", "a <b>bold</b> word")
    }

    @Test fun ansi() {
        eq("Bold text", "\u001b[1mBold\u001b[0m text")
        eq("Green plain", "\u001b[32;1mGreen\u001b[0m plain")
        eq("ab", "a\u001b[?25lb")
    }

    // rule b
    @Test fun fences() {
        eq("Hello\n\nWorld", "Hello\n```python\nprint(1)\n```\nWorld")
        eq("", "```py\ncode\n```")
        eq("before\n\nafter", "before\n```js\nconst x = 1;\n```\nafter")
    }

    // rule c
    @Test fun tablesAndRules() {
        eq("intro\nmore", "intro\n| --- | --- |\nmore")
        eq("intro\nmore", "intro\n| a | b |\nmore")
        eq("cat file grep x", "cat file | grep x")
        eq("a\nb", "a\n---\nb")
        eq("a\nb", "a\n***\nb")
        eq("a\nb", "a\n===\nb")
    }

    @Test fun diffs() {
        eq("context kept", "@@ -1,3 +1,3 @@\n-old line\n+new line\n context kept")
        eq("kept", "diff --git a/f.py b/f.py\n--- a/f.py\n+++ b/f.py\nkept")
        eq("-5 °C", "-5 °C")
        eq("+421 901", "+421 901")
    }

    @Test fun boxDrawing() = eq("a\nb", "a\n─────┼─────\nb")

    // rule d
    @Test fun urls() {
        eq("see now", "see http://x.io now")
        eq("Visit for more", "Visit https://example.com/a.b for more")
        eq("Go to. Next", "Go to http://x.io. Next")
    }

    // rule e
    @Test fun paths() {
        eq("app.py", "C:\\src\\app.py")
        eq("parser.ts", "src/utils/parser.ts")
        eq("app.py", "app.py:298")
        eq("parser.ts", "parser.ts:10:5")
        eq(
            "file at Dev_Description_Quick_Filter.html done",
            "file at `C:\\Users\\alice\\Downloads\\5.23\\Dev_Description_Quick_Filter.html` done"
        )
        eq("see parser.ts now", "see `src/utils/parser.ts` now")
        eq("see app.py now", "see `app.py:298` now")
        eq("hi x b.py", "**hi** `x` C:\\a\\b.py http://x.io")
    }

    // rule f
    @Test fun inlineMarkdown() {
        eq("bold", "**bold**")
        eq("under", "__under__")
        eq("Title", "## Title")
        eq("item", "- item")
        eq("item", "* item")
        eq("item", "1. item")
        eq("code", "`code`")
    }

    // rule g
    @Test fun whitespace() {
        eq("a b c", "a   b\t\tc")
        eq("a\n\nb", "a\n\nb")
        eq("a\n\n\nb", "a\n\n\nb")
        eq("a\n\n\nb", "a\n\n\n\n\n\nb")
        eq("a", "\n\na\n\n")
        eq("", "")
        eq("", "   \n  ")
    }

    @Test fun falsePositivePassthrough() {
        val cases = listOf(
            "and/or", "2024/05/01", "1/2", "24/7", "w/o", "3.14 is pi",
            "2024. Bol to dobrý rok", "2024 was a good year", "-5 °C bolo ráno",
            "+421 901 234 567", "Dobrý deň, ako sa máte?",
            "Príliš žltý kôň úpel ďábelské ódy."
        )
        for (s in cases) assertEquals("passthrough changed: $s", s, p(s))
    }

    // rule h
    @Test fun citations() {
        eq("Slovensko", "Slovensko\u00b9\u00b2")
        eq("ab", "a<sup>1</sup>b")
        eq("", "<SUP ID=x>2</SUP>")
        eq("ab", "a<SUP\nID=x>2</SUP>b")
        eq("5th", "5<sup>th</sup>")
        eq("a stray", "a<sup> stray")
        eq("a b", "a</sup> b")
        eq("Slovensko", "Slovensko[1]")
        eq("Slovensko", "Slovensko [1]")
        eq("a", "a[0]")
        eq("xy", "x[^1]y")
        eq("after def", "[^1]: definition here\nafter def\n")
        eq("veta.", "veta[1].")
        eq("[2026]", "[2026]")
        eq("[1,2]", "[1,2]")
        eq("[text]", "[text][1]")
        eq("see now", "see [404] now")
        eq("a", "a[12]")
        eq("item", "[1] item")
        eq("1,2", "<sup>1,2</sup>")
    }

    @Test fun unitsAndFormulasSurvive() {
        eq("m\u00b2", "m\u00b2")
        eq("M\u00b2", "M\u00b2")
        eq("km\u00b2", "km\u00b2")
        eq("E=mc\u00b2", "E=mc\u00b2")
        eq("H\u2082O", "H\u2082O")
        eq("H\u2082\u2080", "H\u2082\u2080")
        eq("x", "x\u2074")
        eq("\u00b5m", "\u00b5m\u00b2")
    }

    @Test fun citationNoRegress() {
        for (s in listOf("[TODO]", "\u00aa", "\u00ba", "\u2071", "t\u00e2che\u02b0word")) eq(s, s)
    }

    @Test fun fragmentsNeverThrow() {
        for (s in listOf("", " ", "\n", "```", "|", "```\n", "\u001b", "@@", "-", "\uD835")) p(s)
        eq("", "```unclosed code")
    }

    // ---- extended filters (beyond the Windows original) ----

    @Test fun linksAndImages() {
        eq("See the docs for more.", "See [the docs](https://example.com/docs) for more.")
        eq("alt text", "![alt text](img.png)")
        eq("alt", "[![alt](a.png)](https://x.io/p_(1))")
        eq("a b", "a [b](<http://x.io/a b> \"title\")")
        eq("the docs", "[the docs][ref]")
        eq("the docs", "[the docs][]")
        eq("arr[i][j]", "arr[i][j]")
        eq("see now", "see <https://x.y> now")
        eq("a\nb", "a\n[1]: https://example.com/x \"T\"\n[ref]: http://x.io\nb")
        eq("[TODO]", "[TODO]")
    }

    @Test fun htmlTagsAndEntities() {
        eq("a\nb", "a<br>b")
        eq("a\nb", "a<br/>b")
        eq("x\ny", "<p>x</p>y")
        eq("x", "<b>x</b>")
        eq("x", "<div class=\"a\">x</div>")
        eq("a < b > c", "a < b > c")
        eq("x<5", "x<5")
        eq("a & b < c > d \"q\" 'z' e f", "a &amp; b &lt; c &gt; d &quot;q&quot; &#39;z&#39; e&nbsp;f")
        eq("&lt;b&gt;", "&amp;lt;b&amp;gt;")
        eq("a b", "a <!-- hidden\nnote --> b")
        eq("&bogus;", "&bogus;")
    }

    @Test fun emphasis() {
        eq("an emph word", "an *emph* word")
        eq("an italic word", "an _italic_ word")
        eq("a struck b", "a ~~struck~~ b")
        eq("both", "***both***")
        eq("snake_case_name", "snake_case_name")
        eq("2 * 3 * 4", "2 * 3 * 4")
        eq("a*b", "a*b")
        eq("a*b*c", "a*b*c")
        eq("use *.kt and *.java", "use *.kt and *.java")
        eq("*.kt", "lib/*.kt")
        eq("_private_var", "_private_var")
        eq("x (emph), ok", "x (*emph*), ok")
    }

    @Test fun tildeFencesAndTaskLists() {
        eq("a\n\nb", "a\n~~~\ncode\n~~~\nb".replaceFirst("~~~", "~~~sh"))
        eq("a\n~~~sh\nunclosed", "a\n~~~sh\nunclosed")
        eq("todo\ndone", "- [ ] todo\n- [x] done")
        eq("todo", "* [X] todo")
    }

    @Test fun escapes() {
        eq("*not emph* # tag _x_", "\\*not emph\\* \\# tag \\_x\\_")
        eq("snake_case", "snake\\_case")
        eq("app.py", "C:\\src\\app.py")
    }

    @Test fun codeish() {
        eq("call getUserName now", "call getUserName() now")
        eq("call getUserName now", "call `getUserName()` now")
        eq("f(x) and ()", "f(x) and ()")
        eq("run verbose", "run --verbose")
        eq("a -- b", "a -- b")
        eq("x--", "x--")
        eq("a--b", "a--b")
        eq("use (dry-run", "use (--dry-run")
    }

    @Test fun wholeDocument() {
        val doc = listOf(
            "# Title",
            "",
            "Intro with **bold** and [a link](https://x.io).",
            "",
            "```kotlin",
            "Uppercase line",
            "val x = 1;",
            "```",
            "",
            "~~~text",
            "Another Body;",
            "~~~",
            "",
            "diff --git a/x b/x",
            "--- a/x",
            "+++ b/x",
            "@@ -1 +1 @@",
            "-old",
            "+new",
            "",
            "",
            "",
            "| a | b |",
            "|---|---|",
            "| 1 | 2 |",
            "",
            "- first",
            "- [ ] second",
            "",
            "Done."
        ).joinToString("\n")
        val out = p(doc)
        for (bad in listOf("Uppercase", "val x", "Another", "-old", "+new", "|", "@@", "---", "~~~", "```")) {
            assertEquals("leaked '$bad' in: $out", false, out.contains(bad))
        }
        for (good in listOf("Title", "Intro with bold and a link.", "first", "second", "Done.")) {
            assertEquals("missing '$good' in: $out", true, out.contains(good))
        }
    }

    @Test fun tildeSceneBreaksKeepProse() {
        eq("Before.\n\n\nAfter.\n\n\nEnd.", "Before.\n\n~~~\n\nAfter.\n\n~~~\n\nEnd.")
        eq("Rest stays.", "~~~\nRest stays.")
        eq("Hello\n\nWorld", "Hello\n~~~python\nprint(1)\n~~~\nWorld")
        eq("Hello\n\nWorld", "Hello\n~~~ js\nx()\n~~~\nWorld")
    }

    @Test fun inlineBackticksKeepRest() {
        eq("Use to start a fence. More text.", "Use ``` to start a fence. More text.")
        eq("Hello", "Hello\n```\ncode never closed")
    }

    @Test fun dashDialogueNotDiff() {
        eq("--- Chapter 2 ---\nHello, he said.\nHi, she said.\nNarration.",
            "--- Chapter 2 ---\n- Hello, he said.\n- Hi, she said.\nNarration.")
    }

    @Test fun dashedProseLinesKept() {
        eq("+++ Breaking news +++", "+++ Breaking news +++")
        eq("Intro", "Intro\n--- a/x.py\n+++ b/x.py\n@@ -1 +1 @@\n-old\n+new")
    }

    @Test fun longRealDiffDropped() {
        val body = (1..10).joinToString("\n") { if (it % 2 == 0) "+new line $it" else "-old line $it" }
        eq("Before.\n\n\nAfter.", "Before.\n\n--- a/x.kt\n+++ b/x.kt\n@@ -1,10 +1,10 @@\n$body\n\nAfter.")
        eq("Before.\n\n\nAfter.", "Before.\n\ndiff --git a/x b/x\n@@ -1 +1 @@\n-a\n+b\n\nAfter.")
    }

    @Test fun blankLineBeforeListKept() {
        eq("Para one.\n\nitem", "Para one.\n\n- item")
        eq("Para one.\n\nquote", "Para one.\n\n> quote")
        eq("Para one.\n\nTitle", "Para one.\n\n# Title")
        eq("Para one.\n\nfirst", "Para one.\n\n1. first")
    }

    @Test fun superscriptsLinearTime() {
        val unit = "Water is H\u2082O and a note\u00b9 here. "
        val sb = StringBuilder()
        while (sb.length < 200_000) sb.append(unit)
        val text = sb.toString()
        p(text.take(2000))
        val t0 = System.nanoTime()
        val out = p(text)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(true, out.contains("H\u2082O"))
        assertEquals("took ${ms}ms", true, ms < 300)
    }
}
