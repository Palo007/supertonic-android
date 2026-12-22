package com.brahmadeo.supertonic.tts.service

import android.media.AudioFormat
import android.os.SystemClock
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import android.util.Log
import com.brahmadeo.supertonic.tts.SupertonicTTS
import com.brahmadeo.supertonic.tts.utils.AssetManager
import com.brahmadeo.supertonic.tts.utils.LexiconManager
import com.brahmadeo.supertonic.tts.utils.TextNormalizer
import com.brahmadeo.supertonic.tts.utils.TimeStretch
import java.io.File
import java.util.Locale

/** The app as a system voice, for other apps (TalkBack, Select to Speak, ebook readers). */
class SupertonicTextToSpeechService : TextToSpeechService() {

    private val prefs by lazy { getSharedPreferences("SupertonicPrefs", MODE_PRIVATE) }

    /** Of the request that runs now. The framework runs one at a time, but stops it from another thread. */
    @Volatile private var token = SupertonicTTS.CancelToken()

    companion object {
        private const val TAG = "SupertonicTTSService"
        /** Between the language and the style in a voice name: "sk-supertonic-F3". */
        private const val VOICE_SEPARATOR = "-supertonic-"
        private const val DEFAULT_VOICE = "F3.json"
        private const val CHUNK_BYTES = 4096
        /** Silence between pieces of one sentence, matching the native call() (0.1 s). */
        private const val PIECE_SILENCE_SEC = 0.1f
        /** Fastest rate honoured from the system TTS slider / Select to Speak (model speed x stretch). */
        private const val MAX_SYSTEM_RATE = 4.0f

        private val LANGUAGE_CODE_MAP = mapOf(
            "en" to "en", "eng" to "en",
            "ko" to "ko", "kor" to "ko",
            "es" to "es", "spa" to "es",
            "pt" to "pt", "por" to "pt",
            "fr" to "fr", "fra" to "fr", "fre" to "fr",
            "ja" to "ja", "jpn" to "ja",
            "ar" to "ar", "ara" to "ar",
            "bg" to "bg", "bul" to "bg",
            "cs" to "cs", "ces" to "cs", "cze" to "cs",
            "da" to "da", "dan" to "da",
            "de" to "de", "deu" to "de", "ger" to "de",
            "el" to "el", "ell" to "el", "gre" to "el",
            "et" to "et", "est" to "et",
            "fi" to "fi", "fin" to "fi",
            "hi" to "hi", "hin" to "hi",
            "hr" to "hr", "hrv" to "hr",
            "hu" to "hu", "hun" to "hu",
            "id" to "id", "ind" to "id",
            "it" to "it", "ita" to "it",
            "lt" to "lt", "lit" to "lt",
            "lv" to "lv", "lav" to "lv",
            "nl" to "nl", "nld" to "nl", "dut" to "nl",
            "pl" to "pl", "pol" to "pl",
            "ro" to "ro", "ron" to "ro", "rum" to "ro",
            "ru" to "ru", "rus" to "ru",
            "sk" to "sk", "slk" to "sk", "slo" to "sk",
            "sl" to "sl", "slv" to "sl",
            "sv" to "sv", "swe" to "sv",
            "tr" to "tr", "tur" to "tr",
            "uk" to "uk", "ukr" to "uk",
            "vi" to "vi", "vie" to "vi"
        )

        /** The 2-letter code of an ISO 639-1/639-2 language code or locale tag; null if no model speaks it. */
        private fun languageOf(lang: String?): String? =
            LANGUAGE_CODE_MAP[lang.orEmpty().trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')]

        /** The same for a text that has to be read anyway. */
        internal fun normalizeLanguage(lang: String?): String = languageOf(lang) ?: "en"
    }

    override fun onCreate() {
        super.onCreate()
        LexiconManager.load(this)
        TextNormalizer.ensureSlovakData(this)
    }

    private val preferredEngine: String get() = prefs.getString("preferred_model_engine", "default") ?: "default"

    private fun modelFor(lang: String): String = AssetManager.versionFor(this, preferredEngine, lang)

    override fun onIsLanguageAvailable(lang: String?, country: String?, variant: String?): Int {
        val language = languageOf(lang) ?: return TextToSpeech.LANG_NOT_SUPPORTED
        val version = modelFor(language)
        return when {
            !AssetManager.isLanguageSupported(version, language) -> TextToSpeech.LANG_NOT_SUPPORTED
            !AssetManager.isVersionReady(this, version) -> TextToSpeech.LANG_MISSING_DATA
            country.isNullOrEmpty() -> TextToSpeech.LANG_AVAILABLE
            else -> TextToSpeech.LANG_COUNTRY_AVAILABLE
        }
    }

    /** Abstract, but only called up to Android 4.2. */
    override fun onGetLanguage(): Array<String> = arrayOf("eng", "USA", "")

    override fun onLoadLanguage(lang: String?, country: String?, variant: String?): Int =
        onIsLanguageAvailable(lang, country, variant)

    override fun onLoadVoice(voiceName: String?): Int {
        if (voiceName == null || VOICE_SEPARATOR !in voiceName) return TextToSpeech.ERROR
        val lang = voiceName.substringBefore(VOICE_SEPARATOR)
        val version = modelFor(lang)
        // Only the file name counts, so a voice name can't point outside the folder.
        val style = File(voiceDir(version), File(voiceName.substringAfter(VOICE_SEPARATOR)).name + ".json")
        return if (AssetManager.isLanguageSupported(version, lang) && style.exists()) TextToSpeech.SUCCESS else TextToSpeech.ERROR
    }

    override fun onGetDefaultVoiceNameFor(lang: String?, country: String?, variant: String?): String {
        val selected = prefs.getString("selected_voice", DEFAULT_VOICE) ?: DEFAULT_VOICE
        return normalizeLanguage(lang) + VOICE_SEPARATOR + selected.removeSuffix(".json")
    }

    /** Every downloaded voice in every language of the model for the app's language. */
    override fun onGetVoices(): List<Voice> {
        val version = modelFor(prefs.getString("selected_lang", "en") ?: "en")
        if (!AssetManager.isVersionReady(this, version)) return emptyList()
        val names = voiceDir(version).list().orEmpty().filter { it.endsWith(".json") }.map { it.removeSuffix(".json") }.sorted()
        val langs = if (version == "v1") listOf("en") else AssetManager.V3_LANGUAGES.filter { it != "na" }
        return langs.flatMap { lang ->
            val locale = Locale.forLanguageTag(lang)
            names.map { Voice(lang + VOICE_SEPARATOR + it, locale, Voice.QUALITY_VERY_HIGH, Voice.LATENCY_NORMAL, false, emptySet()) }
        }
    }

    private fun voiceDir(version: String) = File(filesDir, "$version/voice_styles")

    override fun onStop() = token.cancel()

    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        if (request == null || callback == null) return
        val token = SupertonicTTS.CancelToken()
        this.token = token
        val done = try {
            synthesize(request, callback, token)
        } catch (e: Exception) { // an uncaught one would end the process, and with it the app's own player
            Log.e(TAG, "Synthesis failed", e)
            false
        }
        if (done && !token.isCancelled) callback.done() else callback.error()
    }

    /** False if nothing could be synthesized. */
    private fun synthesize(request: SynthesisRequest, callback: SynthesisCallback, token: SupertonicTTS.CancelToken): Boolean {
        val requestStart = SystemClock.elapsedRealtime()
        val text = request.charSequenceText?.toString().orEmpty()
        // Requested rate (Android TTS settings / Select to Speak). The model only stays clean up to
        // ~1.5x and drops last words past that, so like the Windows reader it is asked for
        // min(rate, 1.5) / 1.25 and the rest is done by a pitch-preserving time-stretch.
        val rate = (request.speechRate / 100.0f).coerceIn(SupertonicTTS.MIN_SPEED, MAX_SYSTEM_RATE)
        val modelSpeed = if (rate <= 1.0f) rate else (minOf(rate, 1.5f) / 1.25f).coerceIn(1.0f, SupertonicTTS.MAX_NEURAL_SPEED)
        val stretch = rate / modelSpeed
        Log.i(SupertonicTTS.PERF_TAG, "tts_service request rate_raw=${request.speechRate} rate=$rate model_speed=$modelSpeed stretch=$stretch lang=${request.language} caller_uid=${request.callerUid}")

        val lang = normalizeLanguage(request.language)
        val voice = request.voiceName?.takeIf { VOICE_SEPARATOR in it }
        val version = modelFor(voice?.substringBefore(VOICE_SEPARATOR) ?: lang)
        val stylePath = AssetManager.stylePath(
            this, version,
            voice = voice?.let { it.substringAfter(VOICE_SEPARATOR) + ".json" } ?: prefs.getString("selected_voice", null) ?: DEFAULT_VOICE,
            mixVoice = if (prefs.getBoolean("is_mixing_enabled", false)) prefs.getString("selected_voice_2", "M2.json") else null,
            alpha = prefs.getFloat("mix_alpha", 0.5f)
        )
        val script = SpeechScript(this, version, text, lang, stylePath, prefs.getInt("diffusion_steps", 5), token)
        if (!SupertonicTTS.initialize(script.modelPath)) return false
        val sampleRate = SupertonicTTS.getAudioSampleRate() // of this model, so only now
        callback.start(sampleRate, AudioFormat.ENCODING_PCM_16BIT, 1)

        fun deliver(pcm: ByteArray) {
            for (offset in pcm.indices step CHUNK_BYTES) {
                // Refused after a stop. It also covers a stop that came before this request had its token.
                if (callback.audioAvailable(pcm, offset, minOf(CHUNK_BYTES, pcm.size - offset)) != TextToSpeech.SUCCESS) {
                    return token.cancel()
                }
            }
        }

        val pieceSilence = ByteArray((sampleRate * PIECE_SILENCE_SEC / rate).toInt() * 2)
        var hasAudio = false
        var failed = false
        for (index in 0 until script.size) {
            val spans = script.spans(index)
            if (spans.isEmpty()) continue
            // A mixed-language sentence has one piece per span. Otherwise only the first sentence is
            // split, into whole sentences, so that the first sound comes sooner.
            val pieces = if (spans.size == 1 && !hasAudio) script.split(spans[0]) else spans
            for ((i, piece) in pieces.withIndex()) {
                val pcm = script.synthesize(piece, modelSpeed)
                if (token.isCancelled) return false
                if (pcm == null) {
                    failed = true
                    continue
                }
                if (!hasAudio) {
                    // Logged before audioAvailable(), which blocks while earlier audio plays out.
                    hasAudio = true
                    Log.i(SupertonicTTS.PERF_TAG, "tts_service first_ready_ms=${SystemClock.elapsedRealtime() - requestStart} chars=${text.length}")
                }
                if (i > 0) deliver(pieceSilence)
                deliver(TimeStretch.stretchPcm16(pcm, stretch))
            }
            // In heard seconds at the requested rate, like the speech itself.
            if (index < script.size - 1) deliver(script.pause(index, 1 / rate))
        }
        return hasAudio || !failed
    }
}
