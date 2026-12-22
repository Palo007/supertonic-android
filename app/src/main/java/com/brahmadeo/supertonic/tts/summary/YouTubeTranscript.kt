// Adapted from SummaryYou (talosross/SummaryYou), GPL-3.0
package com.brahmadeo.supertonic.tts.summary

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Connection
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.IOException
import java.net.URI

/**
 * Fetches a YouTube transcript through the (unofficial) innertube player endpoint.
 *
 * Verified live: POST /youtubei/v1/player with the ANDROID client returns captionTracks whose
 * baseUrl (fmt=srv3 replaced by fmt=json3) returns events. The WEB client answers UNPLAYABLE and the
 * captionTracks embedded in the watch page HTML return an empty body (they need a PO token).
 */
object YouTubeTranscript {
    // YouTube changes these; if transcripts suddenly fail, bump the version first.
    private const val CLIENT_NAME = "ANDROID"
    private const val CLIENT_VERSION = "20.10.38"
    private const val CLIENT_UA =
        "com.google.android.youtube/$CLIENT_VERSION (Linux; U; Android 14) gzip"
    private const val COOKIE = "CONSENT=YES+1; SOCS=CAI"
    /** For a whole request, connect and download together. */
    private const val TIMEOUT_MS = 30_000
    private val ID_REGEX = Regex("^[a-zA-Z0-9_-]{11}$")

    /** [url], which must carry its http(s) scheme, parsed if it points at YouTube. */
    private fun youTubeUri(url: String): URI? {
        val uri = try { URI(url.trim()) } catch (e: Exception) { return null }
        val host = uri.host?.lowercase() ?: return null
        return uri.takeIf { host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com") }
    }

    fun isYouTubeUrl(url: String): Boolean = youTubeUri(url) != null

    fun extractVideoId(url: String): String? {
        val uri = youTubeUri(url) ?: return null
        val segs = (uri.rawPath ?: "").split('/').filter { it.isNotEmpty() }
        val id = if (uri.host.equals("youtu.be", ignoreCase = true)) segs.firstOrNull() else when (segs.firstOrNull()) {
            "watch" -> queryParam(uri.rawQuery, "v")
            "live", "embed", "v", "shorts" -> segs.getOrNull(1)
            else -> segs.firstOrNull()
        }
        return id?.takeIf { ID_REGEX.matches(it) }
    }

    private fun queryParam(query: String?, name: String): String? =
        query?.split('&')?.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')

    private class Track(val url: String, val lang: String, val asr: Boolean)

    suspend fun fetch(videoId: String, preferredLangs: List<String>): Pair<String, String?> =
        withContext(Dispatchers.IO) {
            try {
                val body = JSONObject()
                    .put("context", JSONObject().put("client", JSONObject()
                        .put("clientName", CLIENT_NAME)
                        .put("clientVersion", CLIENT_VERSION)
                        .put("hl", "en")))
                    .put("videoId", videoId)
                    .toString()
                val player = JSONObject(
                    http("https://www.youtube.com/youtubei/v1/player", body)
                )

                val status = player.optJSONObject("playabilityStatus")
                val st = status?.optString("status").orEmpty()
                if (st == "LOGIN_REQUIRED" || st == "UNPLAYABLE" || st == "ERROR" || st.startsWith("AGE_")) {
                    val reason = status?.optString("reason")?.takeIf { it.isNotBlank() } ?: st
                    throw SummaryException(SummaryFailure.VIDEO_UNAVAILABLE, reason)
                }
                val title = player.optJSONObject("videoDetails")?.optString("title")?.takeIf { it.isNotBlank() }

                val renderer = player.optJSONObject("captions")?.optJSONObject("playerCaptionsTracklistRenderer")
                val arr = renderer?.optJSONArray("captionTracks")
                val tracks = parseTracks(arr)
                if (tracks.isEmpty()) throw SummaryException(SummaryFailure.NO_SUBTITLES)

                val track = pickTrack(tracks, preferredLangs, originalLang(renderer, arr))
                val json = http(withJson3(track.url), null)
                val text = parseJson3(json)
                if (text.isBlank()) throw SummaryException(SummaryFailure.NO_SUBTITLES)
                text to title
            } catch (e: SummaryException) {
                throw e
            } catch (e: IOException) {
                throw SummaryException(SummaryFailure.NETWORK, e.message, e)
            } catch (e: org.json.JSONException) {
                throw SummaryException(SummaryFailure.UNKNOWN, "Unexpected YouTube response", e)
            }
        }

    private fun parseTracks(arr: JSONArray?): List<Track> {
        if (arr == null) return emptyList()
        val out = ArrayList<Track>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("baseUrl")
            if (url.isBlank()) continue
            out += Track(url, o.optString("languageCode"), o.optString("kind") == "asr")
        }
        return out
    }

    /** The video's own (default audio) language, if the response says which caption track it maps to. */
    private fun originalLang(renderer: JSONObject?, arr: JSONArray?): String? {
        if (renderer == null || arr == null) return null
        val audio = renderer.optJSONArray("audioTracks") ?: return null
        if (audio.length() == 0) return null
        val idx = renderer.optInt("defaultAudioTrackIndex", 0).takeIf { it in 0 until audio.length() } ?: 0
        val capIdx = audio.optJSONObject(idx)?.optInt("defaultCaptionTrackIndex", -1) ?: -1
        if (capIdx < 0 || capIdx >= arr.length()) return null
        return arr.optJSONObject(capIdx)?.optString("languageCode")?.takeIf { it.isNotBlank() }
    }

    private fun base(lang: String) = lang.lowercase().substringBefore('-')

    /**
     * [approved] = summary languages the user approved, the fallback language first. Order:
     * 1. the spoken language, if approved (its human track, else the auto track);
     * 2. a human track in an approved language (e.g. English subtitles on an Arabic video),
     *    so Gemini does not have to translate;
     * 3. the spoken language anyway (Gemini then summarizes in the fallback language);
     * 4. any human track, else the first track.
     * The spoken language comes from the auto-generated (asr) track, which YouTube creates in the
     * audio language, else from the default caption track of the default audio track.
     */
    private fun pickTrack(tracks: List<Track>, approved: List<String>, defaultCaptionLang: String?): Track {
        val manual = tracks.filter { !it.asr }
        val auto = tracks.filter { it.asr }
        val okBases = approved.map { base(it) }
        val spoken = auto.firstOrNull()?.lang?.let { base(it) } ?: defaultCaptionLang?.let { base(it) }
        fun spokenTrack(): Track? = spoken?.let { sp ->
            manual.firstOrNull { base(it.lang) == sp } ?: auto.firstOrNull { base(it.lang) == sp }
        }
        if (spoken != null && spoken in okBases) spokenTrack()?.let { return it }
        for (p in okBases) manual.firstOrNull { base(it.lang) == p }?.let { return it }
        spokenTrack()?.let { return it }
        return manual.firstOrNull() ?: tracks.first()
    }

    private fun withJson3(url: String): String {
        val noFmt = url.replace(Regex("[&?]fmt=[^&]*"), "")
        val sep = if (noFmt.contains('?')) "&" else "?"
        return "$noFmt${sep}fmt=json3"
    }

    private fun parseJson3(json: String): String {
        if (json.isBlank()) return ""
        val events = JSONObject(json).optJSONArray("events") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until events.length()) {
            val segs = events.optJSONObject(i)?.optJSONArray("segs") ?: continue
            for (j in 0 until segs.length()) sb.append(segs.optJSONObject(j)?.optString("utf8").orEmpty())
            sb.append(' ')
        }
        return clean(sb.toString())
    }

    private fun clean(raw: String): String {
        var s = Parser.unescapeEntities(raw, false).replace('\u00A0', ' ') // \s skips U+00A0
        s = s.replace(Regex("\\[[^\\]]{1,40}\\]"), " ") // [Music], [Applause]
        s = s.replace(Regex("\\s+"), " ").trim()
        return s
    }

    /** GET, or POST json when [postBody] != null. Throws IOException on transport/HTTP failure. */
    private fun http(url: String, postBody: String?): String {
        val request = Jsoup.connect(url)
            .userAgent(CLIENT_UA)
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Cookie", COOKIE)
            .timeout(TIMEOUT_MS)
            .ignoreContentType(true)
            .maxBodySize(0)
        if (postBody != null) {
            request.method(Connection.Method.POST)
                .header("Content-Type", "application/json")
                .requestBody(postBody)
        }
        return request.execute().body()
    }
}
