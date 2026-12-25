package com.brahmadeo.supertonic.tts

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.brahmadeo.supertonic.tts.ui.EbookOutlineScreen
import com.brahmadeo.supertonic.tts.ui.OutlineBook
import com.brahmadeo.supertonic.tts.ui.theme.SupertonicTheme
import com.brahmadeo.supertonic.tts.utils.AssetManager
import com.brahmadeo.supertonic.tts.utils.EbookManager
import com.brahmadeo.supertonic.tts.utils.EbookParser
import com.brahmadeo.supertonic.tts.utils.PdfPages
import com.brahmadeo.supertonic.tts.utils.PlaybackSpeedUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.readium.r2.shared.publication.Publication
import java.io.File

/** Shows the chapters of a book or the pages of a PDF, and reads the chosen one. */
class EbookOutlineActivity : ComponentActivity() {

    private lateinit var file: File
    private lateinit var parser: EbookParser
    private val prefs by lazy { getSharedPreferences("SupertonicPrefs", MODE_PRIVATE) }
    private var book by mutableStateOf<OutlineBook?>(null)
    private var isExtracting by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra(EXTRA_URI)
        if (path == null) {
            finish()
            return
        }
        file = File(path)
        parser = EbookParser(this)
        lifecycleScope.launch { showBook() }

        setContent {
            SupertonicTheme {
                EbookOutlineScreen(
                    book = book,
                    isExtracting = isExtracting,
                    onBack = { finish() },
                    onChapterClick = { publication, link ->
                        load(href = link.href.toString()) { parser.extractText(publication, link) }
                    },
                    onLoadPages = { publication, pages ->
                        load(page = pages.max()) { parser.extractPages(file, publication, pages) }
                    }
                )
            }
        }
    }

    /** Keeps the book open until the screen is closed. */
    private suspend fun showBook() {
        // Not cancellable, or a book that was just opened would be lost without being closed.
        val opened = withContext(NonCancellable) { openBook() }
        if (opened == null) {
            withContext(Dispatchers.IO) { EbookManager.forgetUnlisted(this@EbookOutlineActivity, file.absolutePath) }
            Toast.makeText(this, "Failed to open ebook", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        try {
            withContext(Dispatchers.IO) { EbookManager.addBook(this@EbookOutlineActivity, opened.title, file.absolutePath) }
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // Again after every return to this screen, because playback goes on to the next chapters by itself.
                opened.lastReadHref = withContext(Dispatchers.IO) {
                    EbookManager.getLastReadChapter(this@EbookOutlineActivity, file.absolutePath)
                }
                book = opened
                // Only while the screen is in front, so that it doesn't slow down the speech.
                if (opened.pages == null) countWords(opened)
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                opened.pages?.close()
                opened.publication.close()
            }
        }
    }

    private suspend fun openBook(): OutlineBook? {
        val publication = parser.openPublication(file).getOrElse {
            Log.w(TAG, "The book can't be opened", it)
            return null
        }
        return withContext(Dispatchers.IO) {
            try {
                val pages = if (publication.conformsTo(Publication.Profile.PDF)) PdfPages(file) else null
                OutlineBook(publication, pages, publication.metadata.title ?: file.nameWithoutExtension)
            } catch (e: Exception) {
                Log.w(TAG, "The PDF can't be shown", e)
                publication.close()
                null
            }
        }
    }

    /** Counts the words of the chapters that have no saved count yet. */
    private suspend fun countWords(book: OutlineBook) = withContext(Dispatchers.IO) {
        val counts = book.wordCounts
        if (counts.isEmpty()) counts.putAll(EbookManager.getWordCounts(this@EbookOutlineActivity, file.absolutePath))
        var unsaved = 0
        fun save() {
            if (unsaved > 0) EbookManager.saveWordCounts(this@EbookOutlineActivity, file.absolutePath, counts.toMap())
            unsaved = 0
        }
        try {
            for ((link, _) in book.chapters) {
                val href = link.href.toString()
                if (href in counts) continue
                book.countingHref = href
                val text = parser.extractText(book.publication, link, EbookParser.FootnoteMode.OFF).getOrDefault("")
                ensureActive()
                counts[href] = WORD.findAll(text).count()
                if (++unsaved == 25) save()
            }
        } finally {
            book.countingHref = null
            save()
        }
    }

    /** Gets the text of a chapter ([href]) or of pages from [page] on, then reads it or hands it to the home screen. */
    private fun load(href: String? = null, page: Int = -1, extract: suspend () -> Result<String>) {
        if (isExtracting) return
        isExtracting = true
        lifecycleScope.launch {
            val result = try {
                extract()
            } finally {
                isExtracting = false
            }
            result.onSuccess { text ->
                if (href != null) {
                    book?.lastReadHref = href
                    EbookManager.setLastReadChapter(this@EbookOutlineActivity, file.absolutePath, href)
                }
                if (prefs.getBoolean("pref_direct_playback", true)) {
                    startPlayback(text, href, page)
                } else {
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_TEXT, text))
                    finish()
                }
            }.onFailure {
                Toast.makeText(this@EbookOutlineActivity, it.message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private suspend fun startPlayback(text: String, href: String?, page: Int) {
        val lang = prefs.getString("selected_lang", "en") ?: "en"
        val stylePath = withContext(Dispatchers.IO) {
            val engine = prefs.getString("preferred_model_engine", "default") ?: "default"
            AssetManager.stylePath(
                this@EbookOutlineActivity,
                version = AssetManager.modelFor(this@EbookOutlineActivity, engine, lang),
                voice = prefs.getString("selected_voice", "F3.json") ?: "F3.json",
                mixVoice = if (prefs.getBoolean("is_mixing_enabled", false)) prefs.getString("selected_voice_2", "M2.json") else null,
                alpha = prefs.getFloat("mix_alpha", 0.5f)
            )
        }
        startActivity(Intent(this, PlaybackActivity::class.java).apply {
            putExtra(PlaybackActivity.EXTRA_TEXT, text)
            putExtra(PlaybackActivity.EXTRA_VOICE_PATH, stylePath)
            putExtra(PlaybackActivity.EXTRA_SPEED, PlaybackSpeedUtils.readSaved(prefs, "speed"))
            putExtra(PlaybackActivity.EXTRA_STEPS, prefs.getInt("diffusion_steps", 5))
            putExtra(PlaybackActivity.EXTRA_LANG, lang)
            putExtra(PlaybackActivity.EXTRA_BOOK_PATH, file.absolutePath)
            if (href != null) putExtra(PlaybackActivity.EXTRA_CHAPTER_HREF, href)
            if (page != -1) putExtra(PlaybackActivity.EXTRA_PAGE_INDEX, page)
        })
    }

    companion object {
        const val EXTRA_URI = "ebook_uri"
        const val EXTRA_TEXT = "extracted_text"
        private const val TAG = "EbookOutline"
        private val WORD = Regex("\\S+")
    }
}
