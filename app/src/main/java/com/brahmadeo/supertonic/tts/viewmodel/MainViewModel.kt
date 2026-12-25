package com.brahmadeo.supertonic.tts.viewmodel

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.brahmadeo.supertonic.tts.R
import com.brahmadeo.supertonic.tts.SupertonicTTS
import com.brahmadeo.supertonic.tts.service.PlaybackListener
import com.brahmadeo.supertonic.tts.service.PlaybackService
import com.brahmadeo.supertonic.tts.summary.SummaryPrefs
import com.brahmadeo.supertonic.tts.utils.AssetManager
import com.brahmadeo.supertonic.tts.utils.PcmCache
import com.brahmadeo.supertonic.tts.utils.PlaybackSpeedUtils
import com.brahmadeo.supertonic.tts.utils.SpeechPlanner
import com.brahmadeo.supertonic.tts.utils.TextNormalizer
import com.brahmadeo.supertonic.tts.utils.Voices
import com.brahmadeo.supertonic.tts.utils.WebPageText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Engine ("default", "v1" or "v3") and language as chosen by the user. */
class ModelChoice(val engine: String, val lang: String)

sealed interface ModelQuestion {
    /** Download v3, which [choice] needs? Without a choice: replace the outdated v3? */
    class Download(val choice: ModelChoice?) : ModelQuestion
    class Delete(val version: String) : ModelQuestion
}

class DownloadState(
    val version: String,
    val status: String = "",
    val progress: Float = 0f,
    val doneBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val error: String? = null
)

/** State of the home and settings screens: the settings, the voice models, and the link to the player. */
class MainViewModel(private val app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("SupertonicPrefs", Context.MODE_PRIVATE)

    // --- Settings: each one is saved when it changes ---

    var engine by setting("preferred_model_engine", "default")
        private set
    var lang by setting("selected_lang", DEFAULT_LANG)
        private set
    var voice by setting("selected_voice", DEFAULT_VOICE)
        private set
    var voice2 by setting("selected_voice_2", DEFAULT_VOICE_2)
    var isMixing by setting("is_mixing_enabled", false)
    var mixAlpha by setting("mix_alpha", 0.5f)
    var steps by setting("diffusion_steps", DEFAULT_STEPS)
    var sentenceGap by setting(TextNormalizer.PREF_SENTENCE_GAP, TextNormalizer.DEFAULT_SENTENCE_GAP)
    var isAdvancedNormalization by setting("is_advanced_normalization", false)
    var sibilanceMode by setting("sibilance_reduction_mode", 1) { SupertonicTTS.sibilanceMode = it }

    /** Slovak/English detection also decides the model, see [AssetManager.versionFor]. */
    var isAutoLang by setting(TextNormalizer.PREF_AUTO_LANG, true) { viewModelScope.launch { refreshModel() } }

    var speed by mutableFloatStateOf(PlaybackSpeedUtils.readSaved(prefs, "speed", DEFAULT_SPEED))
        private set

    // --- Editor and player ---

    var inputText by mutableStateOf("") // never saved: the text can be private
    var isSynthesizing by mutableStateOf(false)
        private set
    var canResume by mutableStateOf(false)
        private set
    var showMiniPlayer by mutableStateOf(false)
        private set
    var miniPlayerTitle by mutableStateOf("Now Playing")
        private set
    var miniPlayerIsPlaying by mutableStateOf(false)
        private set

    /** Text to read while another reading is active: queue it or play it now? */
    var queueQuestion by mutableStateOf<String?>(null)

    // --- Models and voices ---

    var isInitializing by mutableStateOf(true)
        private set
    var download by mutableStateOf<DownloadState?>(null)
        private set
    var modelQuestion by mutableStateOf<ModelQuestion?>(null)

    /** The models on the phone. */
    var readyVersions by mutableStateOf(emptySet<String>())
        private set

    /** Bytes on the phone by model, also of one whose download was not finished. */
    var modelSizes by mutableStateOf(emptyMap<String, Long>())
        private set
    var isV3Outdated by mutableStateOf(false)
        private set

    /** The model that the current settings lead to; it may still have to be downloaded. */
    var modelVersion by mutableStateOf("v3")
        private set

    /** File names of the voices of the current model, in menu order. */
    var voices by mutableStateOf(emptyList<String>())
        private set
    var showCustomVoices by mutableStateOf(false)
    var voiceToDelete by mutableStateOf<String?>(null)

    private var modelJob: Job? = null
    private var downloadJob: Job? = null
    private var downloadChoice: ModelChoice? = null
    private var pageJob: Job? = null

    /** The app needs one model, so the last one can't be deleted. */
    val canDeleteModel get() = readyVersions.size > 1 && !isInitializing

    /** Without another model there is nothing to go back to. */
    val canCloseDownload get() = readyVersions.isNotEmpty()

    // --- Player service ---

    private var service: PlaybackService? = null

    val isPlayerActive get() = service?.isServiceActive() == true

    private val listener = object : PlaybackListener {
        override fun onStateChanged(isPlaying: Boolean, hasContent: Boolean, isSynthesizing: Boolean) {
            miniPlayerIsPlaying = isPlaying
            this@MainViewModel.isSynthesizing = isSynthesizing
            showMiniPlayer = hasContent || isSynthesizing
            if (showMiniPlayer) prefs.getString("last_text", null)?.ifEmpty { null }?.let { miniPlayerTitle = it }
        }

        override fun onPlaybackStopped() {
            showMiniPlayer = false
            miniPlayerIsPlaying = false
        }

        override fun onChapterChanged(newText: String, chapterHref: String?, pageIndex: Int) {
            if (newText.isNotEmpty()) miniPlayerTitle = newText
        }

        override fun onSpeedChanged(speed: Float) {
            this@MainViewModel.speed = speed
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = (binder as PlaybackService.LocalBinder).service.also { it.setListener(listener) }
            refreshResumeState()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
        }
    }
    private val isBound = app.bindService(Intent(app, PlaybackService::class.java), connection, Context.BIND_AUTO_CREATE)

    // Stays below all properties: the coroutines start at once and use them.
    init {
        if (engine == "v2") engine = "default" // dropped model
        if (!AssetManager.isLanguageSupported("v3", lang)) lang = DEFAULT_LANG
        viewModelScope.launch(Dispatchers.IO) {
            SummaryPrefs.apiKey(app) // moves a key saved by an older version to its own file
            AssetManager.deleteVersion(app, "v2")
        }
        useModel()
    }

    override fun onCleared() {
        service?.removeListener(listener)
        if (isBound) app.unbindService(connection)
    }

    fun changeSpeed(value: Float) {
        speed = value
        // the service saves it too
        service?.setSpeed(value) ?: prefs.edit { putFloat("speed", value).putFloat("last_speed", value) }
    }

    fun togglePlayback() {
        val service = service?.takeIf { it.isServiceActive() } ?: return
        if (miniPlayerIsPlaying) service.pause() else service.play()
    }

    fun refreshResumeState() {
        val lastText = prefs.getString("last_text", null).orEmpty()
        if (isPlayerActive && lastText.isNotEmpty()) {
            showMiniPlayer = true
            miniPlayerTitle = lastText
        }
        // while a reading is active, the mini player leads back to it
        canResume = !isPlayerActive && lastText.isNotEmpty() && prefs.getBoolean("is_playing", false)
    }

    fun addToQueue(text: String) {
        viewModelScope.launch {
            val stylePath = stylePath() ?: return@launch
            val service = service ?: return@launch
            service.addToQueue(text, lang, stylePath, speed, steps, 0)
            toast(app.getString(R.string.added_to_queue))
        }
    }

    fun clearAndStop() {
        inputText = ""
        service?.stop()
    }

    fun loadChapter(text: String) {
        service?.stop()
        loadText(text)
        toast("Chapter loaded")
    }

    /** Loads [text] into the editor, or the page it links to. [prefetched]: it is the text to read, links in it are ignored. */
    fun loadSharedText(text: String, prefetched: Boolean) {
        pageJob?.cancel()
        val url = if (prefetched) null else URL_RE.find(text)?.value
        if (url == null) {
            loadText(text)
            return
        }
        toast("Fetching webpage text...")
        pageJob = viewModelScope.launch {
            val page = try {
                WebPageText.extract(url)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                toast("Failed to fetch webpage text")
                ""
            }
            loadText(page.ifBlank { text })
            if (page.isNotBlank()) toast("Webpage text loaded")
        }
    }

    private fun loadText(text: String) {
        inputText = SpeechPlanner.withEndGuard(text, lang)
    }

    // --- Models ---

    fun chooseEngine(engine: String) {
        if (engine != this.engine) choose(ModelChoice(engine, lang))
    }

    fun chooseLang(lang: String) {
        if (lang != this.lang) choose(ModelChoice(engine, lang)) // choosing also stops the reading
    }

    private fun choose(choice: ModelChoice) {
        viewModelScope.launch {
            val (version, isReady) = withContext(Dispatchers.IO) {
                val version = AssetManager.modelFor(app, choice.engine, choice.lang)
                version to AssetManager.isVersionReady(app, version)
            }
            when {
                isReady -> apply(choice)
                version == "v1" -> startDownload(version, choice)
                else -> modelQuestion = ModelQuestion.Download(choice)
            }
        }
    }

    fun downloadFor(choice: ModelChoice?) {
        modelQuestion = null
        startDownload("v3", choice)
    }

    private fun apply(choice: ModelChoice) {
        engine = choice.engine
        lang = choice.lang
        resetPlayer()
        useModel(announce = true)
    }

    /** From the model settings: gets the model without changing any choice. */
    fun downloadModel(version: String) {
        resetPlayer() // the next reading may use the new model
        startDownload(version)
    }

    fun deleteModel(version: String) {
        modelQuestion = null
        resetPlayer() // a reading or export with this model could not go on
        isInitializing = true // nothing may start with the model that is going away
        viewModelScope.launch {
            withContext(Dispatchers.IO) { AssetManager.deleteVersion(app, version) }
            toast(app.getString(if (version == "v1") R.string.v1_deleted_msg else R.string.v3_deleted_msg))
            if (engine == version) engine = "default"
            if (version == "v3") lang = "en" // the only language left
            useModel()
        }
    }

    /** Loads the model of the current settings, so that the first reading starts sooner. Downloads it if it is missing. */
    private fun useModel(announce: Boolean = false) {
        modelJob?.cancel()
        modelJob = viewModelScope.launch {
            isInitializing = true
            refreshModel()
            val version = modelVersion
            if (version !in readyVersions) {
                isInitializing = false
                startDownload(version)
                return@launch
            }
            if (announce) toast("Switched to model $version")
            val isLoaded = withContext(Dispatchers.IO) {
                if (AssetManager.isV3Outdated(app)) modelQuestion = ModelQuestion.Download(null)
                SupertonicTTS.sibilanceMode = sibilanceMode
                val path = AssetManager.modelPath(app, version)
                SupertonicTTS.isInitialized(path) || SupertonicTTS.initialize(path)
            }
            isInitializing = false
            if (!isLoaded) toast("Failed to initialize TTS engine")
        }
    }

    /** Looks up which models are there, which one the settings lead to, and its voices. */
    private suspend fun refreshModel() {
        val (sizes, outdated) = withContext(Dispatchers.IO) {
            listOf("v1", "v3").associateWith { AssetManager.sizeOnDisk(app, it) } to AssetManager.isV3Outdated(app)
        }
        modelSizes = sizes
        isV3Outdated = outdated
        withContext(Dispatchers.IO) {
            val ready = AssetManager.readyVersions(app)
            val version = AssetManager.resolveModelVersion(engine, lang, ready)
            Triple(ready, version, Voices.list(app, version))
        }.let { (ready, version, files) ->
            readyVersions = ready
            modelVersion = version
            voices = files
        }
        if (voice !in voices) voice = DEFAULT_VOICE
        if (voice2 !in voices) voice2 = DEFAULT_VOICE_2
    }

    /** [choice] takes effect only when the download is complete, so a failed one leaves the app usable. */
    private fun startDownload(version: String, choice: ModelChoice? = null) {
        if (downloadJob?.isActive == true) return
        val previous = downloadJob
        downloadChoice = choice
        download = DownloadState(version)
        downloadJob = viewModelScope.launch {
            previous?.join() // a cancelled download may still be writing
            try {
                AssetManager.download(app, version) { status, progress, done, total ->
                    ensureActive() // the blocking download notices a cancel only here
                    launch { download = DownloadState(version, status, progress, done, total) }
                }
                withContext(Dispatchers.IO) { SupertonicTTS.unload() } // may wait for a sentence in progress
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                download = DownloadState(version, error = e.message ?: "Unknown error")
                return@launch
            }
            download = null
            if (choice != null) apply(choice) else useModel()
        }
    }

    fun retryDownload() {
        download?.let { startDownload(it.version, downloadChoice) }
    }

    fun closeDownload() {
        val job = downloadJob
        job?.cancel()
        download = null
        viewModelScope.launch {
            job?.join()
            refreshModel() // shows what the download left behind
        }
    }

    // --- Voices ---

    fun selectVoice(file: String) {
        if (file == voice) return
        voice = file
        resetPlayer()
    }

    fun importVoice(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { Voices.import(app, modelVersion, uri) } }
            val file = result.getOrElse {
                toast("Error: ${it.message}", Toast.LENGTH_LONG)
                return@launch
            }
            if (file == null) {
                toast(app.getString(R.string.import_voice_style_invalid), Toast.LENGTH_LONG)
                return@launch
            }
            refreshModel()
            selectVoice(file)
            toast(app.getString(R.string.import_voice_style_success, Voices.label(app, file)), Toast.LENGTH_LONG)
        }
    }

    fun deleteVoice(file: String) {
        voiceToDelete = null
        viewModelScope.launch {
            if (!withContext(Dispatchers.IO) { Voices.delete(app, modelVersion, file) }) {
                toast("Failed to delete voice style file", Toast.LENGTH_LONG)
                return@launch
            }
            val wasSelected = file == voice
            refreshModel() // falls back to the default voice
            if (wasSelected) resetPlayer()
            toast(app.getString(R.string.delete_voice_success, Voices.label(app, file)))
        }
    }

    /** The engine's style argument for the chosen voices, or null while the model is loading or missing (then its download starts). */
    suspend fun stylePath(): String? {
        if (isInitializing) return null
        val version = modelVersion
        val path = withContext(Dispatchers.IO) {
            if (!AssetManager.isVersionReady(app, version)) return@withContext null
            AssetManager.stylePath(app, version, voice, voice2.takeIf { isMixing }, mixAlpha)
        }
        if (path == null) startDownload(version)
        return path
    }

    /** Stops the reading; the next one starts with the new voice or model. */
    private fun resetPlayer() {
        service?.stop()
        PcmCache.clear()
    }

    private fun toast(text: String, length: Int = Toast.LENGTH_SHORT) = Toast.makeText(app, text, length).show()

    /** Compose state that is read from the preferences once and saved on every change. */
    private fun <T : Any> setting(key: String, default: T, onChange: (T) -> Unit = {}): ReadWriteProperty<Any?, T> =
        object : ReadWriteProperty<Any?, T> {
            private var value by mutableStateOf(read(key, default))

            override fun getValue(thisRef: Any?, property: KProperty<*>): T = value

            override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
                this.value = value
                prefs.edit {
                    when (value) {
                        is String -> putString(key, value)
                        is Boolean -> putBoolean(key, value)
                        is Int -> putInt(key, value)
                        is Float -> putFloat(key, value)
                    }
                }
                onChange(value)
            }
        }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> read(key: String, default: T): T = when (default) {
        is String -> prefs.getString(key, default)
        is Boolean -> prefs.getBoolean(key, default)
        is Int -> prefs.getInt(key, default)
        is Float -> prefs.getFloat(key, default)
        else -> error("unsupported type of $key")
    } as T

    companion object {
        const val DEFAULT_VOICE = "F3.json"
        const val DEFAULT_VOICE_2 = "M2.json"
        const val DEFAULT_LANG = "en"
        const val DEFAULT_SPEED = 1.1f
        const val DEFAULT_STEPS = 5
        private val URL_RE = Regex("https?://\\S+")
    }
}
