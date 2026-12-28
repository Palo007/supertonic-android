package com.brahmadeo.supertonic.tts.summary

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

object GeminiSummarizer {
    private const val TAG = "GeminiSummarizer"
    private const val MAX_INPUT_CHARS = 120_000
    private const val BASE = "https://generativelanguage.googleapis.com/v1beta/"
    private const val MAX_RETRY_DELAY_MS = 20_000L
    /** After the first words arrived, a gap this long between chunks counts as a dead stream. */
    private const val STALL_MS = 30_000L
    private val KEY_ERROR = Regex("API[ _]key", RegexOption.IGNORE_CASE)

    /** Thinking levels we ask for in fast mode, most aggressive first. null = no thinkingConfig. */
    private enum class Thinking { MINIMAL, LOW, BUDGET0, NONE }

    private sealed class Outcome {
        class Ok(val text: String) : Outcome()
        class Empty(val blocked: Boolean) : Outcome()
        class Http(val code: Int, val body: String, val retryAfterMs: Long?) : Outcome()
        object FirstAnswerTimeout : Outcome()
        class Io(val e: IOException) : Outcome()
    }

    suspend fun summarize(context: Context, source: SourceText, style: SummaryStyle, forcedLanguage: String? = null): String =
        withContext(Dispatchers.IO) {
            val key = SummaryPrefs.apiKey(context) ?: throw SummaryException(SummaryFailure.NO_API_KEY)
            if (source.text.isBlank()) throw SummaryException(SummaryFailure.NO_TEXT, "empty text")
            val text = cutAtSentence(source.text.trim(), MAX_INPUT_CHARS, MAX_INPUT_CHARS / 2)
            val fallback = SummaryLanguages.byCode(SummaryPrefs.fallbackLang(context)).englishName
            val allowedNames = SummaryLanguages.englishNames(SummaryPrefs.allowedLangs(context))
            val prompt = buildPrompt(style, source.kind, text.length, allowedNames, fallback, forcedLanguage)
            val firstAnswerMs = SummaryPrefs.timeoutSec(context) * 1000L
            val fast = SummaryPrefs.fastThinking(context)
            val models = QuotaTracker.order(context, listOf(SummaryPrefs.model(context), SummaryPrefs.secondaryModel(context)))
            Log.d(TAG, "start order=$models chars=${text.length} style=${style.key} timeout=${firstAnswerMs}ms fast=$fast")

            var lastFailure: SummaryException? = null
            for ((i, model) in models.withIndex()) {
                val isLast = i == models.lastIndex
                var retries = 0
                var thinking = if (fast) savedThinking(context, model) ?: initialThinking(model) else Thinking.NONE
                while (true) {
                    ensureActive()
                    // The last model gets more time: there is nothing left to switch to.
                    val limitMs = if (isLast) maxOf(firstAnswerMs * 3, 60_000L) else firstAnswerMs
                    val t0 = System.currentTimeMillis()
                    val r = attempt(model, key, buildBody(prompt, text, thinking), limitMs)
                    val dt = System.currentTimeMillis() - t0
                    ensureActive()
                    if (r is Outcome.Ok || r is Outcome.Empty || r is Outcome.FirstAnswerTimeout ||
                        (r is Outcome.Http && r.code == 429)) QuotaTracker.recordRequest(context, model)
                    // Set when the last model is worth one more try after this long.
                    var retryAfter: Long? = null
                    when (r) {
                        is Outcome.Ok -> {
                            Log.d(TAG, "ok model=$model thinking=$thinking ${dt}ms chars=${r.text.length}")
                            if (fast && savedThinking(context, model) != thinking) {
                                context.getSharedPreferences(GeminiModels.FILE, Context.MODE_PRIVATE).edit()
                                    .putString("thinking_$model", thinking.name).apply()
                            }
                            return@withContext r.text
                        }
                        is Outcome.Empty -> {
                            Log.d(TAG, "empty model=$model blocked=${r.blocked}")
                            if (r.blocked) throw SummaryException(SummaryFailure.BLOCKED)
                            lastFailure = SummaryException(SummaryFailure.EMPTY_RESPONSE)
                        }
                        Outcome.FirstAnswerTimeout -> {
                            Log.d(TAG, "no answer from $model within ${limitMs}ms, switching")
                            lastFailure = SummaryException(SummaryFailure.TIMEOUT)
                        }
                        is Outcome.Io -> {
                            Log.d(TAG, "io error model=$model ${r.e.javaClass.simpleName} after ${dt}ms")
                            lastFailure = SummaryException(SummaryFailure.NETWORK, r.e.message, r.e)
                            retryAfter = 1500L
                        }
                        is Outcome.Http -> {
                            Log.d(TAG, "model=$model status=${r.code} ${dt}ms")
                            val c = r.code
                            when {
                                // Other 403s are about this model or region: the other model may still work.
                                c == 401 || (c == 403 && KEY_ERROR.containsMatchIn(r.body)) ->
                                    throw SummaryException(SummaryFailure.BAD_API_KEY)
                                c == 400 && (r.body.contains("API_KEY_INVALID") || r.body.contains("API key not valid")) ->
                                    throw SummaryException(SummaryFailure.BAD_API_KEY)
                                c == 400 && thinking != Thinking.NONE && r.body.contains("hinking") -> {
                                    thinking = downgrade(thinking)
                                    Log.d(TAG, "model=$model rejected thinking setting, now $thinking")
                                    continue
                                }
                                c == 429 -> {
                                    val perDay = r.body.contains("PerDay")
                                    val delayMs = r.retryAfterMs ?: retryDelayFromBody(r.body)
                                    val limit = if (perDay) dailyLimitFromBody(r.body) else null
                                    QuotaTracker.recordQuotaHit(context, model, perDay, limit, delayMs)
                                    lastFailure = SummaryException(SummaryFailure.QUOTA)
                                    if (!perDay && (delayMs ?: 0L) <= MAX_RETRY_DELAY_MS) retryAfter = delayMs ?: 2000L
                                }
                                c == 404 -> lastFailure = SummaryException(SummaryFailure.UNKNOWN,
                                    apiMessage(r.body).ifEmpty { "model not found: $model" })
                                c == 408 || c in 500..599 -> {
                                    lastFailure = SummaryException(SummaryFailure.UNKNOWN,
                                        apiMessage(r.body).ifEmpty { "HTTP $c" })
                                    retryAfter = 2000L
                                }
                                else -> lastFailure = SummaryException(SummaryFailure.UNKNOWN, apiMessage(r.body).ifEmpty { "HTTP $c" })
                            }
                        }
                    }
                    if (retryAfter != null && isLast && retries < 1) { retries++; delay(jitter(retryAfter)); continue }
                    break // try the next model
                }
            }
            throw lastFailure ?: SummaryException(SummaryFailure.UNKNOWN)
        }

    /** Thinking setting that last worked for [model], saved across app restarts. */
    private fun savedThinking(ctx: Context, model: String): Thinking? =
        ctx.getSharedPreferences(GeminiModels.FILE, Context.MODE_PRIVATE).getString("thinking_$model", null)
            ?.let { n -> Thinking.entries.firstOrNull { it.name == n } }

    private fun initialThinking(model: String): Thinking = when {
        model.startsWith("gemini-2.5-pro") -> Thinking.NONE // cannot turn thinking off
        model.startsWith("gemini-2.5") -> Thinking.BUDGET0
        model.startsWith("gemini-2") || model.startsWith("gemini-1") -> Thinking.NONE
        else -> Thinking.MINIMAL // gemini-3+ and the -latest aliases
    }

    private fun downgrade(t: Thinking): Thinking = when (t) {
        Thinking.MINIMAL -> Thinking.LOW
        else -> Thinking.NONE
    }

    /** A connection to [path] of the Gemini API, authorised with [key]. */
    internal fun openGemini(path: String, key: String, readTimeoutMs: Int): HttpURLConnection =
        (URL(BASE + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = readTimeoutMs
            setRequestProperty("x-goog-api-key", key)
        }

    /**
     * One streaming request. Gives up with [Outcome.FirstAnswerTimeout] if no words arrive within
     * [firstAnswerMs]; the connection is closed from a watchdog so the blocking read fails at once.
     */
    private suspend fun attempt(model: String, key: String, body: String, firstAnswerMs: Long): Outcome = coroutineScope {
        val c = openGemini("models/" + java.net.URLEncoder.encode(model, "UTF-8") + ":streamGenerateContent?alt=sse",
            key, (firstAnswerMs + STALL_MS).toInt())
        val gotText = AtomicBoolean(false)
        val timedOut = AtomicBoolean(false)
        val done = AtomicBoolean(false)
        val watchdog = launch(start = CoroutineStart.ATOMIC) {
            try {
                delay(firstAnswerMs)
                if (!gotText.get()) { timedOut.set(true); runCatching { c.disconnect() } }
                awaitCancellation()
            } finally {
                if (!done.get()) runCatching { c.disconnect() } // cancelled by the caller
            }
        }
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            if (code !in 200..299) {
                val text = c.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                val ra = c.getHeaderField("Retry-After")?.trim()?.toLongOrNull()?.let { it * 1000 }
                return@coroutineScope Outcome.Http(code, text, ra)
            }
            val sb = StringBuilder()
            var finish = ""
            var blocked = false
            c.inputStream.bufferedReader(Charsets.UTF_8).use { rd ->
                while (true) {
                    val line = rd.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val json = try { JSONObject(line.substring(5).trim()) } catch (e: Exception) { continue }
                    json.optJSONObject("error")?.let { err ->
                        return@coroutineScope Outcome.Http(err.optInt("code", 500), JSONObject().put("error", err).toString(), null)
                    }
                    if (json.optJSONObject("promptFeedback")?.has("blockReason") == true) blocked = true
                    val cand = json.optJSONArray("candidates")?.optJSONObject(0) ?: continue
                    cand.optString("finishReason").takeIf { it.isNotEmpty() }?.let { finish = it }
                    val parts = cand.optJSONObject("content")?.optJSONArray("parts") ?: continue
                    for (i in 0 until parts.length()) {
                        val p = parts.optJSONObject(i) ?: continue
                        if (p.optBoolean("thought", false)) continue
                        val t = p.optString("text", "")
                        if (t.isNotEmpty()) { sb.append(t); gotText.set(true) }
                    }
                }
            }
            if (finish == "MAX_TOKENS") Log.w(TAG, "summary truncated (MAX_TOKENS), chars=${sb.length}")
            val out = clean(sb.toString())
            if (out.isEmpty()) {
                Outcome.Empty(blocked || finish in setOf("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST"))
            } else {
                Outcome.Ok(out)
            }
        } catch (e: IOException) {
            if (timedOut.get()) Outcome.FirstAnswerTimeout else Outcome.Io(e)
        } finally {
            done.set(true)
            watchdog.cancel()
            runCatching { c.disconnect() }
        }
    }

    private fun jitter(ms: Long): Long = (ms * (0.75 + Random.nextDouble() * 0.5)).toLong()

    private fun buildBody(prompt: String, text: String, thinking: Thinking): String {
        val escaped = text.replace("</source_text", "<\\/source_text")
        return JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt))))
            .put("contents", JSONArray().put(JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", "<source_text>\n$escaped\n</source_text>")))))
            .put("generationConfig", JSONObject().put("temperature", 0.3).put("maxOutputTokens", 32768).apply {
                when (thinking) {
                    Thinking.MINIMAL -> put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal"))
                    Thinking.LOW -> put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))
                    Thinking.BUDGET0 -> put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                    Thinking.NONE -> Unit
                }
            })
            .toString()
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun errorDetails(body: String): List<JSONObject> = try {
        JSONObject(body).optJSONObject("error")?.optJSONArray("details").objects()
    } catch (e: Exception) { emptyList() }

    private fun errorMessage(body: String): String = try {
        JSONObject(body).optJSONObject("error")?.optString("message", "") ?: ""
    } catch (e: Exception) { "" }

    private fun apiMessage(body: String): String = errorMessage(body).trim().take(200)

    private fun retryDelayFromBody(body: String): Long? =
        errorDetails(body).firstNotNullOfOrNull { it.optString("retryDelay").removeSuffix("s").toDoubleOrNull() }
            ?.let { (it * 1000).toLong() }

    /**
     * Daily request limit from a 429 body. Prefers a PerDay violation's quotaValue; falls back to
     * "limit: N" in the message only when the message names exactly one limit.
     */
    private fun dailyLimitFromBody(body: String): Int? =
        errorDetails(body).flatMap { it.optJSONArray("violations").objects() }
            .mapNotNull { if (it.optString("quotaId").contains("PerDay")) it.optString("quotaValue").toIntOrNull() else null }
            .lastOrNull()
            ?: Regex("limit: (\\d+)").findAll(errorMessage(body)).toList().singleOrNull()
                ?.groupValues?.get(1)?.toIntOrNull()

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
