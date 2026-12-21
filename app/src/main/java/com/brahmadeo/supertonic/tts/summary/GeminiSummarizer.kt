package com.brahmadeo.supertonic.tts.summary

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.random.Random

object GeminiSummarizer {
    private const val TAG = "GeminiSummarizer"
    private const val MAX_INPUT_CHARS = 120_000
    private const val BUDGET_MS = 150_000L
    private const val MAX_RETRY_DELAY_MS = 20_000L
    private const val MAX_RETRIES = 2

    private class Http(val code: Int, val body: String, val retryAfterMs: Long?)

    suspend fun summarize(context: Context, source: SourceText, style: SummaryStyle, forcedLanguage: String? = null): String =
        withContext(Dispatchers.IO) {
            val key = SummaryPrefs.apiKey(context) ?: throw SummaryException(SummaryFailure.NO_API_KEY)
            if (source.text.isBlank()) throw SummaryException(SummaryFailure.NO_TEXT, "empty text")
            val text = truncate(source.text.trim())
            val fallback = SummaryLanguages.byCode(SummaryPrefs.fallbackLang(context)).englishName
            val allowedNames = SummaryLanguages.englishNames(SummaryPrefs.allowedLangs(context))
            val body = buildBody(buildPrompt(style, source.kind, allowedNames, fallback, forcedLanguage), text)
            val start = System.currentTimeMillis()
            var model = SummaryPrefs.model(context)
            var switched = false
            var retries429 = 0
            var retries5xx = 0
            Log.d(TAG, "start model=$model chars=${text.length} style=${style.key}")

            while (true) {
                ensureActive()
                if (System.currentTimeMillis() - start > BUDGET_MS) {
                    throw SummaryException(SummaryFailure.NETWORK, "timeout budget exceeded")
                }
                val r = try {
                    post(model, key, body)
                } catch (e: IOException) {
                    Log.d(TAG, "io error ${e.javaClass.simpleName}")
                    throw SummaryException(SummaryFailure.NETWORK, e.message, e)
                }
                Log.d(TAG, "model=$model status=${r.code} len=${r.body.length}")
                when {
                    r.code in 200..299 -> return@withContext parse(r.body)
                    r.code == 401 || r.code == 403 -> throw SummaryException(SummaryFailure.BAD_API_KEY)
                    r.code == 400 && (r.body.contains("API_KEY_INVALID") || r.body.contains("API key not valid")) ->
                        throw SummaryException(SummaryFailure.BAD_API_KEY)
                    r.code == 429 -> {
                        val perDay = r.body.contains("PerDay")
                        val delayMs = r.retryAfterMs ?: retryDelayFromBody(r.body)
                        if (!perDay && retries429 < MAX_RETRIES && (delayMs == null || delayMs <= MAX_RETRY_DELAY_MS)) {
                            retries429++
                            delay(jitter(delayMs ?: (1000L shl retries429)))
                            continue
                        }
                        if (!switched && model != SummaryPrefs.FALLBACK_MODEL) {
                            switched = true; model = SummaryPrefs.FALLBACK_MODEL; retries429 = 0
                            continue
                        }
                        throw SummaryException(SummaryFailure.QUOTA)
                    }
                    r.code == 404 -> {
                        if (!switched && model != SummaryPrefs.FALLBACK_MODEL) {
                            switched = true; model = SummaryPrefs.FALLBACK_MODEL
                            continue
                        }
                        throw SummaryException(SummaryFailure.UNKNOWN, apiMessage(r.body).ifEmpty { "model not found: $model" })
                    }
                    r.code == 408 || r.code in 500..599 -> {
                        if (retries5xx < 3) {
                            val base = 1000L shl retries5xx
                            retries5xx++
                            delay(jitter(base))
                            continue
                        }
                        throw SummaryException(SummaryFailure.UNKNOWN, "HTTP ${r.code}")
                    }
                    else -> throw SummaryException(SummaryFailure.UNKNOWN, apiMessage(r.body).ifEmpty { "HTTP ${r.code}" })
                }
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }

    private fun jitter(ms: Long): Long = (ms * (0.75 + Random.nextDouble() * 0.5)).toLong()

    private fun truncate(s: String): String {
        if (s.length <= MAX_INPUT_CHARS) return s
        val cut = s.substring(0, MAX_INPUT_CHARS)
        val idx = cut.lastIndexOfAny(charArrayOf('.', '!', '?', '\n', '。'))
        return if (idx > MAX_INPUT_CHARS / 2) cut.substring(0, idx + 1) else cut
    }

    private fun buildBody(prompt: String, text: String): String {
        val escaped = text.replace("</source_text", "<\\/source_text")
        return JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt))))
            .put("contents", JSONArray().put(JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", "<source_text>\n$escaped\n</source_text>")))))
            .put("generationConfig", JSONObject().put("temperature", 0.3).put("maxOutputTokens", 32768))
            .toString()
    }

    private fun post(model: String, key: String, body: String): Http {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/${java.net.URLEncoder.encode(model, "UTF-8")}:generateContent")
        val c = url.openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = 90_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("x-goog-api-key", key)
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val ra = c.getHeaderField("Retry-After")?.trim()?.toLongOrNull()?.let { it * 1000 }
            return Http(code, text, ra)
        } finally {
            c.disconnect()
        }
    }

    private fun retryDelayFromBody(body: String): Long? = try {
        val details = JSONObject(body).optJSONObject("error")?.optJSONArray("details")
        var out: Long? = null
        if (details != null) for (i in 0 until details.length()) {
            val s = details.optJSONObject(i)?.optString("retryDelay", "") ?: ""
            if (s.isNotEmpty()) {
                s.removeSuffix("s").toDoubleOrNull()?.let { out = (it * 1000).toLong() }
            }
        }
        out
    } catch (e: Exception) { null }

    private fun errorMessage(body: String): String = try {
        JSONObject(body).optJSONObject("error")?.optString("message", "") ?: ""
    } catch (e: Exception) { "" }

    private fun apiMessage(body: String): String = errorMessage(body).trim().take(200)

    private fun parse(body: String): String {
        val root = try { JSONObject(body) } catch (e: Exception) {
            throw SummaryException(SummaryFailure.UNKNOWN, "bad response", e)
        }
        val cands = root.optJSONArray("candidates")
        if (cands == null || cands.length() == 0) {
            if (root.optJSONObject("promptFeedback")?.has("blockReason") == true) {
                throw SummaryException(SummaryFailure.BLOCKED)
            }
            throw SummaryException(SummaryFailure.EMPTY_RESPONSE)
        }
        val cand = cands.getJSONObject(0)
        val parts = cand.optJSONObject("content")?.optJSONArray("parts")
        val sb = StringBuilder()
        if (parts != null) for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            if (p.optBoolean("thought", false)) continue
            sb.append(p.optString("text", ""))
        }
        val out = clean(sb.toString())
        val finish = cand.optString("finishReason")
        if (out.isNotEmpty() && finish == "MAX_TOKENS") Log.w(TAG, "summary truncated (MAX_TOKENS), chars=${out.length}")
        if (out.isEmpty()) {
            when (finish) {
                "SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST" -> throw SummaryException(SummaryFailure.BLOCKED)
            }
            throw SummaryException(SummaryFailure.EMPTY_RESPONSE)
        }
        Log.d(TAG, "summary chars=${out.length}")
        return out
    }

    /** Strip markdown leftovers so TTS doesn't read symbols. Keeps "\n\n" paragraph breaks. */
    internal fun clean(raw: String): String {
        var s = raw.replace("\r\n", "\n").replace('\r', '\n')
        s = s.replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
        s = s.replace(Regex("(?m)^\\s{0,3}#{1,6}\\s*"), "")
        s = s.replace(Regex("(?m)^\\s*(?:[-*•]|\\d+[.)])\\s+"), "")
        s = s.replace("**", "").replace("__", "").replace("`", "").replace("*", "")
        s = s.replace(Regex("[ \\t]+"), " ")
        s = s.replace(Regex(" ?\\n ?"), "\n")
        s = s.replace(Regex("\\n{2,}"), "\n\n")
        return s.trim()
    }
}
