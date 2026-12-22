package com.brahmadeo.supertonic.tts.summary

/**
 * Shared types for "share a link -> Gemini summary -> read aloud".
 * Contract between SourceFetcher (gets the text), GeminiSummarizer (summarizes it)
 * and ShareSummaryActivity (UI + reading).
 */

enum class SourceKind { YOUTUBE, WEB, PLAIN }

/** Text to summarize. [title] is optional (video or page title) and is only shown in the UI. */
data class SourceText(
    val text: String,
    val kind: SourceKind,
    val title: String? = null,
    val url: String? = null,
)

/** Why a summary could not be produced. The UI maps each reason to a user-facing message. */
enum class SummaryFailure {
    NO_API_KEY,        // no Gemini key saved in Settings
    BAD_API_KEY,       // HTTP 401, 400 API_KEY_INVALID, or a 403 about the key
    QUOTA,             // HTTP 429 after retries and the model fallback
    NETWORK,           // offline, DNS, connection error
    TIMEOUT,           // no model answered within the first-answer timeout
    NO_SUBTITLES,      // YouTube video has no caption track
    VIDEO_UNAVAILABLE, // private, age-restricted, login required, removed
    NO_TEXT,           // page/share had no readable text (or too short)
    BLOCKED,           // Gemini safety block / no candidates
    EMPTY_RESPONSE,    // Gemini returned no text
    UNKNOWN,
}

class SummaryException(
    val failure: SummaryFailure,
    message: String? = null,
    cause: Throwable? = null,
) : Exception(message ?: failure.name, cause)

fun Throwable.asSummaryException(): SummaryException =
    this as? SummaryException ?: SummaryException(SummaryFailure.UNKNOWN, message, this)

/** Caps [text] at [max] chars, cutting after a sentence end found in the last [window] chars if there is one. */
internal fun cutAtSentence(text: String, max: Int, window: Int): String {
    if (text.length <= max) return text
    val cut = text.substring(0, max)
    val end = listOf(". ", "! ", "? ", "\n", "。").maxOf { cut.lastIndexOf(it) }
    return if (end >= max - window) cut.substring(0, end + 1) else cut
}
