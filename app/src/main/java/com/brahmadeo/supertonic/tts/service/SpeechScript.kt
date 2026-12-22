package com.brahmadeo.supertonic.tts.service

import android.content.Context
import com.brahmadeo.supertonic.tts.SupertonicTTS
import com.brahmadeo.supertonic.tts.utils.AssetManager
import com.brahmadeo.supertonic.tts.utils.PcmCache
import com.brahmadeo.supertonic.tts.utils.SpeechPlanner
import com.brahmadeo.supertonic.tts.utils.SpeechSpan
import com.brahmadeo.supertonic.tts.utils.TextNormalizer

/**
 * A text made ready for the engine: its sentences, the language and pause of each one, and the settings
 * that shape the sound. Playback, export, queue prefetch and the system voice all read through it, so
 * they split, normalize and cache alike. It splits the whole text: don't create it on the main thread.
 */
internal class SpeechScript(
    context: Context,
    version: String,
    text: String,
    lang: String,
    private val stylePath: String,
    val steps: Int,
    private val token: SupertonicTTS.CancelToken
) {
    private val normalizer = TextNormalizer()
    private val prefs = context.getSharedPreferences("SupertonicPrefs", Context.MODE_PRIVATE)
    private val autoLang = TextNormalizer.isAutoLangEnabled(context)
    private val gapSeconds = TextNormalizer.sentenceGapSeconds(context)
    private val isSupported: (String) -> Boolean = { AssetManager.isLanguageSupported(version, it) }
    private val plan = normalizer.splitWithPauses(text, SpeechPlanner.splitLang(lang, autoLang))
    /** One language per sentence (sticky across short ones); all [lang] when detection is off. */
    private val langs = SpeechPlanner.sentenceLangs(plan.sentences, lang, autoLang, isSupported)
    private val sibilanceMode: Int get() = prefs.getInt("sibilance_reduction_mode", 1)

    val modelPath: String = AssetManager.modelPath(context, version)
    val size: Int get() = plan.sentences.size

    /** A saved index, or the start when the text no longer has that sentence. */
    fun validIndex(index: Int): Int = if (index in 0 until size) index else 0

    /**
     * The normalized sentence. Usually one span; a confident language switch inside the sentence gives
     * several. Empty when nothing speakable is left (a URL, a markdown rule).
     */
    fun spans(index: Int): List<SpeechSpan> = normalizer.normalizeSpans(
        plan.sentences[index], langs[index], autoLang, prefs.getBoolean("is_advanced_normalization", false), isSupported
    )

    /** [span] in pieces of whole sentences, to have sound sooner. Never cut inside a sentence. */
    fun split(span: SpeechSpan): List<SpeechSpan> =
        if (!SpeechPlanner.isProgressive(span.lang)) listOf(span)
        else SupertonicTTS.chunkTextMax(span.text, span.lang, SpeechPlanner.PROGRESSIVE_MAX_LEN).map { SpeechSpan(it, span.lang) }

    /** About how many characters the first piece of a sentence has; 0 after the end. */
    fun firstPieceLength(index: Int): Int =
        if (index >= size) 0 else split(SpeechSpan(plan.sentences[index], langs[index])).first().text.length

    /** Silence after a sentence, as long as the layout asks for. [speed] is how much faster it will be played. */
    fun pause(index: Int, speed: Float = 1f): ByteArray =
        ByteArray((SupertonicTTS.getAudioSampleRate() * gapSeconds * plan.pauses[index] * speed).toInt() * 2)

    /** Null on error or when the token was cancelled. */
    fun synthesize(piece: SpeechSpan, speed: Float = 1f): ByteArray? = SupertonicTTS.generateAudio(
        modelPath, piece.text, piece.lang, stylePath, speed, steps, SpeechPlanner.VOLUME_BOOST_FACTOR, sibilanceMode, token
    )

    /** Key of these spans, spoken one after the other, in [PcmCache]. */
    fun cacheKey(spans: List<SpeechSpan>): String {
        val text = if (spans.size == 1) spans[0].text else spans.joinToString("\u0001") { it.lang + ":" + it.text }
        val lang = if (spans.size == 1) spans[0].lang else "mix"
        return PcmCache.key(modelPath, text, lang, stylePath, steps, sibilanceMode, SpeechPlanner.VOLUME_BOOST_FACTOR)
    }
}
