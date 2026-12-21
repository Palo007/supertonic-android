package com.brahmadeo.supertonic.tts.summary

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.brahmadeo.supertonic.tts.MainActivity
import com.brahmadeo.supertonic.tts.R
import com.brahmadeo.supertonic.tts.ui.theme.SupertonicTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Share target. Instant mode (via InstantSummaryAlias): small pill, summarize with the default style,
 * read in the background, finish. Sheet mode: bottom sheet with styles / full text / open in the app.
 */
class ShareSummaryActivity : ComponentActivity() {

    private var instant by mutableStateOf(false)
    private var instantReading by mutableStateOf(false)
    private var activeSignal: CompletableDeferred<Unit>? = null
    private var shared = ""
    private var subject: String? = null
    private var source: SourceText? = null
    private var job: Job? = null
    private var ui by mutableStateOf(ShareUiState())
    private val stateListener: (Boolean, Boolean) -> Unit = { _, active ->
        ui = ui.copy(reading = active)
        if (active) activeSignal?.complete(Unit)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SummaryReader.speaker(this).onStateChanged = stateListener
        setContent {
            SupertonicTheme {
                if (instant) InstantPill(onCancel = ::dismiss, reading = instantReading)
                else SummarySheet(
                    state = ui,
                    onStyle = ::summarizeSheet,
                    onReadFull = ::readFull,
                    onOpen = ::openInApp,
                    onStop = { SummaryReader.speaker(this).stop() },
                    onClose = ::dismiss,
                    onDismiss = ::dismiss,
                )
            }
        }
        begin(intent)
    }

    override fun onResume() {
        super.onResume()
        SummaryReader.speaker(this).onStateChanged = stateListener
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        begin(intent)
    }

    override fun onDestroy() {
        job?.cancel()
        // Do not release the speaker: reading must continue.
        val speaker = SummaryReader.speaker(this)
        if (speaker.onStateChanged === stateListener) speaker.onStateChanged = null
        super.onDestroy()
    }

    private fun dismiss() {
        job?.cancel()
        finish()
    }

    private fun begin(i: Intent) {
        job?.cancel()
        source = null
        instantReading = false
        activeSignal = null
        val cls = i.component?.className.orEmpty()
        // ReadAloudAlias (text-selection menu): read the selected text as is, no summary.
        val readAloud = cls.endsWith("ReadAloudAlias")
        instant = readAloud || cls.endsWith("InstantSummaryAlias")
        shared = (i.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT))
            ?.toString()?.trim().orEmpty()
        subject = i.getStringExtra(Intent.EXTRA_SUBJECT)?.trim()?.takeIf { it.isNotEmpty() }
        if (shared.isEmpty()) {
            toast(getString(R.string.summary_err_no_text), long = true)
            finish()
            return
        }
        val style = SummaryPrefs.defaultStyle(this)
        val url = SourceFetcher.firstUrl(shared)
        ui = ShareUiState(
            title = subject ?: url ?: shared.lineSequence().first().take(120),
            defaultStyle = style,
            reading = SummaryReader.speaker(this).isActive,
        )
        if (instant) {
            instantReading = readAloud
            job = lifecycleScope.launch {
                try {
                    val summary = if (readAloud) capText(shared) else {
                        val src = SourceFetcher.fetch(this@ShareSummaryActivity, shared)
                        GeminiSummarizer.summarize(this@ShareSummaryActivity, src, style)
                    }
                    val signal = CompletableDeferred<Unit>()
                    activeSignal = signal
                    val label = getString(if (readAloud) R.string.history_source_read_aloud else R.string.history_source_summary)
                    if (!SummaryReader.speaker(this@ShareSummaryActivity).speak(summary, label)) {
                        toast(getString(R.string.summary_err_no_voice), long = true)
                    } else {
                        instantReading = true
                        // Stay in the foreground until the bound service is active (it goes foreground).
                        withTimeoutOrNull(8_000L) { signal.await() }
                        toast(getString(if (readAloud) R.string.summary_reading_text else R.string.summary_reading))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val se = e as? SummaryException ?: SummaryException(SummaryFailure.UNKNOWN, e.message, e)
                    toast(failureMessage(this@ShareSummaryActivity, se), long = true)
                    if (se.failure == SummaryFailure.NO_API_KEY || se.failure == SummaryFailure.BAD_API_KEY) {
                        startActivity(Intent(this@ShareSummaryActivity, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
                finish()
            }
        }
    }

    private suspend fun ensureSource(): SourceText {
        source?.let { return it }
        val s = SourceFetcher.fetch(this, shared)
        source = s
        s.title?.takeIf { it.isNotBlank() }?.let { ui = ui.copy(title = it) }
        return s
    }

    private fun summarizeSheet(style: SummaryStyle) = runSheet { 
        val summary = GeminiSummarizer.summarize(this, ensureSource(), style)
        val ok = SummaryReader.speaker(this).speak(summary, getString(R.string.history_source_summary))
        ui = ui.copy(phase = SharePhase.DONE, summary = summary, error = if (ok) null else getString(R.string.summary_err_no_voice))
    }

    private fun readFull() = runSheet {
        val ok = SummaryReader.speaker(this).speak(capText(ensureSource().text), getString(R.string.history_source_read_aloud))
        ui = ui.copy(phase = SharePhase.CHOOSE, error = if (ok) null else getString(R.string.summary_err_no_voice))
        if (ok) toast(getString(R.string.summary_reading_full))
    }

    private fun runSheet(block: suspend () -> Unit) {
        job?.cancel()
        ui = ui.copy(phase = SharePhase.WORKING, error = null)
        job = lifecycleScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val se = e as? SummaryException ?: SummaryException(SummaryFailure.UNKNOWN, e.message, e)
                ui = ui.copy(phase = if (ui.summary != null) SharePhase.DONE else SharePhase.CHOOSE, error = failureMessage(this@ShareSummaryActivity, se))
            }
        }
    }

    private fun openInApp() {
        if (ui.summary == null && source == null && SourceFetcher.firstUrl(shared) != null) {
            // Fetch first: MainActivity's own fetcher would read YouTube page garbage.
            runSheet {
                ensureSource()
                ui = ui.copy(phase = SharePhase.CHOOSE)
                launchMain(source?.text, true)
            }
            return
        }
        job?.cancel()
        val fetched = ui.summary ?: source?.text
        launchMain(fetched, fetched != null)
    }

    private fun launchMain(text: String?, prefetched: Boolean) {
        try {
            startActivity(Intent(this, MainActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, capText(text ?: shared))
                // Only skip URL fetching when the text is already the fetched/summarized text.
                if (prefetched && text != null) putExtra(EXTRA_PREFETCHED, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            })
            finish()
        } catch (e: Exception) {
            ui = ui.copy(phase = if (ui.summary != null) SharePhase.DONE else SharePhase.CHOOSE)
            toast(getString(R.string.summary_err_unknown))
        }
    }

    /** Caps [text] at MAX_TEXT chars, cutting at a sentence end in the last 2000 chars when possible. */
    private fun capText(text: String): String {
        if (text.length <= MAX_TEXT) return text
        val window = text.substring(0, MAX_TEXT)
        val from = MAX_TEXT - 2_000
        val end = listOf(". ", "! ", "? ", "\n").maxOf { window.lastIndexOf(it) }
        return if (end >= from) window.substring(0, end + 1) else window
    }

    private fun toast(msg: String, long: Boolean = false) =
        Toast.makeText(applicationContext, msg, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()

    private companion object {
        const val MAX_TEXT = 150_000
        const val EXTRA_PREFETCHED = "supertonic_prefetched" // MainActivity.EXTRA_PREFETCHED
    }
}
