package com.brahmadeo.supertonic.tts.summary

import android.content.Context
import com.brahmadeo.supertonic.tts.utils.EbookParser
import org.jsoup.HttpStatusException
import java.io.IOException

object SourceFetcher {
    private val URL_REGEX = Regex("https?://\\S+")
    private const val MIN_WEB_CHARS = 200

    fun firstUrl(shared: String): String? =
        URL_REGEX.find(shared)?.value?.trimEnd(')', ']', '}', '.', ',', ';', ':', '!', '?', '"', '\'', '>')

    suspend fun fetch(context: Context, shared: String): SourceText {
        val url = firstUrl(shared)
        if (url == null) {
            if (shared.isBlank()) throw SummaryException(SummaryFailure.NO_TEXT)
            return SourceText(shared.trim(), SourceKind.PLAIN)
        }
        val leading = shared.substringBefore(url).trim().takeIf { it.isNotBlank() }

        if (YouTubeTranscript.isYouTubeUrl(url)) {
            val id = YouTubeTranscript.extractVideoId(url)
                ?: throw SummaryException(SummaryFailure.VIDEO_UNAVAILABLE, "Not a video link")
            // Approved summary languages, the fallback language first.
            val approved = SummaryPrefs.allowedLangs(context)
            val fallback = SummaryPrefs.fallbackLang(context)
            val langs = (listOf(fallback) + approved.filter { it != fallback }.sorted()).distinct()
            val (text, title) = YouTubeTranscript.fetch(id, langs)
            return SourceText(text, SourceKind.YOUTUBE, title ?: leading, url)
        }

        val text = try {
            EbookParser(context).extractWebpageText(url)
        } catch (e: HttpStatusException) {
            throw SummaryException(SummaryFailure.NO_TEXT, "HTTP ${e.statusCode}", e)
        } catch (e: IOException) {
            throw SummaryException(SummaryFailure.NETWORK, e.message, e)
        } catch (e: IllegalArgumentException) {
            throw SummaryException(SummaryFailure.NO_TEXT, e.message, e)
        }
        if (text.isBlank() || text.trim().length < MIN_WEB_CHARS) {
            throw SummaryException(SummaryFailure.NO_TEXT)
        }
        return SourceText(text.trim(), SourceKind.WEB, leading, url)
    }
}
