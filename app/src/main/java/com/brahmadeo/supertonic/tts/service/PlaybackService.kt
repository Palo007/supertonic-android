@file:Suppress("DEPRECATION")
package com.brahmadeo.supertonic.tts.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.brahmadeo.supertonic.tts.PlaybackActivity
import com.brahmadeo.supertonic.tts.R
import com.brahmadeo.supertonic.tts.SupertonicTTS
import com.brahmadeo.supertonic.tts.utils.AssetManager
import com.brahmadeo.supertonic.tts.utils.EbookManager
import com.brahmadeo.supertonic.tts.utils.LexiconManager
import com.brahmadeo.supertonic.tts.utils.PcmCache
import com.brahmadeo.supertonic.tts.utils.PlaybackSpeedUtils
import com.brahmadeo.supertonic.tts.utils.QueueItem
import com.brahmadeo.supertonic.tts.utils.QueueManager
import com.brahmadeo.supertonic.tts.utils.SpeechPlanner
import com.brahmadeo.supertonic.tts.utils.TextNormalizer
import com.brahmadeo.supertonic.tts.utils.WavUtils
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The app's player: one reading or export at a time, then the queue and the next chapter of the book.
 * This class decides what is read and keeps focus, notification and listeners in step; [SpeechPlayer]
 * makes the sound and [CurrentBook] reads the book. Call it on the main thread, where all its state lives.
 */
class PlaybackService : Service(), AudioManager.OnAudioFocusChangeListener {

    inner class LocalBinder : Binder() {
        val service: PlaybackService get() = this@PlaybackService
    }

    private enum class Mode { IDLE, READING, EXPORTING }

    private val listeners = CopyOnWriteArrayList<PlaybackListener>()
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val prefs by lazy { getSharedPreferences("SupertonicPrefs", MODE_PRIVATE) }
    private val player by lazy { SpeechPlayer(attributionContext) }
    private val book by lazy { CurrentBook(this) }

    private val attributionContext: Context by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) createAttributionContext("supertonic_playback") else this
    }
    private val audioManager by lazy { attributionContext.getSystemService(AUDIO_SERVICE) as AudioManager }
    private val notificationManager by lazy { attributionContext.getSystemService(NOTIFICATION_SERVICE) as NotificationManager }
    private lateinit var mediaSession: MediaSessionCompat
    private lateinit var wakeLock: PowerManager.WakeLock

    private var mode = Mode.IDLE
    /** From the start of an item until its first sound is ready. */
    private var buffering = false
    private var isTransitioning = false
    private var currentSentenceIndex = -1
    private var sleepTimerSecondsRemaining = 0
    private val isPlaying: Boolean get() = player.isPlaying

    /** The reading, export or stop that runs now, see [switchTo]. */
    private var job: Job? = null
    private var token: SupertonicTTS.CancelToken? = null
    private val running = Mutex()

    private var pauseTimeoutJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var focusRequest: AudioFocusRequest? = null
    private var resumeOnFocusGain = false
    /** While a new reading waits for the old one to end: whether the user has paused it already. Null otherwise. */
    private var startPaused: Boolean? = null
    /** Headphones unplugged or Bluetooth lost: don't go on from the phone's speaker. */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = pause()
    }
    private var coverPath = ""
    private var cover: Icon? = null

    companion object {
        private const val TAG = "PlaybackService"
        private const val CHANNEL_ID = "supertonic_playback"
        private const val NOTIFICATION_ID = 1
        /** A pause longer than this falls back to a full stop (releases track, focus, wakelock). */
        private const val MAX_PAUSE_MS = 10 * 60 * 1000L
        private const val WAKE_LOCK_MS = 10 * 60 * 1000L
        private const val ACTION_NOTIF_PAUSE = "com.brahmadeo.supertonic.tts.action.PAUSE"
        private const val ACTION_NOTIF_PLAY = "com.brahmadeo.supertonic.tts.action.PLAY"
        private const val ACTION_NOTIF_STOP = "com.brahmadeo.supertonic.tts.action.STOP"
        /** Starts with a dot: the name of a finished export never does. */
        private const val EXPORT_PREFIX = ".export"
        private val VERSION_IN_PATH = Regex("/(v[13])/")

        /** Text/lang of the last one-shot read (null after a normal read); lets PlaybackActivity show it without touching saved resume state. */
        var oneShotText: String? = null
            private set
        var oneShotLang: String? = null
            private set
        /** True while a one-shot session is synthesizing/playing/paused; false after it stops/finishes or a normal read starts. */
        var oneShotActive = false
            private set
    }

    override fun onBind(intent: Intent): IBinder = LocalBinder()

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Playback", NotificationManager.IMPORTANCE_LOW)
            )
        }
        LexiconManager.load(this)
        TextNormalizer.ensureSlovakData(this)
        QueueManager.initialize(this)

        val powerManager = attributionContext.getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Supertonic:PlaybackWakeLock").apply {
            setReferenceCounted(false)
        }
        mediaSession = MediaSessionCompat(attributionContext, "SupertonicMediaSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = play()
                override fun onPause() = pause()
                override fun onStop() = stop()
            })
            // Media cards in shades and islands need a title. Not the text itself: it may be private, and the
            // lock screen and Bluetooth devices show this too.
            setMetadata(
                MediaMetadataCompat.Builder()
                    .putString(MediaMetadataCompat.METADATA_KEY_TITLE, getString(R.string.app_name))
                    .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, getString(R.string.notif_playing))
                    .build()
            )
        }
        ContextCompat.registerReceiver(
            this, noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        player.speed = PlaybackSpeedUtils.readSaved(prefs, "last_speed", PlaybackSpeedUtils.readSaved(prefs, "speed"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "STOP_PLAYBACK", ACTION_NOTIF_STOP -> stop()
            ACTION_NOTIF_PAUSE -> pause()
            ACTION_NOTIF_PLAY -> play()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(noisyReceiver)
        player.isPlaying = false // silent at once; the cancelled reading closes the track
        scope.cancel()
        token?.cancel()
        oneShotActive = false
        abandonAudioFocus()
        wakeLock.release()
        mediaSession.release()
        notificationManager.cancel(NOTIFICATION_ID)
        book.close()
    }

    // --- Called by the app's screens and the screen reader ---

    /** Reads [text], then the queue and, with auto-play on, the rest of the open book. */
    fun synthesizeAndPlay(text: String, lang: String, stylePath: String, speed: Float, steps: Int, startIndex: Int) =
        start(QueueItem(text = text, lang = lang, stylePath = stylePath, steps = steps, startIndex = startIndex), speed, oneShot = false)

    /** Reads only [text] (screen reader, summaries, voice tests). */
    fun speakOnce(text: String, lang: String, stylePath: String, speed: Float, steps: Int) =
        speakOnceFrom(text, lang, stylePath, speed, steps, 0)

    fun speakOnceFrom(text: String, lang: String, stylePath: String, speed: Float, steps: Int, startIndex: Int) =
        start(QueueItem(text = text, lang = lang, stylePath = stylePath, steps = steps, startIndex = startIndex), speed, oneShot = true)

    /** [speed] is not used: a queued item is read at the speed set when its turn comes. */
    fun addToQueue(text: String, lang: String, stylePath: String, @Suppress("UNUSED_PARAMETER") speed: Float, steps: Int, startIndex: Int) =
        QueueManager.add(QueueItem(text = text, lang = lang, stylePath = stylePath, steps = steps, startIndex = startIndex))

    fun play() {
        if (startPaused != null) {
            startPaused = false
            return notifyState()
        }
        // Without a reading there is nothing to resume, e.g. a headset Play after the end.
        if (mode != Mode.READING || isPlaying) return notifyState()
        val since = SystemClock.elapsedRealtime()
        val focus = requestAudioFocus()
        resumeOnFocusGain = focus == AudioManager.AUDIOFOCUS_REQUEST_DELAYED // a call: play when it ends
        if (focus != AudioManager.AUDIOFOCUS_REQUEST_FAILED) pauseTimeoutJob?.cancel() // a refused resume still times out
        if (focus != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return notifyState()
        player.setVolume(1f) // a new grant ends an earlier ducking without a callback
        player.isPlaying = true
        keepAwake()
        publishState()
        scope.launch { player.logFirstSound("resume", since) }
    }

    fun pause() {
        resumeOnFocusGain = false
        if (startPaused != null) {
            startPaused = true
            return notifyState()
        }
        if (mode != Mode.READING) return notifyState()
        if (isPlaying) {
            player.isPlaying = false
            wakeLock.release()
            publishState()
        }
        pauseTimeoutJob?.cancel() // also when already paused: a pause during a call has no limit until now
        pauseTimeoutJob = scope.launch {
            delay(MAX_PAUSE_MS)
            Log.i(TAG, "Paused for too long, stopping playback")
            stop()
        }
    }

    /** Ends the reading or export; [PlaybackListener.onPlaybackStopped] follows when everything is released. */
    fun stop() = switchTo(Mode.IDLE) {}

    fun isServiceActive(): Boolean = mode != Mode.IDLE

    fun isExporting(): Boolean = mode == Mode.EXPORTING

    /** Adds [listener] and tells it the current state at once. */
    fun setListener(listener: PlaybackListener) {
        listeners.addIfAbsent(listener)
        listener.onStateChanged(isPlaying, isServiceActive(), isServiceActive())
        listener.onProgress(currentSentenceIndex, -1)
        listener.onTransitioningChanged(isTransitioning)
        listener.onSleepTimerUpdated(sleepTimerSecondsRemaining)
        listener.onSpeedChanged(player.speed)
    }

    fun removeListener(listener: PlaybackListener) {
        listeners.remove(listener)
    }

    /** Saves the whole [text] as a WAV file; [PlaybackListener.onExportComplete] follows, also when it fails or is stopped. */
    fun exportAudio(text: String, lang: String, stylePath: String, speed: Float, steps: Int, outputPath: String) {
        val item = QueueItem(text = text, lang = lang, stylePath = stylePath, steps = steps)
        switchTo(Mode.EXPORTING) { token ->
            abandonAudioFocus()
            becomeStarted()
            publishState()
            var saved = false
            try {
                writeWav(item, speed, File(outputPath), token)
                saved = true
            } finally {
                broadcast { it.onExportComplete(saved, outputPath) }
            }
        }
    }

    fun getCurrentIndex(): Int = currentSentenceIndex

    fun getSleepTimerSeconds(): Int = sleepTimerSecondsRemaining

    /** 0 switches the timer off. It only runs down while something is playing. */
    fun setSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        setSleepTimerSeconds(minutes * 60)
        if (minutes == 0) return
        sleepTimerJob = scope.launch {
            while (sleepTimerSecondsRemaining > 0) {
                delay(1000)
                if (isPlaying) setSleepTimerSeconds(sleepTimerSecondsRemaining - 1)
            }
            sendBroadcast(Intent("com.brahmadeo.supertonic.tts.SLEEP_TIMER_EXPIRED").setPackage(packageName))
            stop()
        }
    }

    private fun setSleepTimerSeconds(seconds: Int) {
        sleepTimerSecondsRemaining = seconds
        broadcast { it.onSleepTimerUpdated(seconds) }
    }

    fun getSpeed(): Float = player.speed

    /** Also saves [speed] as the user's choice for later readings. */
    fun setSpeed(speed: Float) {
        val clamped = PlaybackSpeedUtils.clampPlaybackSpeed(speed)
        player.speed = clamped
        prefs.edit {
            putFloat("last_speed", clamped)
            putFloat("speed", clamped)
        }
        broadcast { it.onSpeedChanged(clamped) }
    }

    // --- Sessions ---

    private fun start(item: QueueItem, speed: Float, oneShot: Boolean) {
        val since = SystemClock.elapsedRealtime()
        // Set now and not in the job, so callers that ask right after the start get the new reading.
        oneShotActive = oneShot
        oneShotText = if (oneShot) item.text else null
        oneShotLang = if (oneShot) item.lang else null
        currentSentenceIndex = item.startIndex
        switchTo(Mode.READING) { token -> readAll(item, oneShot, token, since) }
        player.speed = PlaybackSpeedUtils.clampPlaybackSpeed(speed)
        Log.i(SupertonicTTS.PERF_TAG, "tap kind=start idx=${item.startIndex} t=$since speed=${player.speed}")
    }

    /**
     * Silences and ends what runs now, then runs [block] and ends the session. The mutex keeps two jobs
     * from ever sharing the engine or the sound output, also when starts and stops follow each other
     * quickly; a job that is still waiting is dropped by the next one.
     */
    private fun switchTo(newMode: Mode, block: suspend (SupertonicTTS.CancelToken) -> Unit) {
        player.isPlaying = false
        pauseTimeoutJob?.cancel()
        resumeOnFocusGain = false
        startPaused = if (newMode == Mode.READING) false else null
        job?.cancel() // before the token, so the job sees a missing sentence as "stopped", not as a failure
        token?.cancel()
        mode = newMode
        val newToken = SupertonicTTS.CancelToken()
        token = newToken
        job = scope.launch {
            running.withLock {
                try {
                    block(newToken)
                } catch (e: Exception) {
                    if (isActive) Log.e(TAG, "$newMode failed", e)
                }
                ensureActive() // the next job may have taken over
                endSession()
            }
        }
    }

    /** Releases everything, removes the notification and tells the listeners. */
    private fun endSession() {
        val wasBook = !oneShotActive && mode != Mode.EXPORTING // only its own end takes away "Resume"
        mode = Mode.IDLE
        player.isPlaying = false
        pauseTimeoutJob?.cancel()
        resumeOnFocusGain = false
        currentSentenceIndex = -1
        oneShotActive = false
        abandonAudioFocus()
        wakeLock.release()
        setSleepTimer(0)
        if (wasBook) prefs.edit { putBoolean("is_playing", false) }
        updateMediaSession()
        stopForeground(STOP_FOREGROUND_REMOVE)
        notificationManager.cancel(NOTIFICATION_ID) // for the plain one, see showNotification
        stopSelf()
        notifyState()
        broadcast { it.onPlaybackStopped() }
    }

    private suspend fun readAll(first: QueueItem, oneShot: Boolean, token: SupertonicTTS.CancelToken, tappedAt: Long) {
        val pausedBefore = startPaused == true
        startPaused = null
        buffering = true
        player.isPlaying = true
        becomeStarted()
        publishState() // before the focus request: Android 15 grants it to a visible app or a foreground service only
        when (requestAudioFocus()) {
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> pauseUntilFocusGain() // a call: read when it ends
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> player.setVolume(1f)
            AudioManager.AUDIOFOCUS_REQUEST_FAILED -> Log.w(TAG, "Audio focus denied")
        }
        if (pausedBefore) pause()
        var item = first
        var since = tappedAt
        while (true) {
            read(item, oneShot, token, since)
            item = (if (oneShot) null else nextItem()) ?: break
            since = SystemClock.elapsedRealtime()
            buffering = true
            publishState()
        }
    }

    private suspend fun read(item: QueueItem, oneShot: Boolean, token: SupertonicTTS.CancelToken, since: Long) {
        currentSentenceIndex = item.startIndex
        keepAwake()
        val script = withContext(Dispatchers.IO) { scriptFor(item, token) }
        val start = script.validIndex(item.startIndex)
        showSentence(start, script.size)
        player.speak(
            script, start, since,
            onStart = {
                buffering = false
                loadCover() // not earlier: it would compete with the first sentence for the CPU
                publishState()
            },
            onSentence = { showSentence(it, script.size) },
            onSynthesized = {
                // Normally the last sentences still play now: enough time to prepare the next item.
                val next = if (oneShot) null else withContext(Dispatchers.Main) { QueueManager.peek() }
                if (next != null) player.prefetch(scriptFor(next, token), next.startIndex)
            }
        )
        broadcast { it.onProgress(script.size, script.size) }
    }

    private fun showSentence(index: Int, total: Int) {
        currentSentenceIndex = index
        keepAwake()
        broadcast { it.onProgress(index, total) }
    }

    /** What follows a normal reading: the queue first, then the next chapter or page of the book. */
    private suspend fun nextItem(): QueueItem? {
        QueueManager.next()?.let { return it }
        val path = prefs.getString("last_book_path", null)
        if (path.isNullOrEmpty() || !prefs.getBoolean("pref_auto_play_next", false)) return null
        setTransitioning(true)
        try {
            keepAwake()
            val part = book.next(path) ?: return null
            val lang = prefs.getString("last_lang", "en") ?: "en"
            val text = SpeechPlanner.withEndGuard(part.text, lang)
            prefs.edit {
                putString("last_text", text)
                putInt("last_index", 0)
                if (part.href != null) putString("last_chapter_href", part.href) else remove("last_chapter_href")
                if (part.href == null) putInt("last_page_index", part.pageIndex) else remove("last_page_index")
            }
            EbookManager.setLastReadChapter(this, path, part.href ?: "page_${part.pageIndex}")
            broadcast { it.onChapterChanged(text, part.href, part.pageIndex) }
            return QueueItem(
                text = text,
                lang = lang,
                stylePath = prefs.getString("last_voice_path", "") ?: "",
                steps = prefs.getInt("last_steps", 5)
            )
        } finally {
            setTransitioning(false)
        }
    }

    private fun setTransitioning(value: Boolean) {
        isTransitioning = value
        broadcast { it.onTransitioningChanged(value) }
    }

    /** Splits the text, so not on the main thread. The style path names the model. */
    private fun scriptFor(item: QueueItem, token: SupertonicTTS.CancelToken): SpeechScript {
        // A queued or resumed reading may name a model that was deleted since (or v2): the same voice of another one.
        val saved = VERSION_IN_PATH.find(item.stylePath)?.groupValues?.get(1)?.takeIf { AssetManager.isVersionReady(this, it) }
        val version = saved
            ?: AssetManager.modelFor(this, prefs.getString("preferred_model_engine", "default") ?: "default", item.lang)
        var stylePath = item.stylePath
        var lang = item.lang
        if (saved == null) {
            val parts = stylePath.split(';')
            stylePath = AssetManager.stylePath(this, version, parts[0], parts.getOrNull(1), parts.getOrNull(2)?.toFloatOrNull() ?: 0.5f)
            lang = AssetManager.sanitizeLanguageForModel(version, lang)
        }
        return SpeechScript(this, version, item.text, lang, stylePath, item.steps, token)
    }

    /** Writes to a temporary file first, so a cancelled or failed export leaves nothing behind. */
    private suspend fun writeWav(item: QueueItem, speed: Float, output: File, token: SupertonicTTS.CancelToken) = withContext(Dispatchers.IO) {
        val dir = output.absoluteFile.parentFile
        // Left over if the process was killed during an export; only one export runs at a time.
        dir?.listFiles { file -> file.name.startsWith(EXPORT_PREFIX) }?.forEach { it.delete() }
        val temp = File.createTempFile(EXPORT_PREFIX, ".tmp", dir)
        try {
            val script = scriptFor(item, token)
            check(SupertonicTTS.initialize(script.modelPath)) { "The voice model could not be loaded" }
            var hasSpeech = false
            WavUtils.WavWriter(temp, SupertonicTTS.getAudioSampleRate()).use { wav ->
                for (index in 0 until script.size) {
                    ensureActive()
                    launch(Dispatchers.Main) {
                        keepAwake()
                        broadcast { it.onProgress(index + 1, script.size) }
                    }
                    val spans = script.spans(index)
                    for (span in spans) {
                        wav.write(script.synthesize(span, speed) ?: continue)
                        hasSpeech = true
                    }
                    if (spans.isNotEmpty() && index < script.size - 1) wav.write(script.pause(index))
                }
            }
            ensureActive()
            check(hasSpeech) { "Nothing was synthesized" }
            check(temp.renameTo(output)) { "Could not create $output" }
        } finally {
            temp.delete()
        }
    }

    // --- Listeners, media session, notification ---

    private inline fun broadcast(call: (PlaybackListener) -> Unit) = listeners.forEach { call(it) }

    private fun notifyState() = broadcast { it.onStateChanged(isPlaying, isServiceActive(), isServiceActive()) }

    /** Brings lock screen, notification and listeners in line with the state above. */
    private fun publishState() {
        updateMediaSession()
        showNotification()
        notifyState()
    }

    private fun updateMediaSession() {
        val state = when {
            mode != Mode.READING -> PlaybackStateCompat.STATE_STOPPED
            !isPlaying -> PlaybackStateCompat.STATE_PAUSED
            buffering -> PlaybackStateCompat.STATE_BUFFERING
            else -> PlaybackStateCompat.STATE_PLAYING
        }
        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_STOP)
                .setState(state, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f)
                .build()
        )
        mediaSession.setSessionActivity(playerIntent()) // what a tap on the media card opens
        // Only while there is something to control: an idle session would keep the headset buttons from other players.
        mediaSession.isActive = mode == Mode.READING
    }

    /** Makes this a started service, so it does not die when all activities unbind. */
    private fun becomeStarted() {
        try {
            startService(Intent(this, PlaybackService::class.java))
        } catch (e: Exception) {
            // Android may refuse this in the background (screen reader with no activity open); keep reading.
            Log.w(TAG, "startService refused", e)
        }
    }

    private fun showNotification() {
        val notification = buildNotification()
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        } catch (e: Exception) {
            // Refused in the background: a plain notification still gives the user the controls.
            Log.w(TAG, "startForeground refused", e)
            notificationManager.notify(NOTIFICATION_ID, notification)
        }
    }

    /** Opens the player with what is read now. */
    private fun playerIntent(): PendingIntent {
        val activityIntent = Intent(this, PlaybackActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("is_resume", true)
            if (oneShotActive) putExtra("is_oneshot", true)
        }
        return PendingIntent.getActivity(this, if (oneShotActive) 1 else 0, activityIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun buildNotification(): Notification {
        val status = when {
            mode == Mode.EXPORTING -> R.string.notif_exporting
            !isPlaying -> R.string.notif_paused
            buffering -> R.string.notif_synthesizing
            else -> R.string.notif_playing
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(status))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(playerIntent())
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setStyle(androidx.media.app.NotificationCompat.MediaStyle().setMediaSession(mediaSession.sessionToken).setShowActionsInCompactView(0))
        if (!oneShotActive) cover?.let { builder.setLargeIcon(it) }
        when (status) {
            R.string.notif_playing ->
                builder.addAction(android.R.drawable.ic_media_pause, getString(R.string.notif_pause), actionIntent(ACTION_NOTIF_PAUSE, 1))
            R.string.notif_paused ->
                builder.addAction(android.R.drawable.ic_media_play, getString(R.string.notif_play), actionIntent(ACTION_NOTIF_PLAY, 2))
            else ->
                builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.cancel), actionIntent(ACTION_NOTIF_STOP, 3))
        }
        return builder.build()
    }

    /** The buttons target this service directly: no MEDIA_BUTTON receiver is declared. */
    private fun actionIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(this, requestCode, Intent(this, PlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Fetches the picture of the open book once; the notification gets it when it is there. */
    private fun loadCover() {
        if (oneShotActive) return
        val path = prefs.getString("last_book_path", null).orEmpty()
        if (path == coverPath) return
        coverPath = path
        cover = null
        scope.launch {
            val icon = book.cover(path) ?: return@launch
            if (path != coverPath) return@launch
            cover = icon
            if (mode == Mode.READING) showNotification()
        }
    }

    // --- Wake lock and audio focus ---

    /** Renewed for every sentence, because a chapter can take longer than the timeout. */
    private fun keepAwake() {
        if (isPlaying || mode == Mode.EXPORTING) wakeLock.acquire(WAKE_LOCK_MS)
    }

    private fun requestAudioFocus(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return audioManager.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
        val request = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAcceptsDelayedFocusGain(true)
            .setOnAudioFocusChangeListener(this)
            .build()
            .also { focusRequest = it }
        return audioManager.requestAudioFocus(request)
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            audioManager.abandonAudioFocus(this)
        }
    }

    private fun pauseUntilFocusGain() {
        pause()
        pauseTimeoutJob?.cancel() // also resume after a call of more than ten minutes
        resumeOnFocusGain = true
    }

    override fun onAudioFocusChange(focusChange: Int) {
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (isPlaying) pauseUntilFocusGain()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> player.setVolume(0.2f)
            AudioManager.AUDIOFOCUS_GAIN -> {
                player.setVolume(1.0f)
                if (resumeOnFocusGain) play()
            }
        }
    }
}
