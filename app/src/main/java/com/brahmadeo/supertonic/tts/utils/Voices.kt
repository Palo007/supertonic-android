package com.brahmadeo.supertonic.tts.utils

import android.content.Context
import android.net.Uri
import com.brahmadeo.supertonic.tts.R
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/** The voice styles of a model: the ten that come with it and the user's own. A voice is known by its file name. */
object Voices {
    private val BUILT_IN = mapOf(
        "M1.json" to R.string.voice_m1,
        "M2.json" to R.string.voice_m2,
        "M3.json" to R.string.voice_m3,
        "M4.json" to R.string.voice_m4,
        "M5.json" to R.string.voice_m5,
        "F1.json" to R.string.voice_f1,
        "F2.json" to R.string.voice_f2,
        "F3.json" to R.string.voice_f3,
        "F4.json" to R.string.voice_f4,
        "F5.json" to R.string.voice_f5
    )

    fun isBuiltIn(file: String): Boolean = BUILT_IN.keys.any { it.equals(file, ignoreCase = true) }

    /** The name shown to the user. */
    fun label(context: Context, file: String): String =
        BUILT_IN[file]?.let { context.getString(it) } ?: file.removeSuffix(".json")

    /** All voices of model [version], the user's own first, then by name. */
    fun list(context: Context, version: String): List<String> {
        val own = dir(context, version).list().orEmpty().filter { it.endsWith(".json") && it !in BUILT_IN }
        return (own + BUILT_IN.keys).sortedWith(compareBy({ it in BUILT_IN }, { label(context, it).lowercase() }))
    }

    /** Copies the voice style [uri] into model [version] and returns its file name, or null if it isn't a voice style. */
    fun import(context: Context, version: String, uri: Uri): String? {
        val json = context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() } ?: return null
        try {
            val style = JSONObject(json)
            if (!style.has("style_ttl") || !style.has("style_dp")) return null
        } catch (_: JSONException) {
            return null
        }

        // ';' separates the parts of a mixed voice in the engine's style argument
        val given = uri.displayName(context.contentResolver).orEmpty()
            .replace(Regex("\\.json$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[\\\\/:*?\"<>|;]"), "_")
            .ifBlank { "custom_voice_${System.currentTimeMillis()}" }
        val name = if (isBuiltIn("$given.json")) "custom_$given" else given
        val dir = dir(context, version).apply { mkdirs() }
        val file = generateSequence(0) { it + 1 }
            .map { File(dir, if (it == 0) "$name.json" else "${name}_$it.json") }
            .first { !it.exists() }
        file.writeText(json)
        return file.name
    }

    fun delete(context: Context, version: String, file: String): Boolean = File(dir(context, version), file).delete()

    private fun dir(context: Context, version: String) = File(context.filesDir, "$version/voice_styles")
}
