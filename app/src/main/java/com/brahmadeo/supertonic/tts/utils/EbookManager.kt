package com.brahmadeo.supertonic.tts.utils

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.channels.FileChannel.MapMode.READ_ONLY

data class RecentBook(
    val title: String,
    val path: String
)

object EbookManager {
    private const val TAG = "EbookManager"
    private const val KEY_RECENT_BOOKS = "recent_books"

    private fun prefs(context: Context) = context.getSharedPreferences("EbookPrefs", Context.MODE_PRIVATE)

    fun getRecentBooks(context: Context): List<RecentBook> = try {
        val books = JSONArray(prefs(context).getString(KEY_RECENT_BOOKS, null) ?: "[]")
        List(books.length()) { i ->
            val book = books.getJSONObject(i)
            RecentBook(book.getString("title"), book.getString("path"))
        }
    } catch (e: JSONException) {
        Log.w(TAG, "The book list can't be read", e)
        emptyList()
    }

    private fun saveBooks(context: Context, books: List<RecentBook>, alsoEdit: SharedPreferences.Editor.() -> Unit = {}) {
        val json = JSONArray()
        books.forEach { json.put(JSONObject().put("title", it.title).put("path", it.path)) }
        prefs(context).edit {
            putString(KEY_RECENT_BOOKS, json.toString())
            alsoEdit()
        }
    }

    fun addBook(context: Context, title: String, path: String) {
        val others = getRecentBooks(context).filter { it.path != path }
        saveBooks(context, listOf(RecentBook(title, path)) + others)
    }

    /** Also deletes the file if it is our own copy. */
    fun removeBook(context: Context, path: String) {
        saveBooks(context, getRecentBooks(context).filter { it.path != path }) {
            remove("last_read_$path")
            remove("word_counts_$path")
        }
        val file = File(path)
        if (file.startsWith(context.filesDir)) file.delete()
    }

    /** Deletes the copy of a book that could not be opened, unless it is in the library. */
    fun forgetUnlisted(context: Context, path: String) {
        if (getRecentBooks(context).none { it.path == path }) removeBook(context, path)
    }

    /** Copies the book into the app and returns the path of the copy, or null if that fails. */
    suspend fun importBook(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        var copy: File? = null
        try {
            val dir = File(context.filesDir, "ebooks").apply { mkdirs() }
            copy = File.createTempFile("import", null, dir)
            val input = context.contentResolver.openInputStream(uri) ?: return@withContext null
            input.use { from -> copy.outputStream().use { from.copyTo(it) } }

            // Another book of the same name keeps its file, because its reading position is stored by path.
            val name = File(fileName(context, uri))
            val book = generateSequence(0) { it + 1 }
                .map { n -> File(dir, if (n == 0) name.path else "${name.nameWithoutExtension} ($n).${name.extension}") }
                .first { !it.exists() || sameContent(it, copy) }
            if (!book.exists() && !copy.renameTo(book)) throw IOException("The copy can't be renamed")
            book.absolutePath
        } catch (e: Exception) {
            Log.w(TAG, "The book can't be imported", e)
            null
        } finally {
            copy?.delete()
        }
    }

    /** The name of the file behind [uri], always with .pdf or .epub at the end. */
    private fun fileName(context: Context, uri: Uri): String {
        val resolver = context.contentResolver
        val name = (uri.displayName(resolver) ?: uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "book")
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        return when {
            name.endsWith(".pdf", ignoreCase = true) || name.endsWith(".epub", ignoreCase = true) -> name
            resolver.getType(uri) == "application/pdf" -> "$name.pdf"
            else -> "$name.epub"
        }
    }

    private fun sameContent(a: File, b: File): Boolean = a.length() == b.length() &&
        FileInputStream(a).channel.use { x ->
            FileInputStream(b).channel.use { y -> x.map(READ_ONLY, 0, x.size()) == y.map(READ_ONLY, 0, y.size()) }
        }

    fun setLastReadChapter(context: Context, bookPath: String, chapterHref: String) =
        prefs(context).edit { putString("last_read_$bookPath", chapterHref) }

    fun getLastReadChapter(context: Context, bookPath: String): String? =
        prefs(context).getString("last_read_$bookPath", null)

    /** Word counts by the href of the chapter. */
    fun getWordCounts(context: Context, bookPath: String): Map<String, Int> = try {
        val counts = JSONObject(prefs(context).getString("word_counts_$bookPath", null) ?: "{}")
        counts.keys().asSequence().associateWith { counts.getInt(it) }
    } catch (e: JSONException) {
        Log.w(TAG, "The word counts can't be read", e)
        emptyMap()
    }

    /** Replaces all counts of the book. */
    fun saveWordCounts(context: Context, bookPath: String, counts: Map<String, Int>) =
        prefs(context).edit { putString("word_counts_$bookPath", JSONObject(counts).toString()) }
}
