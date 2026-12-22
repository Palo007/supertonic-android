package com.brahmadeo.supertonic.tts.summary

import android.content.Context

object SummaryPrefs {
    const val DEFAULT_MODEL = "gemini-3.1-flash-lite"
    const val DEFAULT_SECONDARY = "gemini-3.5-flash-lite"
    const val DEFAULT_TIMEOUT_SEC = 20
    val TIMEOUT_CHOICES = listOf(10, 20, 30, 60, 120)

    private const val FILE = "SupertonicPrefs"
    private const val SECRETS = "Secrets"
    private const val KEY_API = "summary_api_key"
    private const val KEY_STYLE = "summary_default_style"
    private const val KEY_MODEL = "summary_model"
    private const val KEY_MODEL2 = "summary_model_secondary"
    private const val KEY_TIMEOUT = "summary_first_token_timeout"
    private const val KEY_FAST = "summary_fast_thinking"
    private const val KEY_LANGS = "summary_allowed_langs"
    private const val KEY_RESULT_MODE = "summary_result_mode"
    private const val KEY_OUT_LANG = "summary_output_lang"
    private const val KEY_FALLBACK = "summary_fallback_lang"

    private fun p(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The key has its own file so that backups can leave it out. */
    private fun secrets(ctx: Context) = ctx.getSharedPreferences(SECRETS, Context.MODE_PRIVATE)

    /**
     * Moves a key still stored in the old file. The old copy is removed only after the new one is
     * on disk: a lost key cannot be recovered.
     */
    @Synchronized
    fun apiKey(ctx: Context): String? {
        var key = secrets(ctx).getString(KEY_API, null)
        if (key == null) {
            key = p(ctx).getString(KEY_API, null)
            if (key != null && secrets(ctx).edit().putString(KEY_API, key).commit()) {
                p(ctx).edit().remove(KEY_API).apply()
            }
        }
        return key?.trim()?.takeIf { it.isNotEmpty() }
    }

    @Synchronized
    fun setApiKey(ctx: Context, key: String) {
        val edit = secrets(ctx).edit().putString(KEY_API, key.trim())
        if (!p(ctx).contains(KEY_API)) edit.apply()
        else if (edit.commit()) p(ctx).edit().remove(KEY_API).apply()
    }

    fun defaultStyle(ctx: Context): SummaryStyle = SummaryStyle.fromKey(p(ctx).getString(KEY_STYLE, null))
    fun setDefaultStyle(ctx: Context, style: SummaryStyle) { p(ctx).edit().putString(KEY_STYLE, style.key).apply() }

    fun model(ctx: Context): String = p(ctx).getString(KEY_MODEL, null)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_MODEL
    fun setModel(ctx: Context, model: String) {
        val m = model.trim()
        p(ctx).edit().apply { if (m.isEmpty()) remove(KEY_MODEL) else putString(KEY_MODEL, m) }.apply()
    }

    fun secondaryModel(ctx: Context): String =
        p(ctx).getString(KEY_MODEL2, null)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_SECONDARY
    fun setSecondaryModel(ctx: Context, model: String) { p(ctx).edit().putString(KEY_MODEL2, model.trim()).apply() }

    /** Seconds to wait for the first words from a model before switching to the other one. */
    fun timeoutSec(ctx: Context): Int = p(ctx).getInt(KEY_TIMEOUT, DEFAULT_TIMEOUT_SEC).coerceIn(5, 300)
    fun setTimeoutSec(ctx: Context, sec: Int) { p(ctx).edit().putInt(KEY_TIMEOUT, sec).apply() }

    /** Ask thinking models to think as little as possible (faster, usually fine for summaries). */
    fun fastThinking(ctx: Context): Boolean = p(ctx).getBoolean(KEY_FAST, true)
    fun setFastThinking(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean(KEY_FAST, on).apply() }

    /** Language used when the source language is not approved. Always one of [SummaryLanguages.all]. */
    fun fallbackLang(ctx: Context): String {
        val stored = p(ctx).getString(KEY_FALLBACK, null)
        return stored?.takeIf { c -> SummaryLanguages.all.any { it.code == c } } ?: SummaryLanguages.ENGLISH
    }

    /** Sets the fallback language and makes sure it is also an approved language. */
    fun setFallbackLang(ctx: Context, code: String) {
        val langs = HashSet(allowedLangs(ctx))
        langs.add(code)
        p(ctx).edit().putString(KEY_FALLBACK, code).putStringSet(KEY_LANGS, langs).apply()
    }

    /** Approved summary languages; the fallback language is always included. */
    fun allowedLangs(ctx: Context): Set<String> {
        val stored = p(ctx).getStringSet(KEY_LANGS, null)
        val copy: MutableSet<String> = if (stored == null) mutableSetOf("en", "sk") else HashSet(stored)
        copy.add(fallbackLang(ctx))
        return copy
    }

    fun setAllowedLangs(ctx: Context, langs: Set<String>) {
        val copy = HashSet(langs)
        copy.add(fallbackLang(ctx))
        p(ctx).edit().putStringSet(KEY_LANGS, copy).apply()
    }

    fun resultMode(ctx: Context): SummaryResultMode {
        val k = p(ctx).getString(KEY_RESULT_MODE, null)
        return SummaryResultMode.entries.firstOrNull { it.key == k } ?: SummaryResultMode.SHOW_FIRST
    }
    fun setResultMode(ctx: Context, mode: SummaryResultMode) { p(ctx).edit().putString(KEY_RESULT_MODE, mode.key).apply() }

    /** Forced output language code for in-app summaries; null = auto (same as the text). */
    fun outputLang(ctx: Context): String? =
        p(ctx).getString(KEY_OUT_LANG, null)?.takeIf { c -> SummaryLanguages.all.any { it.code == c } }
    fun setOutputLang(ctx: Context, code: String?) {
        p(ctx).edit().apply { if (code == null) remove(KEY_OUT_LANG) else putString(KEY_OUT_LANG, code) }.apply()
    }
}
