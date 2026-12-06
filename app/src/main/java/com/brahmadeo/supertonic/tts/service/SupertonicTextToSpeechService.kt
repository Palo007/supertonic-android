package com.brahmadeo.supertonic.tts.service

import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import android.util.Log
import android.content.Context
import android.os.Build
import com.brahmadeo.supertonic.tts.SupertonicTTS
import com.brahmadeo.supertonic.tts.utils.AssetManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

class SupertonicTextToSpeechService : TextToSpeechService() {

    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())
    private var initJob: Job? = null

    private val attributionContext: Context by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            createAttributionContext("supertonic_playback")
        } else {
            this
        }
    }

    companion object {
        const val VOLUME_BOOST_FACTOR = 2.5f
        /** Max piece length (bytes) for the progressive first chunk (whole sentences only). */
        const val PROGRESSIVE_MAX_LEN = 100
        /** Fastest rate honoured from the system TTS slider / Select to Speak (model speed x stretch). */
        const val MAX_SYSTEM_RATE = 4.0f
    }

    override fun onCreate() {
        super.onCreate()
        Log.i("SupertonicTTS", "Service created")
        com.brahmadeo.supertonic.tts.utils.LexiconManager.load(this)
        com.brahmadeo.supertonic.tts.utils.TextNormalizer.ensureSlovakData(this)
        
        initJob = serviceScope.launch(Dispatchers.IO) {
            copyAssets()
            val prefs = attributionContext.getSharedPreferences("SupertonicPrefs", MODE_PRIVATE)
            val savedLang = prefs.getString("selected_lang", "en") ?: "en"
            val preferredEngine = prefs.getString("preferred_model_engine", "default") ?: "default"
            val modelVersion = AssetManager.resolveModelVersion(preferredEngine, savedLang)

            val modelPath = File(filesDir, "$modelVersion/onnx").absolutePath
            val libPath = applicationInfo.nativeLibraryDir + "/libonnxruntime.so"

            SupertonicTTS.initialize(modelPath, libPath)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    private fun getCurrentModelVersion(): String {
        val prefs = getSharedPreferences("SupertonicPrefs", MODE_PRIVATE)
        val preferredEngine = prefs.getString("preferred_model_engine", "default") ?: "default"
        val savedLang = prefs.getString("selected_lang", "en") ?: "en"
        return AssetManager.resolveModelVersion(preferredEngine, savedLang)
    }

    override fun onIsLanguageAvailable(lang: String?, country: String?, variant: String?): Int {
        val language = normalizeLanguage(lang)
        val prefs = attributionContext.getSharedPreferences("SupertonicPrefs", MODE_PRIVATE)
        val preferredEngine = prefs.getString("preferred_model_engine", "default") ?: "default"
        val modelVersion = AssetManager.resolveModelVersion(preferredEngine, language)
        
        if (AssetManager.isLanguageSupported(modelVersion, language)) {
            val modelDir = File(filesDir, "$modelVersion/onnx")
            return if (modelDir.exists()) {
                if (!country.isNullOrEmpty()) TextToSpeech.LANG_COUNTRY_AVAILABLE else TextToSpeech.LANG_AVAILABLE
            } else {
                TextToSpeech.LANG_MISSING_DATA
            }
        }
        return TextToSpeech.LANG_NOT_SUPPORTED
    }

    override fun onGetLanguage(): Array<String> {
        val prefs = getSharedPreferences("SupertonicPrefs", MODE_PRIVATE)
        val selectedLang = prefs.getString("selected_lang", "en") ?: "en"
        
        return when(selectedLang) {
            "ko" -> arrayOf("kor", "KOR", "")
            "es" -> arrayOf("spa", "ESP", "")
            "pt" -> arrayOf("por", "PRT", "")
            "fr" -> arrayOf("fra", "FRA", "")
            "ja" -> arrayOf("jpn", "JPN", "")
            "ar" -> arrayOf("ara", "ARA", "")
            "bg" -> arrayOf("bul", "BGR", "")
            "cs" -> arrayOf("ces", "CZE", "")
            "da" -> arrayOf("dan", "DNK", "")
            "de" -> arrayOf("deu", "DEU", "")
            "el" -> arrayOf("ell", "GRC", "")
            "et" -> arrayOf("est", "EST", "")
            "fi" -> arrayOf("fin", "FIN", "")
            "hi" -> arrayOf("hin", "IND", "")
            "hr" -> arrayOf("hrv", "HRV", "")
            "hu" -> arrayOf("hun", "HUN", "")
            "id" -> arrayOf("ind", "IDN", "")
            "it" -> arrayOf("ita", "ITA", "")
            "lt" -> arrayOf("lit", "LTU", "")
            "lv" -> arrayOf("lav", "LVA", "")
            "nl" -> arrayOf("nld", "NLD", "")
            "pl" -> arrayOf("pol", "POL", "")
            "ro" -> arrayOf("ron", "ROU", "")
            "ru" -> arrayOf("rus", "RUS", "")
            "sk" -> arrayOf("slk", "SVK", "")
            "sl" -> arrayOf("slv", "SVN", "")
            "sv" -> arrayOf("swe", "SWE", "")
            "tr" -> arrayOf("tur", "TUR", "")
            "uk" -> arrayOf("ukr", "UKR", "")
            "vi" -> arrayOf("vie", "VNM", "")
            else -> arrayOf("eng", "USA", "")
        }
    }

    override fun onLoadLanguage(lang: String?, country: String?, variant: String?): Int {
        return onIsLanguageAvailable(lang, country, variant)
    }

    override fun onLoadVoice(voiceName: String?): Int {
        if (voiceName == null) return TextToSpeech.ERROR
        if (voiceName.contains("-supertonic-")) {
            val langPrefix = voiceName.substringBefore("-supertonic-")
            val styleName = voiceName.substringAfter("-supertonic-")
            val prefs = attributionContext.getSharedPreferences("SupertonicPrefs", MODE_PRIVATE)
            val preferredEngine = prefs.getString("preferred_model_engine", "default") ?: "default"
            val modelVersion = AssetManager.resolveModelVersion(preferredEngine, langPrefix)
            if (AssetManager.isLanguageSupported(modelVersion, langPrefix)) {
                val sanitizedStyleName = File(styleName).name
                val file = File(filesDir, "$modelVersion/voice_styles/$sanitizedStyleName.json")
                if (file.exists()) return TextToSpeech.SUCCESS
            }
        }
        return TextToSpeech.ERROR
    }

    override fun onGetDefaultVoiceNameFor(lang: String?, country: String?, variant: String?): String {
        val prefs = getSharedPreferences("SupertonicPrefs", MODE_PRIVATE)
        val selected = prefs.getString("selected_voice", "F3.json") ?: "F3.json"
        val voiceName = if (selected.endsWith(".json")) selected.substringBeforeLast(".") else selected
        
        val prefix = normalizeLanguage(lang)
        return "$prefix-supertonic-$voiceName"
    }

    override fun onGetVoices(): List<Voice> {
        val modelVersion = getCurrentModelVersion()
        val voicesList = mutableListOf<Voice>()
        val voiceNames = mutableListOf("M1", "M2", "M3", "M4", "M5", "F1", "F2", "F3", "F4", "F5")

        val voiceStyleDir = File(filesDir, "$modelVersion/voice_styles")
        if (voiceStyleDir.exists()) {
            val files = voiceStyleDir.listFiles { _, name -> name.endsWith(".json") }
            files?.forEach { file ->
                val nameWithoutExt = file.name.removeSuffix(".json")
                if (!voiceNames.contains(nameWithoutExt)) {
                    voiceNames.add(nameWithoutExt)
                }
            }
        }

        val supportedLangs = when (modelVersion) {
            "v1" -> listOf("en")
            "v2" -> listOf("en", "ko", "es", "pt", "fr")
            else -> listOf(
                "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr",
                "hu", "id", "it", "lt", "lv", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi"
            )
        }

        val modelDir = File(filesDir, "$modelVersion/onnx")
        if (modelDir.exists()) {
            supportedLangs.forEach { langCode ->
                val locale = Locale.forLanguageTag(langCode)
                voiceNames.forEach { name ->
                    voicesList.add(Voice("$langCode-supertonic-$name", locale, Voice.QUALITY_VERY_HIGH, Voice.LATENCY_NORMAL, false, setOf()))
                }
            }
        }

        return voicesList
    }

    override fun onStop() {
        SupertonicTTS.setCancelled(true)
    }

    private fun normalizeLanguage(lang: String?): String {
        if (lang == null) return "en"
        val l = lang.lowercase(Locale.ROOT)
        return when {
            l.startsWith("en") || l.startsWith("eng") -> "en"
            l.startsWith("ko") || l.startsWith("kor") -> "ko"
            l.startsWith("es") || l.startsWith("spa") -> "es"
            l.startsWith("pt") || l.startsWith("por") -> "pt"
            l.startsWith("fr") || l.startsWith("fra") || l.startsWith("fre") -> "fr"
            l.startsWith("ja") || l.startsWith("jpn") -> "ja"
            l.startsWith("ar") || l.startsWith("ara") -> "ar"
            l.startsWith("bg") || l.startsWith("bul") -> "bg"
            l.startsWith("cs") || l.startsWith("ces") || l.startsWith("cze") -> "cs"
            l.startsWith("da") || l.startsWith("dan") -> "da"
            l.startsWith("de") || l.startsWith("deu") || l.startsWith("ger") -> "de"
            l.startsWith("el") || l.startsWith("ell") || l.startsWith("gre") -> "el"
            l.startsWith("et") || l.startsWith("est") -> "et"
            l.startsWith("fi") || l.startsWith("fin") -> "fi"
            l.startsWith("hi") || l.startsWith("hin") -> "hi"
            l.startsWith("hr") || l.startsWith("hrv") -> "hr"
            l.startsWith("hu") || l.startsWith("hun") -> "hu"
            l.startsWith("id") || l.startsWith("ind") -> "id"
            l.startsWith("it") || l.startsWith("ita") -> "it"
            l.startsWith("lt") || l.startsWith("lit") -> "lt"
            l.startsWith("lv") || l.startsWith("lav") -> "lv"
            l.startsWith("nl") || l.startsWith("nld") || l.startsWith("dut") -> "nl"
            l.startsWith("pl") || l.startsWith("pol") -> "pl"
            l.startsWith("ro") || l.startsWith("ron") || l.startsWith("rum") -> "ro"
            l.startsWith("ru") || l.startsWith("rus") -> "ru"
            l.startsWith("sk") || l.startsWith("slk") || l.startsWith("slo") -> "sk"
            l.startsWith("sl") || l.startsWith("slv") -> "sl"
            l.startsWith("sv") || l.startsWith("swe") -> "sv"
            l.startsWith("tr") || l.startsWith("tur") -> "tr"
            l.startsWith("uk") || l.startsWith("ukr") -> "uk"
            l.startsWith("vi") || l.startsWith("vie") -> "vi"
            else -> "en"
        }
    }

    private val textNormalizer = com.brahmadeo.supertonic.tts.utils.TextNormalizer()

    private fun isProgressiveLang(lang: String): Boolean {
        val l = lang.lowercase()
        return !(l.startsWith("ko") || l.startsWith("ja") || l.startsWith("zh"))
    }

    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        if (request == null || callback == null) return
        SupertonicTTS.setCancelled(false)
        runBlocking {
            withTimeoutOrNull(5000.milliseconds) {
                initJob?.join()
            }
        }
        val rawText = request.charSequenceText?.toString() ?: return
        // Requested rate (Android TTS settings / Select to Speak). The model only stays clean up to
        // ~1.5x and drops last words past that, so like the Windows reader it is asked for
        // min(rate, 1.5) / 1.25 and the rest is done by a pitch-preserving time-stretch.
        val requestedRate = (request.speechRate / 100.0f).coerceIn(SupertonicTTS.MIN_SPEED, MAX_SYSTEM_RATE)
        val effectiveSpeed = if (requestedRate <= 1.0f) requestedRate
            else (minOf(requestedRate, 1.5f) / 1.25f).coerceIn(1.0f, SupertonicTTS.MAX_NEURAL_SPEED)
        val stretchRate = requestedRate / effectiveSpeed
        Log.i(SupertonicTTS.PERF_TAG, "tts_service request rate_raw=${request.speechRate} rate=$requestedRate model_speed=$effectiveSpeed stretch=$stretchRate lang=${request.language} caller_uid=${request.callerUid}")
        callback.start(SupertonicTTS.getAudioSampleRate(), android.media.AudioFormat.ENCODING_PCM_16BIT, 1)
        
        val requestedVoice = request.voiceName
        val requestedLang = normalizeLanguage(request.language)
        val prefs = attributionContext.getSharedPreferences("SupertonicPrefs", MODE_PRIVATE)
        val preferredEngine = prefs.getString("preferred_model_engine", "default") ?: "default"

        val resolvedVersion = if (requestedVoice != null && requestedVoice.contains("-supertonic-")) {
             val langPrefix = requestedVoice.substringBefore("-supertonic-")
             AssetManager.resolveModelVersion(preferredEngine, langPrefix)
        } else {
             AssetManager.resolveModelVersion(preferredEngine, requestedLang)
        }
        // Slovak/English auto-detection needs a model that speaks both. English alone would pick
        // the English-only v1 and Slovak text would be read by an English model, so use v3
        // whenever detection is on, the request is sk/en and v3 is downloaded.
        val autoForModel = com.brahmadeo.supertonic.tts.utils.TextNormalizer.isAutoLangEnabled(this)
        val modelVersion = if (autoForModel &&
            com.brahmadeo.supertonic.tts.utils.SpeechPlanner.isAutoCapable(requestedLang) &&
            !AssetManager.isLanguageSupported(resolvedVersion, if (requestedLang == "en") "sk" else "en") &&
            AssetManager.isVersionReady(this, "v3")
        ) "v3" else resolvedVersion
        
        val voiceFile = if (requestedVoice != null && requestedVoice.contains("-supertonic-")) {
            val fileName = requestedVoice.substringAfter("-supertonic-")
            // Sanitize fileName to prevent path traversal
            File(fileName).name + ".json"
        } else {
            prefs.getString("selected_voice", "F3.json") ?: "F3.json"
        }

        val voiceStyleDir = File(filesDir, "$modelVersion/voice_styles")
        var stylePath = File(voiceStyleDir, voiceFile).absolutePath
        
        // Ensure stylePath is within the intended directory
        if (!File(stylePath).canonicalPath.startsWith(voiceStyleDir.canonicalPath) || !File(stylePath).exists()) {
            stylePath = File(voiceStyleDir, "F3.json").absolutePath
        }
        
        // Handle Voice Mixing (Only if mixing is compatible with modelVersion)
        val isMixing = prefs.getBoolean("is_mixing_enabled", false)
        if (isMixing) {
            val voice2 = prefs.getString("selected_voice_2", "M2.json") ?: "M2.json"
            val stylePath2 = File(filesDir, "$modelVersion/voice_styles/$voice2").absolutePath
            val alpha = prefs.getFloat("mix_alpha", 0.5f)
            
            if (File(stylePath).exists() && File(stylePath2).exists()) {
                stylePath = "$stylePath;$stylePath2;$alpha"
            }
        }

        val steps = prefs.getInt("diffusion_steps", 5)

        // Ensure engine is initialized for the correct model
        val modelPath = File(filesDir, "$modelVersion/onnx").absolutePath
        val libPath = applicationInfo.nativeLibraryDir + "/libonnxruntime.so"
        if (!SupertonicTTS.isInitialized(modelPath)) {
            Log.i("SupertonicTTSService", "Reinitializing engine for $modelVersion at $modelPath")
            SupertonicTTS.initialize(modelPath, libPath)
        }
        
        try {
            val autoLang = com.brahmadeo.supertonic.tts.utils.TextNormalizer.isAutoLangEnabled(this)
            val ttsPlan = textNormalizer.splitWithPauses(
                rawText, com.brahmadeo.supertonic.tts.utils.SpeechPlanner.splitLang(requestedLang, autoLang)
            )
            val sentences = ttsPlan.sentences
            val ttsGap = com.brahmadeo.supertonic.tts.utils.TextNormalizer.sentenceGapSeconds(this)
            val langSupported: (String) -> Boolean = { l -> AssetManager.isLanguageSupported(modelVersion, l) }
            val sentenceLangs = com.brahmadeo.supertonic.tts.utils.SpeechPlanner.sentenceLangs(
                sentences, requestedLang, autoLang, langSupported
            )
            val requestStart = android.os.SystemClock.elapsedRealtime()
            var firstAudioLogged = false
            fun deliver(data: ByteArray) {
                if (!firstAudioLogged) {
                    // Logged before audioAvailable(), which blocks while earlier audio plays out.
                    firstAudioLogged = true
                    Log.i(SupertonicTTS.PERF_TAG, "tts_service first_ready_ms=${android.os.SystemClock.elapsedRealtime() - requestStart} chars=${rawText.length}")
                }
                var offset = 0
                while (offset < data.size) {
                    val length = 4096.coerceAtMost(data.size - offset)
                    callback.audioAvailable(data, offset, length)
                    offset += length
                }
            }
            var success = true
            for ((sentenceIndex, sentence) in sentences.withIndex()) {
                if (SupertonicTTS.isCancelled()) { success = false; break }

                val isAdvancedEnabled = prefs.getBoolean("is_advanced_normalization", false)
                val sibilanceMode = prefs.getInt("sibilance_reduction_mode", 1)
                val spans = textNormalizer.normalizeSpans(
                    sentence, sentenceLangs.getOrElse(sentenceIndex) { requestedLang }, autoLang, isAdvancedEnabled, langSupported
                )
                if (spans.isEmpty()) continue

                // Mixed-language sentence: one piece per span in its own language. Otherwise the
                // progressive first chunk: whole-sentence pieces (Rust splitter), each handed to
                // the framework as soon as it is ready, with the native 0.1 s gap in between.
                val pieces = if (spans.size > 1) {
                    spans
                } else if (sentenceIndex == 0 && isProgressiveLang(spans[0].lang)) {
                    SupertonicTTS.chunkTextMax(spans[0].text, spans[0].lang, PROGRESSIVE_MAX_LEN)
                        .map { com.brahmadeo.supertonic.tts.utils.SpeechSpan(it, spans[0].lang) }
                } else {
                    spans
                }
                for ((pieceIndex, pieceSpan) in pieces.withIndex()) {
                    if (SupertonicTTS.isCancelled()) { success = false; break }
                    val piece = pieceSpan.text
                    val audioData = SupertonicTTS.generateAudio(piece, pieceSpan.lang, stylePath, effectiveSpeed, 0.0f, steps, VOLUME_BOOST_FACTOR, null, sibilanceMode)
                    if (audioData != null && audioData.isNotEmpty()) {
                        if (pieceIndex > 0) {
                            deliver(ByteArray(((SupertonicTTS.getAudioSampleRate() * 0.1f / requestedRate).toInt()) * 2))
                        }
                        deliver(com.brahmadeo.supertonic.tts.utils.TimeStretch.stretchPcm16(audioData, stretchRate))
                    }
                }
                if (!success) break
                if (sentenceIndex < sentences.size - 1) {
                    // heard seconds at the requested rate, like the speech itself
                    val gapFrames = (SupertonicTTS.getAudioSampleRate() * ttsGap * ttsPlan.pauses.getOrElse(sentenceIndex) { 1f } / requestedRate).toInt()
                    if (gapFrames > 0) deliver(ByteArray(gapFrames * 2))
                }
            }
            if (success) callback.done() else callback.error()
        } finally {
            // Isolation handled in SupertonicTTS
        }
    }

    private fun copyAssets() {
        val filesDir = filesDir
        val assetManager = assets

        fun copyDir(assetPath: String, targetDir: File) {
            if (!targetDir.exists()) targetDir.mkdirs()
            val files = assetManager.list(assetPath) ?: return
            for (filename in files) {
                val fullAssetPath = "$assetPath/$filename"
                val subFiles = assetManager.list(fullAssetPath)
                if (!subFiles.isNullOrEmpty()) {
                    copyDir(fullAssetPath, File(targetDir, filename))
                } else {
                    val file = File(targetDir, filename)
                    try {
                        assetManager.open(fullAssetPath).use { input ->
                            FileOutputStream(file).use { output -> input.copyTo(output) }
                        }
                    } catch (_: IOException) { }
                }
            }
        }

        copyDir("v1", File(filesDir, "v1"))
        copyDir("v2", File(filesDir, "v2"))
        copyDir("v3", File(filesDir, "v3"))
    }
}