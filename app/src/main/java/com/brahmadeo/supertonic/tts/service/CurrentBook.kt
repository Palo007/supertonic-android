package com.brahmadeo.supertonic.tts.service

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.util.Log
import android.util.Size
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import com.brahmadeo.supertonic.tts.utils.EbookParser
import com.brahmadeo.supertonic.tts.utils.flattenToc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.coverFitting
import org.readium.r2.shared.publication.services.positions
import org.readium.r2.shared.util.use
import java.io.File

/**
 * The book behind the reading: its next chapter or page, and its picture for the media notification.
 * Keeps the last book open, because opening it parses the whole container again.
 */
internal class CurrentBook(private val context: Context) {

    /** A chapter ([href]) or, in a PDF, a page ([pageIndex], otherwise -1). */
    class Part(val text: String, val href: String?, val pageIndex: Int)

    private val parser by lazy { EbookParser(context) }
    private val prefs = context.getSharedPreferences("SupertonicPrefs", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private var open: Pair<String, Publication>? = null

    /** The part after the one that was read last. Null at the end of the book or if it can't be read. */
    suspend fun next(path: String): Part? = withContext(Dispatchers.IO) {
        val file = File(path)
        withBook(file) { publication ->
            if (publication.conformsTo(Publication.Profile.PDF)) nextPage(file, publication) else nextChapter(publication)
        }
    }

    private suspend fun nextPage(file: File, publication: Publication): Part? {
        val first = prefs.getInt("last_page_index", -1) + 1
        for (page in first until publication.positions().size) { // a page without text, such as a picture, is left out
            parser.extractPages(file, publication, listOf(page)).getOrNull()?.let { return Part(it, null, page) }
        }
        return null
    }

    private suspend fun nextChapter(publication: Publication): Part? {
        val links = publication.tableOfContents.ifEmpty { publication.readingOrder }.flattenToc().map { it.first }
            .distinctBy { it.href.toString() } // a part and its first chapter may be the same place
        val lastHref = prefs.getString("last_chapter_href", null) ?: return null
        val last = links.indexOfFirst { it.href.toString() == lastHref }
        if (last == -1) return null
        val rest = links.drop(last + 1)
            // An entry for a whole file was read with all its sections.
            .dropWhile { '#' !in lastHref && EbookParser.pathsMatch(it.href.toString(), lastHref) }
        for (link in rest) { // a chapter without text is left out, and one with notes that were already read in the text
            if (parser.shouldSkipNotesChapter(publication, link)) continue
            parser.extractText(publication, link).getOrNull()?.let { return Part(it, link.href.toString(), -1) }
        }
        return null
    }

    /** The cover, or a drawn icon for a book without one. Null for other files. */
    suspend fun cover(path: String): Icon? = withContext(Dispatchers.IO) {
        val isPdf = path.endsWith(".pdf", ignoreCase = true)
        if (!isPdf && !path.endsWith(".epub", ignoreCase = true)) return@withContext null
        try {
            val book = File(path)
            val dir = File(context.cacheDir, "tts_output").apply { mkdirs() }
            // A new name for a new book: the system may keep a picture by its address.
            val picture = File(dir, "cover_${Integer.toHexString("$path|${book.lastModified()}".hashCode())}.png")
            if (!picture.exists()) {
                dir.listFiles { file -> file.extension == "png" }?.forEach { it.delete() } // one book at a time
                val found = if (isPdf) null else withBook(book) { findCover(it) }
                val bitmap = if (found != null) toSquare(found) else drawIcon(isPdf)
                val temp = File(dir, "cover.tmp")
                temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                temp.renameTo(picture)
            }
            // By address and not as a bitmap: the system would shrink that to a small icon.
            Icon.createWithContentUri(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", picture))
        } catch (e: Exception) {
            Log.w(TAG, "No cover for the notification", e)
            null
        }
    }

    /** The declared cover, or else an image of the book that is named like one. */
    private suspend fun findCover(publication: Publication): Bitmap? {
        publication.coverFitting(Size(COVER_SIZE, COVER_SIZE))?.let { return it }
        val link = publication.resources.firstOrNull {
            it.mediaType?.isBitmap == true && it.href.toString().contains("cover", ignoreCase = true)
        } ?: return null
        val bytes = publication.get(link)?.use { it.read().getOrNull() } ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    /** Centred on a transparent square, or the media notification would cut off the edges. */
    private fun toSquare(cover: Bitmap): Bitmap {
        val scale = COVER_SIZE.toFloat() / maxOf(cover.width, cover.height)
        val left = (COVER_SIZE - cover.width * scale) / 2
        val top = (COVER_SIZE - cover.height * scale) / 2
        val square = createBitmap(COVER_SIZE, COVER_SIZE)
        Canvas(square).drawBitmap(cover, null, RectF(left, top, COVER_SIZE - left, COVER_SIZE - top), Paint(Paint.FILTER_BITMAP_FLAG))
        return square
    }

    /** A plain book with the file type on it, in darker colours for the night mode. */
    private fun drawIcon(isPdf: Boolean): Bitmap {
        val size = COVER_SIZE.toFloat()
        val isNight = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val (from, to) = when {
            isPdf && isNight -> 0xFF880E4F to 0xFF2D0010
            isPdf -> 0xFFE57373 to 0xFFC62828
            isNight -> 0xFF1A237E to 0xFF0A0E29
            else -> 0xFF7986CB to 0xFF3F51B5
        }
        val bitmap = createBitmap(COVER_SIZE, COVER_SIZE)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, size, size, from.toInt(), to.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, size, size, paint)
        paint.shader = null

        val book = RectF(size * 0.3f, size * 0.225f, size * 0.7f, size * 0.775f)
        paint.color = 0x33FFFFFF
        canvas.drawRoundRect(book, size / 32, size / 32, paint)
        paint.color = 0x22000000 // the spine
        canvas.drawRect(book.left, book.top, book.left + book.width() * 0.15f, book.bottom, paint)

        paint.color = 0xFFFFFFFF.toInt()
        paint.textSize = size / 12
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.DEFAULT_BOLD
        canvas.drawText(if (isPdf) "PDF" else "EPUB", size / 2, size / 2 - (paint.descent() + paint.ascent()) / 2, paint)
        return bitmap
    }

    /** Runs [block] on the open book. The lock keeps it from being closed meanwhile. */
    private suspend fun <T> withBook(file: File, block: suspend (Publication) -> T?): T? = lock.withLock {
        val key = "${file.path}|${file.lastModified()}"
        if (open?.first != key) {
            open?.second?.close()
            open = null
            open = parser.openPublication(file).getOrNull()?.let { key to it }
        }
        open?.let { block(it.second) }
    }

    /** Returns at once; the book is closed when nobody reads from it any more. */
    fun close() {
        CoroutineScope(Dispatchers.IO).launch {
            lock.withLock {
                runCatching { open?.second?.close() }
                open = null
            }
        }
    }

    private companion object {
        const val TAG = "CurrentBook"
        const val COVER_SIZE = 1024
    }
}
