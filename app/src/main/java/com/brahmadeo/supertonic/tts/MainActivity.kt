package com.brahmadeo.supertonic.tts

import android.Manifest
import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.brahmadeo.supertonic.tts.ui.DownloadScreen
import com.brahmadeo.supertonic.tts.ui.MainDialogs
import com.brahmadeo.supertonic.tts.ui.MainScreen
import com.brahmadeo.supertonic.tts.ui.theme.SupertonicTheme
import com.brahmadeo.supertonic.tts.utils.EbookManager
import com.brahmadeo.supertonic.tts.utils.HistoryManager
import com.brahmadeo.supertonic.tts.utils.ebookType
import com.brahmadeo.supertonic.tts.viewmodel.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The home screen: opens other screens, files and shared texts. Its state and the settings are in [MainViewModel]. */
class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val bookPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { openBook(it) }
    }

    /** The library and the outline return the text of the chosen chapter. */
    private val chapterPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.getStringExtra(EbookOutlineActivity.EXTRA_TEXT)
        if (result.resultCode == RESULT_OK && !text.isNullOrEmpty()) viewModel.loadChapter(text)
    }

    private val historyPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.getStringExtra("selected_text")
        if (result.resultCode == RESULT_OK && !text.isNullOrEmpty()) viewModel.inputText = text
    }

    private val voicePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.importVoice(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        askForNotificationPermission()
        handleIntent(intent)

        setContent {
            SupertonicTheme(voiceFile = viewModel.voice) {
                val download = viewModel.download
                val screens = rememberSaveableStateHolder() // a download must not close the settings page
                if (download != null) {
                    DownloadScreen(
                        state = download,
                        onRetry = viewModel::retryDownload,
                        onClose = if (viewModel.canCloseDownload) viewModel::closeDownload else null
                    )
                } else {
                    screens.SaveableStateProvider("main") {
                        MainScreen(
                            vm = viewModel,
                            onRead = ::read,
                            onResume = ::openRunningPlayer,
                            onSavedAudioClick = { startActivity(Intent(this, SavedAudioActivity::class.java)) },
                            onHistoryClick = { historyPicker.launch(Intent(this, HistoryActivity::class.java)) },
                            onQueueClick = { startActivity(Intent(this, QueueActivity::class.java)) },
                            onLexiconClick = { startActivity(Intent(this, LexiconActivity::class.java)) },
                            onOpenEbookClick = ::openLibrary
                        )
                    }
                    MainDialogs(
                        vm = viewModel,
                        onPlayNow = ::playNow,
                        onImportVoice = { voicePicker.launch(arrayOf("*/*")) }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshResumeState()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun askForNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** Opens a shared PDF or EPUB, or loads a shared text or link into the editor. Each intent only once, also after a rotation. */
    private fun handleIntent(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_HANDLED, false)) return
        intent.putExtra(EXTRA_HANDLED, true)

        val file = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT || it.scheme == ContentResolver.SCHEME_FILE }

        lifecycleScope.launch {
            if (file != null && withContext(Dispatchers.IO) { file.ebookType(contentResolver) } != null) {
                openBook(file)
                return@launch
            }
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                ?: intent.data?.takeIf { it.isHierarchical }?.getQueryParameter("text")
            if (!text.isNullOrBlank()) viewModel.loadSharedText(text, intent.getBooleanExtra(EXTRA_PREFETCHED, false))
        }
    }

    private fun openBook(uri: Uri) {
        lifecycleScope.launch {
            val path = withContext(Dispatchers.IO) { EbookManager.importBook(applicationContext, uri) }
            if (path == null) {
                Toast.makeText(this@MainActivity, "Failed to import book", Toast.LENGTH_SHORT).show()
            } else {
                chapterPicker.launch(
                    Intent(this@MainActivity, EbookOutlineActivity::class.java).putExtra(EbookOutlineActivity.EXTRA_URI, path)
                )
            }
        }
    }

    private fun openLibrary() {
        if (EbookManager.getRecentBooks(this).isEmpty()) {
            bookPicker.launch(arrayOf("application/epub+zip", "application/pdf"))
        } else {
            chapterPicker.launch(Intent(this, EbookLibraryActivity::class.java))
        }
    }

    private fun read(text: String) {
        lifecycleScope.launch {
            val stylePath = viewModel.stylePath() ?: return@launch
            HistoryManager.saveItemAsync(this@MainActivity, text, HistoryManager.currentVoiceLabel(this@MainActivity), "")
            if (viewModel.isPlayerActive) viewModel.queueQuestion = text else openPlayer(text, stylePath)
        }
    }

    private fun playNow(text: String) {
        lifecycleScope.launch { viewModel.stylePath()?.let { openPlayer(text, it) } }
    }

    private fun openPlayer(text: String, stylePath: String) {
        startActivity(
            Intent(this, PlaybackActivity::class.java)
                .putExtra(PlaybackActivity.EXTRA_TEXT, text)
                .putExtra(PlaybackActivity.EXTRA_VOICE_PATH, stylePath)
                .putExtra(PlaybackActivity.EXTRA_SPEED, viewModel.speed)
                .putExtra(PlaybackActivity.EXTRA_STEPS, viewModel.steps)
                .putExtra(PlaybackActivity.EXTRA_LANG, viewModel.lang)
        )
    }

    private fun openRunningPlayer() {
        startActivity(
            Intent(this, PlaybackActivity::class.java)
                .putExtra("is_resume", true)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        )
    }

    companion object {
        /** Boolean extra: EXTRA_TEXT is already the text to read, do not fetch a URL from it. */
        const val EXTRA_PREFETCHED = "supertonic_prefetched"
        private const val EXTRA_HANDLED = "intent_handled"
    }
}
