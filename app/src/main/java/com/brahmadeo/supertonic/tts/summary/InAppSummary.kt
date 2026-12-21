package com.brahmadeo.supertonic.tts.summary

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.brahmadeo.supertonic.tts.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

enum class SummaryResultMode(val key: String) { SHOW_FIRST("show"), READ_ALOUD("read") }

/** [langCode] null = auto (same language rules as share summaries). */
data class SummaryOptions(val style: SummaryStyle, val langCode: String?, val mode: SummaryResultMode)

enum class InAppPhase { IDLE, WORKING, DONE }

class InAppSummaryController(appContext: Context, private val scope: CoroutineScope) {
    private val ctx: Context = appContext.applicationContext
    private var job: Job? = null

    var phase: InAppPhase by mutableStateOf(InAppPhase.IDLE); private set
    var summary: String? by mutableStateOf(null); private set
    var error: String? by mutableStateOf(null); private set
    var errorFailure: SummaryFailure? by mutableStateOf(null); private set
    var reading: Boolean by mutableStateOf(false); private set

    private val listener: (Boolean, Boolean) -> Unit = { _, active -> reading = active }

    /** ScreenSpeaker has a single callback slot (shared with the share screen); last one wins. */
    private fun install() {
        SummaryReader.speaker(ctx).onStateChanged = listener
    }

    /** Re-attach our callback and resync [reading] from the speaker (call when the sheet shows). */
    fun syncReading() {
        val speaker = SummaryReader.speaker(ctx)
        speaker.onStateChanged = listener
        reading = speaker.isActive
    }

    fun hasApiKey(): Boolean = SummaryPrefs.apiKey(ctx) != null

    fun summarize(text: String, options: SummaryOptions) {
        job?.cancel()
        phase = InAppPhase.WORKING
        error = null
        errorFailure = null
        if (options.mode == SummaryResultMode.READ_ALOUD) install()
        job = scope.launch {
            try {
                val trimmed = text.trim()
                if (trimmed.length < MIN_CHARS) throw SummaryException(SummaryFailure.NO_TEXT, "text too short")
                val forced = options.langCode?.let { SummaryLanguages.byCode(it).englishName }
                val result = GeminiSummarizer.summarize(ctx, SourceText(trimmed, SourceKind.PLAIN), options.style, forced)
                summary = result
                phase = InAppPhase.DONE
                if (options.mode == SummaryResultMode.READ_ALOUD) readSummary()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SummaryException) {
                fail(failureMessage(ctx, e), e.failure)
            } catch (e: Exception) {
                fail(failureMessage(ctx, SummaryException(SummaryFailure.UNKNOWN, e.message, e)), SummaryFailure.UNKNOWN)
            }
        }
    }

    private fun fail(msg: String, failure: SummaryFailure) {
        error = msg
        errorFailure = failure
        phase = if (summary != null) InAppPhase.DONE else InAppPhase.IDLE
    }

    fun cancel() {
        job?.cancel()
        job = null
        phase = InAppPhase.IDLE
    }

    fun readSummary() {
        val s = summary ?: return
        val speaker = SummaryReader.speaker(ctx)
        install()
        if (speaker.speak(s, ctx.getString(R.string.history_source_summary))) {
            reading = true
        } else {
            reading = false
            error = ctx.getString(R.string.summary_err_no_voice)
            errorFailure = null
        }
    }

    fun stopReading() {
        SummaryReader.speaker(ctx).stop()
        reading = false
    }

    fun dismiss() {
        job?.cancel()
        job = null
        summary = null
        error = null
        errorFailure = null
        phase = InAppPhase.IDLE
        // Speech keeps going (like ShareSummaryActivity); use stopReading() to stop it.
    }

    /** Cancels network work only; speech that already started keeps going. */
    internal fun onDispose() {
        job?.cancel(); job = null
        val speaker = SummaryReader.speaker(ctx)
        if (speaker.onStateChanged === listener) speaker.onStateChanged = null
    }

    private companion object { const val MIN_CHARS = 40 }
}

@Composable
fun rememberInAppSummaryController(): InAppSummaryController {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = remember { InAppSummaryController(ctx.applicationContext, scope) }
    DisposableEffect(c) { onDispose { c.onDispose() } }
    return c
}
