package com.brahmadeo.supertonic.tts.summary

import android.content.Context

object SummaryPrefs {
    const val DEFAULT_MODEL = "gemini-flash-latest"
    const val FALLBACK_MODEL = "gemini-flash-lite-latest"

    private const val FILE = "SupertonicPrefs"
    private const val KEY_API = "summary_api_key"
    private const val KEY_STYLE = "summary_default_style"
    private const val KEY_MODEL = "summary_model"

    private fun p(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun apiKey(ctx: Context): String? = p(ctx).getString(KEY_API, null)?.trim()?.takeIf { it.isNotEmpty() }
    fun setApiKey(ctx: Context, key: String) { p(ctx).edit().putString(KEY_API, key.trim()).apply() }

    fun defaultStyle(ctx: Context): SummaryStyle = SummaryStyle.fromKey(p(ctx).getString(KEY_STYLE, null))
    fun setDefaultStyle(ctx: Context, style: SummaryStyle) { p(ctx).edit().putString(KEY_STYLE, style.key).apply() }

    fun model(ctx: Context): String = p(ctx).getString(KEY_MODEL, null)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_MODEL
    fun setModel(ctx: Context, model: String) {
        val m = model.trim()
        p(ctx).edit().apply { if (m.isEmpty()) remove(KEY_MODEL) else putString(KEY_MODEL, m) }.apply()
    }
}
