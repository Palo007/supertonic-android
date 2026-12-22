package com.brahmadeo.supertonic.tts

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Environment
import android.os.IBinder
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import com.brahmadeo.supertonic.tts.service.PlaybackListener
import com.brahmadeo.supertonic.tts.service.PlaybackService
import com.brahmadeo.supertonic.tts.ui.PlaybackScreen
import com.brahmadeo.supertonic.tts.ui.theme.SupertonicTheme
import com.brahmadeo.supertonic.tts.utils.PlaybackSpeedUtils
import com.brahmadeo.supertonic.tts.utils.SpeechPlanner
import com.brahmadeo.supertonic.tts.utils.TextNormalizer
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PlaybackActivity : ComponentActivity() {

    private var playbackService: PlaybackService? = null
    private var isBound = false
    private var splitJob: Job? = null

    // Reactive State
    private var sentences by mutableStateOf<List<String>>(emptyList())
    private var currentIndex by mutableIntStateOf(-1)
    private var isPlaying by mutableStateOf(false)
    private var isServiceActive by mutableStateOf(false)
    private var isExporting by mutableStateOf(false)
    private var exportCurrent by mutableIntStateOf(0)
    private var exportTotal by mutableIntStateOf(0)
    private var sleepTimerSeconds by mutableIntStateOf(0)
    private var currentSpeed by mutableFloatStateOf(PlaybackSpeedUtils.DEFAULT_PLAYBACK_SPEED)
    private var isLoadingNext by mutableStateOf(false)

    // State persistence
    private var currentText = ""
    private var currentVoicePath = ""
    private var currentSteps = 5
    private var currentLang = "en"
    private var currentBookPath: String? = null
    private var currentChapterHref: String? = null
    private var currentPageIndex: Int = -1
    private var isRecreating = false
    /** True while showing a one-shot read (summary / screen reader): saved resume state must stay untouched. */
    private var viewingOneShot = false
    /** From a new request until it is handed to the service, which may still be reading something else. */
    private var isStarting = false

    companion object {
        const val EXTRA_TEXT = "extra_text"
        const val EXTRA_VOICE_PATH = "extra_voice_path"
        const val EXTRA_SPEED = "extra_speed"
        const val EXTRA_STEPS = "extra_steps"
        const val EXTRA_LANG = "extra_lang"
        const val EXTRA_BOOK_PATH = "extra_book_path"
        const val EXTRA_CHAPTER_HREF = "extra_chapter_href"
        const val EXTRA_PAGE_INDEX = "extra_page_index"
    }

    private val playbackListener = object : PlaybackListener {
        override fun onStateChanged(isPlaying: Boolean, hasContent: Boolean, isSynthesizing: Boolean) {
            this@PlaybackActivity.isPlaying = isPlaying
            isServiceActive = isPlaying || isSynthesizing
            if (isPlaying || isSynthesizing) syncOneShotMode()
        }

        override fun onProgress(current: Int, total: Int) {
            if (isExporting) {
                exportCurrent = current
                exportTotal = total
                return
            }
            if (current == -1) return
            syncOneShotMode()
            currentIndex = current
            updateIndexState(current)
        }

        override fun onPlaybackStopped() {
            isPlaying = false
            isServiceActive = false
        }

        override fun onExportComplete(success: Boolean, path: String) {
            if (!isExporting) return
            isExporting = false
            if (success) {
                Toast.makeText(this@PlaybackActivity, getString(R.string.saved_to_fmt, path), Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this@PlaybackActivity, getString(R.string.export_failed), Toast.LENGTH_SHORT).show()
            }
        }

        override fun onChapterChanged(newText: String, chapterHref: String?, pageIndex: Int) {
            if (viewingOneShot) syncOneShotMode()
            if (viewingOneShot) return
            currentText = newText
            currentChapterHref = chapterHref
            currentPageIndex = pageIndex
            currentIndex = 0
            setupList(newText)
        }

        override fun onTransitioningChanged(isTransitioning: Boolean) {
            isLoadingNext = isTransitioning
        }

        override fun onSleepTimerUpdated(secondsRemaining: Int) {
            sleepTimerSeconds = secondsRemaining
        }

        override fun onSpeedChanged(speed: Float) {
            currentSpeed = speed
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(className: ComponentName, binder: IBinder) {
            val service = (binder as PlaybackService.LocalBinder).service
            playbackService = service
            isExporting = service.isExporting() // first, or its progress would count as the reading position
            service.setListener(playbackListener)

            if (isRecreating || isResumeRequest(intent)) {
                syncFromService()
                if (!service.isServiceActive()) {
                    isPlaying = false
                    isServiceActive = false
                }
            } else {
                // New playback request. setListener above reported the service's previous speed; the request wins.
                currentSpeed = intent.getFloatExtra(EXTRA_SPEED, PlaybackSpeedUtils.DEFAULT_PLAYBACK_SPEED)
                startPlaybackFromIntent()
            }
        }

        override fun onServiceDisconnected(arg0: ComponentName) {
            playbackService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        isRecreating = savedInstanceState != null
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        setupUI()

        val intent = Intent(this, PlaybackService::class.java)
        isBound = bindService(intent, connection, BIND_AUTO_CREATE)
    }

    private fun setupUI() {
        setContent {
            SupertonicTheme(voiceFile = currentVoicePath) {
                Box(modifier = Modifier.fillMaxSize()) {
                    PlaybackScreen(
                        sentences = sentences,
                        currentIndex = currentIndex,
                        isPlaying = isPlaying,
                        isServiceActive = isServiceActive,
                        isExporting = isExporting,
                        exportCurrent = exportCurrent,
                        exportTotal = exportTotal,
                        sleepTimerSecondsRemaining = sleepTimerSeconds,
                        currentSpeed = currentSpeed,
                        onSpeedChange = { newSpeed ->
                            currentSpeed = newSpeed
                            saveState()
                            playbackService?.setSpeed(newSpeed)
                        },
                        onBackClick = { finish() },
                        onHomeClick = {
                            val intent = Intent(this@PlaybackActivity, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            }
                            startActivity(intent)
                            finish()
                        },
                        onItemClick = { index -> playFromIndex(index) },
                        onPlayPauseClick = { handlePlayPause() },
                        onStopClick = { handleStop() },
                        onExportClick = { startExport() },
                        onCancelExportClick = {
                            playbackService?.stop()
                            if (isExporting) {
                                isExporting = false
                                Toast.makeText(this@PlaybackActivity, R.string.export_cancelled, Toast.LENGTH_SHORT).show()
                            }
                        },
                        onSleepTimerClick = { handleSleepTimerClick() }
                    )

                    if (isLoadingNext) {
                        Surface(
                            modifier = Modifier.fillMaxSize().clickable(enabled = false) {},
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                CircularProgressIndicator()
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(stringResource(R.string.loading_next_chapter), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun enterOneShotView(text: String, lang: String) {
        viewingOneShot = true
        val prefs = getSharedPreferences("SupertonicPrefs", MODE_PRIVATE)
        currentText = text
        currentLang = lang
        currentVoicePath = prefs.getString("last_voice_path", "") ?: ""
        currentSpeed = PlaybackSpeedUtils.readSaved(prefs, "last_speed")
        currentSteps = prefs.getInt("last_steps", 5)
        currentBookPath = null
        currentChapterHref = null
        currentPageIndex = -1
        currentIndex = -1
    }

    /** Loads the saved book/article resume state into memory and leaves one-shot view mode. */
    private fun applySavedState() {
        viewingOneShot = false
        val prefs = getSharedPreferences("SupertonicPrefs", MODE_PRIVATE)
        currentText = prefs.getString("last_text", "") ?: ""
        currentVoicePath = prefs.getString("last_voice_path", "") ?: ""
        currentSpeed = PlaybackSpeedUtils.readSaved(prefs, "last_speed")
        currentSteps = prefs.getInt("last_steps", 5)
        currentLang = prefs.getString("last_lang", "en") ?: "en"
        currentIndex = prefs.getInt("last_index", 0)
        currentBookPath = prefs.getString("last_book_path", null)
        currentChapterHref = prefs.getString("last_chapter_href", null)
        currentPageIndex = prefs.getInt("last_page_index", -1)
    }

    /** Takes over speed and position from the service, when it has them. */
    private fun syncFromService() {
        val service = playbackService ?: return
        val speed = service.getSpeed()
        if (speed > 0f) currentSpeed = speed
        val index = service.getCurrentIndex()
        if (index != -1) currentIndex = index
    }

    /**
     * Keeps the view in step with the service's session kind (UI thread).
     */
    private fun syncOneShotMode() {
        if (isStarting) return
        if (isExporting) return // an export also counts as active, but says nothing about what is read
        val osText = PlaybackService.oneShotText
        if (!viewingOneShot) {
            if (osText == null || !PlaybackService.oneShotActive) return
            enterOneShotView(osText, PlaybackService.oneShotLang ?: "en")
        } else {
            if (PlaybackService.oneShotActive || playbackService?.isServiceActive() != true) return
            applySavedState()
        }
        val index = playbackService?.getCurrentIndex() ?: -1
        if (index != -1) currentIndex = index
        setupList(currentText)
    }

    private fun isResumeRequest(intent: Intent): Boolean =
        intent.getBooleanExtra("is_resume", false) || !intent.hasExtra(EXTRA_TEXT)

    private fun handleIntent(intent: Intent) {
        val oneShotText = PlaybackService.oneShotText
        if (intent.getBooleanExtra("is_resume", false) && intent.getBooleanExtra("is_oneshot", false) && oneShotText != null) {
            enterOneShotView(oneShotText, PlaybackService.oneShotLang ?: "en")
        } else if (isRecreating || isResumeRequest(intent)) {
            applySavedState()
        } else {
            isStarting = true
            viewingOneShot = false
            currentText = intent.getStringExtra(EXTRA_TEXT) ?: ""
            currentVoicePath = intent.getStringExtra(EXTRA_VOICE_PATH) ?: ""
            currentSpeed = intent.getFloatExtra(EXTRA_SPEED, PlaybackSpeedUtils.DEFAULT_PLAYBACK_SPEED)
            currentSteps = intent.getIntExtra(EXTRA_STEPS, 5)
            currentLang = intent.getStringExtra(EXTRA_LANG) ?: "en"
            currentBookPath = intent.getStringExtra(EXTRA_BOOK_PATH)
            currentChapterHref = intent.getStringExtra(EXTRA_CHAPTER_HREF)
            currentPageIndex = intent.getIntExtra(EXTRA_PAGE_INDEX, -1)

            // Reset state for new playback
            currentIndex = -1
            isExporting = false

            saveState()
        }

        setupList(currentText)
    }

    override fun onResume() {
        super.onResume()
        syncOneShotMode()
        val newText = getSharedPreferences("SupertonicPrefs", MODE_PRIVATE).getString("last_text", "") ?: ""
        if (!viewingOneShot && newText.isNotEmpty() && newText != currentText) {
            applySavedState()
            setupList(currentText)
        }
        syncFromService()
        playbackService?.setListener(playbackListener)
    }

    private val playbackReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            when (intent?.action) {
                "com.brahmadeo.supertonic.tts.SLEEP_TIMER_EXPIRED" -> {
                    finish()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = android.content.IntentFilter().apply {
            addAction("com.brahmadeo.supertonic.tts.SLEEP_TIMER_EXPIRED")
        }
        ContextCompat.registerReceiver(
            this,
            playbackReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStop() {
        super.onStop()
        unregisterReceiver(playbackReceiver)
    }

    private fun handleSleepTimerClick() {
        val service = playbackService
        if (service == null) {
            Toast.makeText(this, "Playback service not ready", Toast.LENGTH_SHORT).show()
            return
        }
        val currentSeconds = service.getSleepTimerSeconds()
        val nextMinutes = when {
            currentSeconds == 0 -> 10
            currentSeconds <= 10 * 60 -> 20
            currentSeconds <= 20 * 60 -> 30
            else -> 0
        }

        service.setSleepTimer(nextMinutes)
        if (nextMinutes == 0) {
            Toast.makeText(this, "Sleep timer turned off", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Sleep timer set to $nextMinutes minutes", Toast.LENGTH_SHORT).show()
        }
        sleepTimerSeconds = nextMinutes * 60
    }

    private fun setupList(text: String) {
        // Must split exactly like PlaybackService, or highlighting drifts from the audio.
        val splitLang = SpeechPlanner.splitLang(currentLang, TextNormalizer.isAutoLangEnabled(this))
        splitJob?.cancel()
        // Off the UI thread: a book chapter is hundreds of KB.
        splitJob = lifecycleScope.launch {
            sentences = withContext(Dispatchers.Default) { TextNormalizer().splitIntoSentences(text, splitLang) }
        }
    }

    private fun handlePlayPause() {
        if (isPlaying) {
            // Real pause: keeps the AudioTrack, the buffered audio and the producer state.
            playbackService?.pause()
        } else if (isServiceActive) {
            // Paused session still alive in the service: resume without re-synthesizing.
            playbackService?.play()
        } else if (currentIndex >= 0) {
            playFromIndex(currentIndex)
        } else {
            startPlaybackFromIntent()
        }
    }

    private fun handleStop() {
        playbackService?.stop()
        // Now, because the service may need a moment to end and home must not offer "Resume" until then.
        if (!viewingOneShot) getSharedPreferences("SupertonicPrefs", MODE_PRIVATE).edit { putBoolean("is_playing", false) }
        finish()
    }

    private fun startPlaybackFromIntent() {
        if (!viewingOneShot && currentText.isNotEmpty()) playbackService?.setSpeed(currentSpeed)
        playFromIndex(0)
        isStarting = false
    }

    private fun playFromIndex(index: Int) {
        if (currentText.isEmpty()) return
        if (viewingOneShot) {
            playbackService?.speakOnceFrom(currentText, currentLang, currentVoicePath, currentSpeed, currentSteps, index)
            return
        }
        saveState()
        playbackService?.synthesizeAndPlay(currentText, currentLang, currentVoicePath, currentSpeed, currentSteps, index)
    }

    private fun saveState() {
        if (viewingOneShot) {
            getSharedPreferences("SupertonicPrefs", MODE_PRIVATE).edit {
                putFloat("last_speed", currentSpeed)
                putFloat("speed", currentSpeed)
            }
            return
        }
        getSharedPreferences("SupertonicPrefs", MODE_PRIVATE).edit {
            putString("last_text", currentText)
                .putString("last_voice_path", currentVoicePath)
                .putFloat("last_speed", currentSpeed)
                .putFloat("speed", currentSpeed)
                .putInt("last_steps", currentSteps)
                .putString("last_lang", currentLang)
                .putBoolean("is_playing", true)
                .putString("last_book_path", currentBookPath)
                .putString("last_chapter_href", currentChapterHref)
                .putInt("last_page_index", currentPageIndex)
        }
    }

    private fun updateIndexState(index: Int) {
        if (viewingOneShot) return
        getSharedPreferences("SupertonicPrefs", MODE_PRIVATE).edit {
            putInt("last_index", index)
        }
    }

    private fun getExportFileName(text: String): String {
        val base = text.trim().split(Regex("\\s+")).take(5)
            .map { word -> word.filter(Char::isLetterOrDigit) }
            .filter { it.isNotEmpty() }
            .joinToString("_")
            .ifEmpty { "Supertonic_TTS" }
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "${base}_$timestamp.wav"
    }

    private fun startExport() {
        if (currentText.isEmpty()) {
            Toast.makeText(this, "No text to save", Toast.LENGTH_SHORT).show()
            return
        }

        exportCurrent = 0
        exportTotal = sentences.size
        isExporting = true

        val filename = getExportFileName(currentText)
        val appDir = getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: File(filesDir, "Music")
        if (!appDir.exists()) appDir.mkdirs()
        val file = File(appDir, filename)

        playbackService?.exportAudio(currentText, currentLang, currentVoicePath, currentSpeed, currentSteps, file.absolutePath)
    }

    override fun onDestroy() {
        super.onDestroy()
        playbackService?.removeListener(playbackListener)
        if (isBound) unbindService(connection)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)

        // If a new playback intent is delivered, trigger playback start
        if (!isResumeRequest(intent) && playbackService != null) {
            startPlaybackFromIntent()
        }
    }
}
