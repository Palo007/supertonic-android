package com.brahmadeo.supertonic.tts.utils

import android.content.Context
import android.graphics.RectF
import android.util.Log
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.PDFTextStripperByArea
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeFilter
import org.jsoup.select.NodeFilter.FilterResult
import org.readium.adapter.pdfium.document.PdfiumDocumentFactory
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.use
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

class EbookParser(private val context: Context) {

    private val httpClient = DefaultHttpClient()
    private val assetRetriever = AssetRetriever(context.contentResolver, httpClient)
    private val publicationOpener = PublicationOpener(
        DefaultPublicationParser(context, httpClient, assetRetriever, PdfiumDocumentFactory(context))
    )

    init {
        // PDFBox reads its glyph names from the assets. After a process restart this can be the first screen or service.
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    /** The caller closes the publication. */
    suspend fun openPublication(file: File): Result<Publication> = withContext(Dispatchers.IO) {
        try {
            val asset = assetRetriever.retrieve(file).getOrElse { throw Exception("Failed to retrieve asset: ${it.message}") }
            try {
                Result.success(
                    publicationOpener.open(asset, allowUserInteraction = false)
                        .getOrElse { throw Exception("Failed to open publication: ${it.message}") }
                )
            } catch (e: Exception) {
                asset.close()
                throw e
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        private const val TAG = "EbookParser"
        const val FN_MARK = "\u2060FN%d\u2060"
        private val FN_MARK_REGEX = Regex("\u2060FN(\\d+)\u2060")
        private val SENTENCE_SPLIT_PATTERN = Pattern.compile("([.!?]['\"”)}\\]]?(?:\\u2060FN\\d+\\u2060)*)\\s+")
        private val WHITESPACE = Regex("\\s+")
        private val SPACE_BEFORE_PUNCTUATION = Regex("\\s+([.,;:!?])")
        private val BLOCK_TAGS = setOf("p", "div", "li", "h1", "h2", "h3", "h4", "h5", "h6")

        private const val NOTE_REF_SELECTOR = "a[epub\\:type~=noteref], a[role=doc-noteref], a[class*=noteref], a[class*=footnote], " +
            "a[class*=fnanchor], a[class*=fn-ref], a[class*=pginternal], sup > a[href*=#]"
        private val NOTE_REF_TEXT = Regex("\\[?\\d+\\]?|[ivxlcdm]+|[*†‡§]")
        private const val NOTE_SELECTOR =
            "li[id], aside[id], div[class*=footnote], p[class*=footnote], [epub\\:type~=footnote], [role=doc-footnote]"
        private val BACKLINK_TEXT = Regex("[↩↑^]|.*(?:back|return).*|^\\[?\\d+\\]?$|back to note.*", RegexOption.IGNORE_CASE)
        private val NOTE_LABEL = Regex("^(?:(?:\\[?\\d+\\]?|\\(\\d+\\)|[\\p{L}\\d]+)[.:)]|Footnote:?)\\s*")

        /** What a citation is made of. If hardly any words are left without it, the note is only a citation. */
        private val CITATION_PARTS = listOf(
            Regex("https?://\\S+|www\\.\\S+|doi:\\S+|doi\\.org/\\S+"), // URLs
            Regex("\\b10\\.\\d{4,9}/[-._;()/:A-Za-z0-9]+\\b"), // DOIs
            Regex("(?i)\\b(?:vol|vols|no|nos|pp|p|pages?|ch|chap|chapter)\\.?\\s*\\d+[-–—\\d]*\\b"), // volume, issue, page: "pp. 12-15", "vol. 2", "no. 1"
            Regex("\\b\\d+:\\s*\\d+[-–—\\d]*\\b"), // "52: 1199-226"
            Regex("(?i)\\b(?:ibid|op\\.?\\s*cit|loc\\.?\\s*cit|cf|et\\s+al|eds?|see\\s+also|see|in|trans|repr|pub|press|publisher)\\.?\\b"), // common citation terms
            Regex("\\b(?:1[5-9]\\d{2}|20\\d{2})[a-z]?\\b"), // years from 1500 on
            Regex("[0-9\\p{Punct}\\s\\u2018\\u2019\\u201C\\u201D—–-]+") // other numbers and punctuation
        )

        /**
         * Ids of the notes that were already read with the text, by book and file. Shared and not tied to a [Publication],
         * because the chapter list and the playback service each open the book themselves.
         */
        private val readNotes = ConcurrentHashMap<String, MutableSet<String>>()

        private fun readNotesIn(publication: Publication, file: Link): MutableSet<String> {
            val book = publication.metadata
            return readNotes.getOrPut("${book.identifier}|${book.title}|${file.href}") { ConcurrentHashMap.newKeySet() }
        }

        fun getRelativePath(urlOrPath: String): String {
            var path = if (urlOrPath.contains("://")) {
                urlOrPath.substringAfter("://").substringAfter('/', "")
            } else {
                urlOrPath
            }
            val lowerPath = path.lowercase()
            val epubIdx = lowerPath.indexOf(".epub/")
            if (epubIdx != -1) {
                path = path.substring(epubIdx + 6)
            } else {
                val zipIdx = lowerPath.indexOf(".zip/")
                if (zipIdx != -1) {
                    path = path.substring(zipIdx + 5)
                }
            }
            path = path.substringBefore('?').substringBefore('#')
            return path.trim('/')
        }

        fun pathsMatch(path1: String, path2: String): Boolean {
            val p1 = getRelativePath(path1)
            val p2 = getRelativePath(path2)
            return p1 == p2 || p1.endsWith("/$p2") || p2.endsWith("/$p1")
        }

        fun resolveRelativePath(basePath: String, relativeHref: String): String {
            val cleanRel = relativeHref.substringBefore('#').substringBefore('?')
            if (cleanRel.isEmpty()) return basePath.substringBefore('#')
            
            val baseDir = if (basePath.contains('/')) basePath.substringBeforeLast('/') else ""
            val combined = if (baseDir.isNotEmpty()) "$baseDir/$cleanRel" else cleanRel
            
            val parts = combined.split('/')
            val stack = mutableListOf<String>()
            for (part in parts) {
                when (part) {
                    "", "." -> {}
                    ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                    else -> stack.add(part)
                }
            }
            return stack.joinToString("/")
        }

        fun isCitationOnly(text: String): Boolean {
            val rest = CITATION_PARTS.fold(text) { left, part -> left.replace(part, " ") }
            return rest.split(WHITESPACE).count { it.length >= 3 && it.any(Char::isLetter) } <= 3
        }

        fun splitParagraphIntoSentences(text: String): List<String> {
            val matcher = SENTENCE_SPLIT_PATTERN.matcher(text)
            val sentences = mutableListOf<String>()
            var last = 0
            while (matcher.find()) {
                val s = text.substring(last, matcher.end()).trim()
                if (s.isNotEmpty()) {
                    sentences.add(s)
                }
                last = matcher.end()
            }
            if (last < text.length) {
                val s = text.substring(last).trim()
                if (s.isNotEmpty()) {
                    sentences.add(s)
                }
            }
            return if (sentences.isEmpty()) listOf(text) else sentences
        }

        fun cleanFootnoteElement(el: Element): String? {
            val copy = el.clone()

            // Remove backlinks
            copy.select("a[href*=#], a[epub\\:type~=backlink], a[role=doc-backlink], [class*=backlink], [class*=return]").forEach { a ->
                val aText = a.text().trim()
                if (aText.length <= 4 || aText.matches(BACKLINK_TEXT)) a.remove()
            }

            // Remove footnote labels / sups
            copy.select("sup, .fn-number, .footnote-number, .label, .fnanchor, .noteref").remove()

            return copy.text().trim().replaceFirst(NOTE_LABEL, "").trim().ifBlank { null }
        }

        fun weaveFootnotesIntoParagraphs(
            rawText: String,
            notesMap: Map<Int, String>,
            mode: FootnoteMode
        ): String {
            val outBlocks = mutableListOf<String>()

            for (para in cleanLines(rawText)) {
                if (!para.contains("\u2060FN")) {
                    outBlocks.add(para)
                    continue
                }

                for (sentence in splitParagraphIntoSentences(para)) {
                    val ids = FN_MARK_REGEX.findAll(sentence).map { it.groupValues[1].toInt() }.toList()
                    if (ids.isEmpty()) {
                        outBlocks.add(sentence)
                        continue
                    }
                    val cleanSentence = FN_MARK_REGEX.replace(sentence, "").replace(SPACE_BEFORE_PUNCTUATION, "$1").trim()
                    if (cleanSentence.isNotBlank()) outBlocks.add(cleanSentence)

                    if (mode != FootnoteMode.OFF) {
                        ids.mapNotNull(notesMap::get).filter { it.isNotBlank() }.mapTo(outBlocks) { "Footnote: $it" }
                    }
                }
            }

            return outBlocks.joinToString("\n\n").trim()
        }

        private fun cleanLines(text: String): List<String> =
            text.split("\n").map { it.trim().replace(WHITESPACE, " ") }.filter { it.isNotBlank() }

        /** The text of [root], one paragraph per block, from [start] on (without it from the beginning) and up to [end]. */
        internal fun textBetween(root: Element, start: Element? = null, end: Element? = null): String {
            val text = StringBuilder()
            var started = start == null
            root.filter(object : NodeFilter {
                override fun head(node: Node, depth: Int): FilterResult {
                    if (node === end) return FilterResult.STOP
                    if (node === start) started = true
                    if (started) {
                        if (node is TextNode) text.append(node.text())
                        else if (node.normalName() == "br" || node.normalName() in BLOCK_TAGS) text.append('\n')
                    }
                    return FilterResult.CONTINUE
                }

                override fun tail(node: Node, depth: Int): FilterResult {
                    if (started && node.normalName() in BLOCK_TAGS) text.append('\n')
                    return FilterResult.CONTINUE
                }
            })
            return cleanLines(text.toString()).joinToString("\n\n")
        }

        private fun Document.target(id: String): Element? =
            getElementById(id) ?: getElementsByAttributeValue("name", id).first()

        /** The file of the book that [url] is in. */
        private fun Publication.fileAt(url: String): Link? =
            (readingOrder + resources).firstOrNull { pathsMatch(it.href.toString(), url) }

        private suspend fun Publication.html(file: Link): String? =
            get(file)?.use { it.read().getOrNull() }?.decodeToString()?.ifBlank { null }
    }

    enum class FootnoteMode {
        OFF,
        FILTER_CITATIONS,
        ALL;

        companion object {
            fun fromString(value: String?): FootnoteMode {
                return when (value?.lowercase()) {
                    "all" -> ALL
                    "off" -> OFF
                    else -> FILTER_CITATIONS
                }
            }
        }
    }

    /** Finds the notes that one chapter points to. */
    private class NoteReader(private val publication: Publication, private val mode: FootnoteMode) {

        private class NoteFile(val document: Document, val readIds: MutableSet<String>)

        private val files = HashMap<String, NoteFile>()

        /** The text to read for the note [id] in the file [path]. Null if there is none or if the mode leaves it out. */
        suspend fun read(path: String, id: String): String? {
            if (id.isEmpty()) return null
            val file = files[path] ?: open(path)?.also { files[path] = it } ?: return null
            var el = file.document.target(id) ?: return null
            if (el.text().isBlank() || el.tagName() in listOf("a", "span", "sup", "b", "i", "em", "strong")) {
                el = el.closest("p, li, div, aside, dd, dt, blockquote, tr, td") ?: el
            }
            file.readIds.add(id) // also if it is left out as a citation, so that the notes chapter doesn't bring it back
            return cleanFootnoteElement(el)?.takeUnless { mode == FootnoteMode.FILTER_CITATIONS && isCitationOnly(it) }
        }

        private suspend fun open(path: String): NoteFile? {
            val file = publication.fileAt(path) ?: return null
            val html = publication.html(file) ?: return null
            return NoteFile(Jsoup.parse(html), readNotesIn(publication, file))
        }
    }

    private fun savedFootnoteMode() = FootnoteMode.fromString(
        context.getSharedPreferences("SupertonicPrefs", Context.MODE_PRIVATE).getString("pref_footnote_mode", null)
    )

    /** True for a chapter of notes, if most of them were already read with the text. */
    suspend fun shouldSkipNotesChapter(publication: Publication, link: Link): Boolean {
        if (savedFootnoteMode() == FootnoteMode.OFF) return false
        val file = publication.fileAt(link.href.toString()) ?: link
        val doc = Jsoup.parse(publication.html(file) ?: return false)

        val title = doc.title().ifBlank { link.title ?: "" }.lowercase()
        val isNotesChapter = link.rels.any { it.contains("notes", ignoreCase = true) } ||
            doc.selectFirst("[epub\\:type~=endnotes], [epub\\:type~=footnotes], [epub\\:type~=rearnotes], [role=doc-endnotes]") != null ||
            title.contains("endnote") || title.contains("footnote") || title.contains("chapter note") || title == "notes"
        if (!isNotesChapter) return false

        // Must not contain a bibliography or works cited section
        val hasBibliography = doc.select("h1, h2, h3, h4, h5, [class*=bib], [id*=bib]").any {
            val text = it.text().lowercase()
            text.contains("bibliography") || text.contains("works cited") || text.contains("references")
        }
        if (hasBibliography) return false

        val noteCount = doc.select(NOTE_SELECTOR).size
        return noteCount >= 3 && readNotesIn(publication, file).size * 2 >= noteCount
    }

    /** The text of the chapter [link]. Without [footnoteMode] the notes are read as the user has set it. */
    suspend fun extractText(
        publication: Publication,
        link: Link,
        footnoteMode: FootnoteMode? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val mode = footnoteMode ?: savedFootnoteMode()
            val toc = publication.tableOfContents.flattenToc().map { it.first.href.toString() }.distinct()
            val parts = filesOfChapter(publication, link, toc).map { part ->
                ensureActive()
                extractPart(publication, part, toc, mode)
            }
            val text = parts.filter { it.isNotBlank() }.joinToString("\n\n")
            if (text.isBlank()) Result.failure(Exception("No text content could be extracted.")) else Result.success(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** [link], and the files after it up to the next one in the table of contents. */
    private fun filesOfChapter(publication: Publication, link: Link, toc: List<String>): List<Link> {
        val files = publication.readingOrder
        fun fileIndex(url: String) = files.indexOfFirst { pathsMatch(it.href.toString(), url) }

        val url = link.href.toString()
        val start = fileIndex(url)
        val id = url.substringAfter('#', "")
        val entry = toc.indexOfFirst { pathsMatch(it, url) && it.substringAfter('#', "") == id }
        if (start == -1 || entry == -1) return listOf(link)
        // The next entry continues in this file, so the files after it belong to that one.
        if (id.isNotEmpty() && toc.getOrNull(entry + 1)?.let { pathsMatch(it, url) } == true) return listOf(link)
        val end = toc.drop(entry + 1).firstNotNullOfOrNull { next -> fileIndex(next).takeIf { it > start } } ?: files.size
        return listOf(link) + files.subList(start + 1, end)
    }

    /** The text of the file of [link]. If [link] points into the file, from there to the next entry of [toc]. */
    private suspend fun extractPart(publication: Publication, link: Link, toc: List<String>, mode: FootnoteMode): String {
        val url = link.href.toString()
        val file = publication.fileAt(url) ?: link
        val html = publication.html(file) ?: return ""
        val text = try {
            val document = Jsoup.parse(html)
            var start: Element? = null
            var end: Element? = null
            val id = url.substringAfter('#', "")
            if (id.isNotEmpty()) {
                start = document.target(id)
                val entry = toc.indexOfFirst { pathsMatch(it, url) && it.substringAfter('#', "") == id }
                val next = if (entry == -1) null else toc.getOrNull(entry + 1)
                val nextId = next?.takeIf { pathsMatch(it, url) }?.substringAfter('#', "")
                if (!nextId.isNullOrEmpty()) end = document.target(nextId)
            }
            val notes = takeOutNotes(document, file.href.toString(), toc, if (mode == FootnoteMode.OFF) null else NoteReader(publication, mode))
            weaveFootnotesIntoParagraphs(textBetween(document.body(), start, end), notes, mode)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Reading $url without its notes", e)
            ""
        }
        // Also blank if the start was itself taken for a note mark, such as a chapter number that links to the contents.
        return text.ifBlank { textBetween(Jsoup.parse(html).body()) }
    }

    /**
     * Puts a numbered [FN_MARK] in place of every link to a note and removes the notes that are in this file.
     * Returns the text of the notes by number, as far as [reader] wants them read.
     */
    private suspend fun takeOutNotes(document: Document, path: String, toc: List<String>, reader: NoteReader?): Map<Int, String> {
        val links = LinkedHashSet<Element>(document.select(NOTE_REF_SELECTOR))
        document.select("a[href*=#]").filterTo(links) { a ->
            val href = a.attr("href").lowercase()
            "fn" in href || "foot" in href || "note" in href || NOTE_REF_TEXT.matches(a.text().trim())
        }
        links.removeAll { a -> // a link to a chapter is not a note, also when it looks like one
            val href = a.attr("href")
            val id = href.substringAfter('#', "")
            id.isNotEmpty() && toc.any { it.substringAfter('#', "") == id && pathsMatch(it, resolveRelativePath(path, href)) }
        }
        val marks = LinkedHashMap<Element, String>()
        for (a in links) {
            val href = a.attr("href")
            val parent: Element? = a.parent()
            if ('#' in href) marks.getOrPut(if (parent?.tagName() == "sup") parent else a) { href }
        }

        val notes = HashMap<Int, String>()
        val notesHere = mutableListOf<Element>()
        marks.entries.forEachIndexed { index, (mark, href) ->
            val target = resolveRelativePath(path, href)
            val id = href.substringAfter('#')
            reader?.read(target, id)?.let { notes[index] = it }
            if (id.isNotEmpty() && pathsMatch(target, path)) {
                document.target(id)?.let {
                    notesHere.add(it.closest("aside, li, dd, [epub\\:type~=footnote], [role=doc-footnote]") ?: it)
                }
            }
            mark.replaceWith(TextNode(FN_MARK.format(index)))
        }
        notesHere.forEach { it.remove() }
        return notes
    }

    /** The text of the pages of a PDF. The numbers start at 0. */
    suspend fun extractPages(file: File, publication: Publication, pageIndices: List<Int>): Result<String> = withContext(Dispatchers.IO) {
        try {
            val text = PDDocument.load(file).use { document ->
                pageIndices.sorted().filter { it in 0 until document.numberOfPages }.joinToString("\n\n") { index ->
                    ensureActive()
                    pageText(document, index)
                }
            }
            if (text.isBlank()) Result.failure(Exception("No text found on selected pages.")) else Result.success(cleanPdfText(text.trim()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "PDFBox extraction failed", e)
            Result.failure(e)
        }
    }

    private fun pageText(document: PDDocument, index: Int): String {
        val page = document.getPage(index)
        val width = page.cropBox.width
        val height = page.cropBox.height
        val extractor = PDFTextStripperByArea().apply { sortByPosition = true }

        val gutterX = findBestGutter(page)
        if (gutterX != null) {
            // 2-column layout detected
            // Deep header (22%) to ensure spanning titles like "SELECTIVE MEMORY" are caught
            val headerHeight = height * 0.22f
            // Buffer: Start right column slightly to the left of gutter center
            // to avoid clipping the first letter of the right column.
            val safetyBuffer = width * 0.02f

            extractor.addRegion("header", RectF(0f, 0f, width, headerHeight))
            extractor.addRegion("left", RectF(0f, headerHeight, gutterX, height))
            extractor.addRegion("right", RectF(gutterX - safetyBuffer, headerHeight, width, height))
            extractor.extractRegions(page)
            return listOf("header", "left", "right").map { extractor.getTextForRegion(it).trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")
        }

        // Standard 1-column extraction
        val marginY = height * 0.08f
        extractor.addRegion("main", RectF(0f, marginY, width, height - marginY))
        extractor.extractRegions(page)
        return extractor.getTextForRegion("main").ifBlank {
            PDFTextStripper().apply {
                sortByPosition = true
                startPage = index + 1
                endPage = index + 1
            }.getText(document)
        }
    }

    /** The x of the gap between two columns, or null for one column. */
    private fun findBestGutter(page: PDPage): Float? {
        val width = page.cropBox.width
        val height = page.cropBox.height
        val gutterWidth = width * 0.015f
        val stripper = PDFTextStripperByArea()

        // Scan wider range (30% to 70%) to find gutters in asymmetrical layouts
        val scanPoints = listOf(0.30f, 0.35f, 0.40f, 0.45f, 0.50f, 0.55f, 0.60f, 0.65f, 0.70f)
        for (p in scanPoints) {
            val x = width * p
            stripper.addRegion("gutter_$p", RectF(x - gutterWidth / 2, height * 0.25f, x + gutterWidth / 2, height * 0.75f))
        }
        stripper.extractRegions(page)

        val (best, letters) = scanPoints.map { it to stripper.getTextForRegion("gutter_$it").trim().length }.minBy { it.second }
        // Up to 19 letters, to handle spanning titles/decorations
        return if (letters < 20) width * best else null
    }

    private fun cleanPdfText(text: String): String {
        // 1. Fix the "Broken Word" Hyphenation across line breaks
        // Handles cases with spaces/newlines around the hyphen
        var cleaned = text.replace(Regex("(\\p{L})-\\s*\\r?\\n\\s*(\\p{L})"), "$1$2")
        
        // 2. Fix Drop Caps
        cleaned = cleaned.replace(Regex("(?m)^([A-Z])\\s*\\r?\\n\\s*([a-z]{2,})"), "$1$2")
        cleaned = cleaned.replace(Regex("(?m)^([A-Z])\\s+([a-z]{2,})"), "$1$2")
        
        // 3. Join single newlines into paragraphs (preserving spaces)
        // Join if line doesn't end in sentence punctuation and next char is a letter
        cleaned = cleaned.replace(Regex("([^.!?\\-])\\h*\\r?\\n\\h*(\\p{L})"), "$1 $2")

        // 4. Remove lone page numbers on their own lines
        cleaned = cleaned.replace(Regex("(?m)^\\h*\\d+\\h*$"), "")

        // 5. Fix multiple spaces and excessive newlines
        return cleaned.replace(Regex(" {2,}"), " ")
            .replace(Regex("(\\n\\s*){3,}"), "\n\n")
            .trim()
    }
}
