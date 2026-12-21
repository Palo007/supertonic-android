package com.brahmadeo.supertonic.tts.summary

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneId

/**
 * Text models offered in the model dropdowns. The live list comes from the ListModels API
 * (only what this API key can use) and is cached; [BUILTIN] is used until it has been fetched.
 */
object GeminiModels {
    private const val TAG = "GeminiModels"
    private const val FILE = "SummaryModels"
    private const val KEY_LIST = "list"
    private const val KEY_FETCHED = "fetched_at"

    val BUILTIN = listOf(
        "gemini-3.1-flash-lite",
        "gemini-3.5-flash-lite",
        "gemini-3-flash-preview",
        "gemini-3.5-flash",
        "gemini-3.6-flash",
        "gemini-3.7-flash",
        "gemini-3.8-flash",
        "gemini-flash-lite-latest",
        "gemini-flash-latest",
        "gemini-pro-latest",
    )

    /** Models that are not plain text generators. */
    private val EXCLUDE = Regex("tts|image|audio|live|embedding|banana|lyria|veo|imagen|robotics|computer-use|customtools|aqa|learnlm|gemma|omni")

    private fun p(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Cached live list, or [BUILTIN]. */
    fun cached(ctx: Context): List<String> {
        val raw = p(ctx).getString(KEY_LIST, null) ?: return BUILTIN
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map { a.getString(it) }.takeIf { it.isNotEmpty() } ?: BUILTIN
        } catch (e: Exception) { BUILTIN }
    }

    /** Fetches the model list for [key] and caches it. Returns null on failure. */
    suspend fun refresh(ctx: Context, key: String): List<String>? = withContext(Dispatchers.IO) {
        try {
            val out = ArrayList<String>()
            var pageToken: String? = null
            do {
                val q = "pageSize=200" + (pageToken?.let { "&pageToken=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")
                val c = URL("https://generativelanguage.googleapis.com/v1beta/models?$q").openConnection() as HttpURLConnection
                val body = try {
                    c.connectTimeout = 15_000
                    c.readTimeout = 20_000
                    c.setRequestProperty("x-goog-api-key", key)
                    if (c.responseCode !in 200..299) {
                        Log.d(TAG, "list failed HTTP ${c.responseCode}")
                        return@withContext null
                    }
                    c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } finally { c.disconnect() }
                val root = JSONObject(body)
                val models = root.optJSONArray("models") ?: JSONArray()
                for (i in 0 until models.length()) {
                    val m = models.optJSONObject(i) ?: continue
                    val methods = m.optJSONArray("supportedGenerationMethods") ?: continue
                    val gen = (0 until methods.length()).any { methods.optString(it) == "generateContent" }
                    val id = m.optString("name").removePrefix("models/")
                    if (gen && id.startsWith("gemini") && !EXCLUDE.containsMatchIn(id)) out.add(id)
                }
                pageToken = root.optString("nextPageToken").takeIf { it.isNotEmpty() }
            } while (pageToken != null)
            if (out.isEmpty()) return@withContext null
            val sorted = out.distinct().sortedWith(compareBy({ rank(it) }, { it }))
            p(ctx).edit()
                .putString(KEY_LIST, JSONArray(sorted).toString())
                .putLong(KEY_FETCHED, System.currentTimeMillis())
                .apply()
            sorted
        } catch (e: Exception) {
            Log.d(TAG, "list error ${e.javaClass.simpleName}")
            null
        }
    }

    /** Lite first (fast), then flash, then the rest; aliases last. */
    private fun rank(id: String): Int = when {
        id.endsWith("-latest") -> 3
        "lite" in id -> 0
        "flash" in id -> 1
        else -> 2
    }
}

/**
 * Local quota bookkeeping. Gemini has no API to read the remaining quota, so we count our own
 * requests per model per quota day (the free tier resets at midnight Pacific time), learn the
 * daily limit from 429 responses ("limit: 20"), and remember when a model is blocked.
 */
object QuotaTracker {
    private const val FILE = "SummaryQuota"
    private val PACIFIC: ZoneId = ZoneId.of("America/Los_Angeles")

    private fun p(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun today(): String = LocalDate.now(PACIFIC).toString()
    private fun nextReset(): Long =
        LocalDate.now(PACIFIC).plusDays(1).atStartOfDay(PACIFIC).toInstant().toEpochMilli()

    data class Status(val usedToday: Int, val dailyLimit: Int?, val blockedUntil: Long?) {
        val exhausted: Boolean get() = blockedUntil != null || (dailyLimit != null && usedToday >= dailyLimit)
    }

    @Synchronized
    fun status(ctx: Context, model: String): Status {
        val pr = p(ctx)
        val used = if (pr.getString("day_$model", null) == today()) pr.getInt("count_$model", 0) else 0
        val limit = pr.getInt("limit_$model", -1).takeIf { it > 0 }
        val until = pr.getLong("blocked_$model", 0L).takeIf { it > System.currentTimeMillis() }
        return Status(used, limit, until)
    }

    @Synchronized
    fun recordRequest(ctx: Context, model: String) {
        val pr = p(ctx)
        val d = today()
        val n = if (pr.getString("day_$model", null) == d) pr.getInt("count_$model", 0) else 0
        pr.edit().putString("day_$model", d).putInt("count_$model", n + 1).apply()
    }

    /** Records a 429. [perDay] blocks the model until the next quota reset; otherwise for [retryMs]. */
    @Synchronized
    fun recordQuotaHit(ctx: Context, model: String, perDay: Boolean, limit: Int?, retryMs: Long?) {
        val now = System.currentTimeMillis()
        val until = when {
            perDay -> maxOf(nextReset(), now + (retryMs ?: 0L))
            else -> now + (retryMs ?: 30_000L).coerceIn(5_000L, 10 * 60_000L)
        }
        val e = p(ctx).edit().putLong("blocked_$model", until)
        if (perDay && limit != null && limit > 0) {
            e.putInt("limit_$model", limit)
            e.putString("day_$model", today()).putInt("count_$model", maxOf(limit, status(ctx, model).usedToday))
        }
        e.apply()
    }

    /**
     * The order to try models in. Models known to be blocked go last (they are still tried as a
     * last resort, in case our bookkeeping is stale); models at their learned daily limit go
     * after the ones with quota left.
     */
    fun order(ctx: Context, models: List<String>): List<String> =
        models.distinct().sortedBy { m ->
            val s = status(ctx, m)
            when {
                s.blockedUntil != null -> 2
                s.exhausted -> 1
                else -> 0
            }
        }
}
