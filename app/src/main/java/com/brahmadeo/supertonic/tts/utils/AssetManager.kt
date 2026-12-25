package com.brahmadeo.supertonic.tts.utils

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import kotlin.time.Duration.Companion.seconds

/** The voice models, "v1" (English only, faster) and "v3" (all languages), each in its own folder under filesDir. */
object AssetManager {
    val V3_LANGUAGES = setOf(
        "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr",
        "hu", "id", "it", "lt", "lv", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk",
        "vi", "na"
    )

    private fun cleanLang(lang: String) = lang.lowercase().substringBefore("-").substringBefore("_")

    fun isLanguageSupported(version: String, lang: String): Boolean =
        if (version == "v1") cleanLang(lang) == "en" else cleanLang(lang) in V3_LANGUAGES

    fun sanitizeLanguageForModel(version: String, currentLang: String): String =
        if (isLanguageSupported(version, currentLang)) currentLang else "en"

    /**
     * The preferred engine if it speaks [lang]. Otherwise ("default", or "v2" saved by an older version) v3, the
     * best model for every language; v1 only for English while it is the one model in [ready].
     */
    fun resolveModelVersion(preferredEngine: String, lang: String, ready: Set<String>): String = when {
        preferredEngine in BASE_URLS && isLanguageSupported(preferredEngine, lang) -> preferredEngine
        cleanLang(lang) == "en" && "v3" !in ready && "v1" in ready -> "v1"
        else -> "v3"
    }

    fun readyVersions(context: Context): Set<String> = BASE_URLS.keys.filterTo(mutableSetOf()) { isVersionReady(context, it) }

    /** [resolveModelVersion] with the models that are on the phone. */
    fun modelFor(context: Context, preferredEngine: String, lang: String): String =
        resolveModelVersion(preferredEngine, lang, readyVersions(context))

    /**
     * [modelFor] plus the Slovak/English rule, for text the user didn't pick a language for (screen reader,
     * system voice): v1 would read Slovak as English, so v3 is used if it is downloaded.
     */
    fun versionFor(context: Context, preferredEngine: String, lang: String): String {
        val version = modelFor(context, preferredEngine, lang)
        return if (version == "v1" && TextNormalizer.isAutoLangEnabled(context) && isVersionReady(context, "v3")) "v3" else version
    }

    /** Bytes that [version] takes on the phone, imported voices and unfinished downloads included. */
    fun sizeOnDisk(context: Context, version: String): Long =
        File(context.filesDir, version).walk().filter { it.isFile }.sumOf { it.length() }

    fun modelPath(context: Context, version: String): String = File(context.filesDir, "$version/onnx").absolutePath

    fun libPath(context: Context): String = context.applicationInfo.nativeLibraryDir + "/libonnxruntime.so"

    /**
     * The style argument of the engine: "a" or, for a mix, "a;b;alpha". Names are reduced to their
     * file name; a missing [voice] falls back to [fallback], a missing [mixVoice] is left out.
     */
    fun stylePath(
        context: Context,
        version: String,
        voice: String,
        mixVoice: String? = null,
        alpha: Float = 0.5f,
        fallback: String = "F3.json"
    ): String {
        val dir = File(context.filesDir, "$version/voice_styles")
        fun style(name: String) = File(dir, File(name).name).takeIf { it.isFile }
        val first = style(voice) ?: File(dir, fallback)
        val second = mixVoice?.let { style(it) } ?: return first.absolutePath
        return "${first.absolutePath};${second.absolutePath};$alpha"
    }

    private const val TAG = "AssetManager"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 60_000
    private const val MAX_RETRIES = 3
    private const val BUFFER_SIZE = 65_536
    private const val PROGRESS_INTERVAL_MS = 100

    /** Pinned to a commit, so a resumed download never mixes two uploads. */
    private val BASE_URLS = mapOf(
        "v1" to "https://huggingface.co/supertone-oss-archive/supertonic/resolve/c6ad29bec69c380356a0cc393c75dc84a6b37e71",
        "v3" to "https://huggingface.co/supertone-oss-archive/supertonic-3/resolve/aafc6e32416a594460b32413efc49d7fe4ce6d46"
    )

    /**
     * The main network of v3, compressed to int8: the same sound, about twice as fast, a quarter of the size.
     * The other parts stay as published: compressing them brings no speed, and an int8 vocoder garbles the speech.
     */
    private val V3_NETWORK_URLS = listOf(
        "https://github.com/Palo007/supertonic-android/releases/download/model-v3-int8/supertonic-3-vector-estimator-int8.onnx",
        "https://huggingface.co/soniqo/Supertonic-3-ONNX-INT8/resolve/11f5965fd0bc7dfb191a16d83772fc658a3c03d8/onnx/vector_estimator.onnx"
    )
    private const val V3_NETWORK_SIZE = 65_360_765L
    private const val V3_NETWORK_SHA256 = "23a2100f2984e0af8705a99664eded73979b6ef2398e8b28f3f65afe5b856846"
    private const val NETWORK_FILE = "onnx/vector_estimator.onnx"

    private val MODEL_FILES = listOf(
        "onnx/duration_predictor.onnx",
        "onnx/text_encoder.onnx",
        NETWORK_FILE,
        "onnx/vocoder.onnx",
        "onnx/tts.json",
        "onnx/unicode_indexer.json",
        "voice_styles/M1.json", "voice_styles/M2.json", "voice_styles/M3.json", "voice_styles/M4.json", "voice_styles/M5.json",
        "voice_styles/F1.json", "voice_styles/F2.json", "voice_styles/F3.json", "voice_styles/F4.json", "voice_styles/F5.json"
    )

    fun isVersionReady(context: Context, version: String): Boolean {
        if (version !in BASE_URLS) return false
        val baseDir = File(context.filesDir, version)
        // Marker file ensures the entire batch was completed successfully
        return File(baseDir, ".ready").exists() && MODEL_FILES.all { File(baseDir, it).length() > 0 }
    }

    /** v3 from an older app version: it works, but [download] replaces its large, slow network. */
    fun isV3Outdated(context: Context): Boolean =
        isVersionReady(context, "v3") && isOldNetwork("v3", NETWORK_FILE, File(context.filesDir, "v3/$NETWORK_FILE"))

    private fun isOldNetwork(version: String, relativePath: String, file: File) =
        version == "v3" && relativePath == NETWORK_FILE && file.length() != V3_NETWORK_SIZE

    fun deleteVersion(context: Context, version: String) {
        File(context.filesDir, version).deleteRecursively()
    }

    /**
     * Downloads what is missing or outdated of [version]; an outdated file stays in use until its successor is complete.
     * [onProgress] gets the status, the fraction, the bytes done and the bytes in total.
     */
    suspend fun download(context: Context, version: String, onProgress: (String, Float, Long, Long) -> Unit) = withContext(Dispatchers.IO) {
        fun isV3Network(relativePath: String) = version == "v3" && relativePath == NETWORK_FILE
        fun url(relativePath: String) = "${BASE_URLS.getValue(version)}/$relativePath"
        val baseDir = File(context.filesDir, version)

        fun isDone(relativePath: String, file: File) = file.length() > 0 && !isOldNetwork(version, relativePath, file)

        // Pre-pass: probe every file's size upfront so the progress bar has a stable
        // denominator from the start (avoids jumpy / incorrect percentages mid-download).
        var totalBytes = 0L
        MODEL_FILES.forEachIndexed { index, relativePath ->
            onProgress("Probing assets (${index + 1}/${MODEL_FILES.size})", 0f, 0, 0)
            val targetFile = File(baseDir, relativePath)
            totalBytes += when {
                isDone(relativePath, targetFile) -> targetFile.length()
                isV3Network(relativePath) -> V3_NETWORK_SIZE
                else -> probeFileSize(url(relativePath))
            }
        }
        Log.d(TAG, "Pre-computed total size: $totalBytes bytes")

        var doneBytes = 0L
        fun report(status: String, bytes: Long) =
            onProgress(status, (bytes.toFloat() / totalBytes.coerceAtLeast(1)).coerceIn(0f, 1f), bytes, totalBytes)

        for (relativePath in MODEL_FILES) {
            val targetFile = File(baseDir, relativePath)
            if (isDone(relativePath, targetFile)) {
                report("Checking ${targetFile.name}", doneBytes + targetFile.length())
            } else {
                val status = "Downloading ${targetFile.name}"
                report(status, doneBytes)
                targetFile.parentFile?.mkdirs()
                var lastUpdate = 0L
                val isNetwork = isV3Network(relativePath)
                val urls = if (isNetwork) V3_NETWORK_URLS else listOf(url(relativePath))
                downloadFile(urls, targetFile, V3_NETWORK_SHA256.takeIf { isNetwork }) { fileBytes ->
                    val now = System.currentTimeMillis()
                    if (now - lastUpdate > PROGRESS_INTERVAL_MS) {
                        lastUpdate = now
                        report(status, doneBytes + fileBytes)
                    }
                }
                report(status, doneBytes + targetFile.length())
            }
            doneBytes += targetFile.length()
        }
        // Parts of another commit, left by an older app version, are never continued.
        baseDir.walk().filter { it.extension == "part" }.forEach { it.delete() }

        File(baseDir, ".ready").createNewFile()
        onProgress("Ready", 1.0f, doneBytes, totalBytes)
    }

    /**
     * Probes a remote file's total size without downloading it. Uses a one-byte range request
     * (Range: bytes=0-0) because HEAD responses from HuggingFace omit Content-Length for
     * redirected URLs, while a GET with a range header returns the full size in Content-Range.
     */
    private suspend fun probeFileSize(url: String): Long = get(url, { "bytes=0-0" }) { conn ->
        conn.getHeaderField("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull()
            ?: conn.contentLengthLong.coerceAtLeast(0)
    }

    /**
     * Downloads to a part file first and continues it after a failure. [urls] are copies of the same file: the next
     * one is used when one fails or, with [sha256], delivers a damaged file. [onProgress] gets the bytes of this file so far.
     */
    internal suspend fun downloadFile(urls: List<String>, targetFile: File, sha256: String?, onProgress: (Long) -> Unit) {
        // The hash or commit in the name keeps a part from being continued with another version of the file.
        val id = (sha256 ?: urls.first().substringAfter("/resolve/")).take(8)
        val partFile = File(targetFile.parent, "${targetFile.name}.$id.part")
        for (url in urls) {
            try {
                return downloadFile(url, partFile, targetFile, sha256, onProgress)
            } catch (e: IOException) {
                if (url == urls.last()) throw e
            }
        }
    }

    private suspend fun downloadFile(url: String, partFile: File, targetFile: File, sha256: String?, onProgress: (Long) -> Unit) {
        get(url, { partFile.length().takeIf { it > 0 }?.let { "bytes=$it-" } }) { conn ->
            if (conn.responseCode == 416) {
                partFile.delete()
                throw IOException("HTTP 416 for $url, starting over")
            }
            val appending = conn.responseCode == HttpURLConnection.HTTP_PARTIAL
            var fileBytes = if (appending) partFile.length() else 0L
            conn.inputStream.use { input ->
                FileOutputStream(partFile, appending).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                        fileBytes += bytesRead
                        onProgress(fileBytes)
                    }
                }
            }
            if (sha256 != null && sha256Of(partFile) != sha256) {
                partFile.delete()
                throw IOException("Damaged file from $url")
            }
            if (!partFile.renameTo(targetFile)) {
                throw IOException("Failed to rename ${partFile.name} to ${targetFile.absolutePath}")
            }
        }
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.forEachBlock(BUFFER_SIZE) { bytes, size -> digest.update(bytes, 0, size) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** GET with up to [MAX_RETRIES] attempts. [range] is asked again before each one, as a part file may have grown. */
    private suspend fun <T> get(url: String, range: () -> String?, onResponse: (HttpURLConnection) -> T): T {
        var lastException: Exception? = null
        repeat(MAX_RETRIES) { attempt ->
            var retryDelay = (attempt + 1).seconds
            val conn = URI(url).toURL().openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = READ_TIMEOUT_MS
                range()?.let { conn.setRequestProperty("Range", it) }
                val code = conn.responseCode
                if (code == 429) retryDelay = (conn.getHeaderField("Retry-After")?.toLongOrNull() ?: 60L).seconds
                if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL && code != 416) {
                    throw IOException("HTTP $code for $url")
                }
                return onResponse(conn)
            } catch (e: Exception) {
                lastException = e
                Log.w(TAG, "Attempt ${attempt + 1}/$MAX_RETRIES failed for $url: ${e.message}")
            } finally {
                conn.disconnect()
            }
            if (attempt < MAX_RETRIES - 1) delay(retryDelay)
        }
        throw lastException ?: IOException("Download failed after $MAX_RETRIES attempts")
    }
}
