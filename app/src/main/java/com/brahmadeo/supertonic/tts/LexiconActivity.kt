package com.brahmadeo.supertonic.tts

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.brahmadeo.supertonic.tts.service.PlaybackService
import com.brahmadeo.supertonic.tts.ui.LexiconEditDialog
import com.brahmadeo.supertonic.tts.ui.LexiconScreen
import com.brahmadeo.supertonic.tts.ui.theme.SupertonicTheme
import com.brahmadeo.supertonic.tts.utils.AssetManager
import com.brahmadeo.supertonic.tts.utils.LexiconItem
import com.brahmadeo.supertonic.tts.utils.LexiconManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class LexiconActivity : ComponentActivity() {

    private var rules by mutableStateOf<List<LexiconItem>>(emptyList())
    private var importMessage by mutableStateOf<String?>(null)
    private var playbackService: PlaybackService? = null
    private var isBound = false

    /** One file at a time, so that quick changes are saved in their order. */
    private val fileIo = Dispatchers.IO.limitedParallelism(1)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(className: ComponentName, service: IBinder) {
            playbackService = (service as PlaybackService.LocalBinder).service
        }

        override fun onServiceDisconnected(arg0: ComponentName) {
            playbackService = null
        }
    }

    private val importLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { performImport(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        lifecycleScope.launch { rules = withContext(fileIo) { LexiconManager.load(this@LexiconActivity) } }
        isBound = bindService(Intent(this, PlaybackService::class.java), connection, BIND_AUTO_CREATE)

        setContent {
            SupertonicTheme {
                var showEditDialog by remember { mutableStateOf(false) }
                var editingItem by remember { mutableStateOf<LexiconItem?>(null) }

                if (showEditDialog) {
                    LexiconEditDialog(
                        item = editingItem,
                        onDismiss = { showEditDialog = false },
                        onSave = { term, replacement, ignoreCase, isRegex, lang ->
                            saveRule(editingItem, term, replacement, ignoreCase, isRegex, lang)
                            showEditDialog = false
                        },
                        onTest = ::testPronunciation
                    )
                }

                importMessage?.let { message ->
                    AlertDialog(
                        onDismissRequest = { importMessage = null },
                        title = { Text(stringResource(R.string.import_complete_title)) },
                        text = { Text(message) },
                        confirmButton = { TextButton(onClick = { importMessage = null }) { Text(stringResource(R.string.ok)) } }
                    )
                }

                LexiconScreen(
                    rules = rules,
                    onBackClick = { finish() },
                    onImportClick = { importLauncher.launch("application/json") },
                    onExportClick = ::performExport,
                    onAddClick = {
                        editingItem = null
                        showEditDialog = true
                    },
                    onEditClick = { item ->
                        editingItem = item
                        showEditDialog = true
                    },
                    onDeleteClick = { item -> persist(rules.filter { it.id != item.id }) },
                    onToggleEnabled = { item, enabled ->
                        persist(rules.map { if (it.id == item.id) it.copy(enabled = enabled) else it })
                    }
                )
            }
        }
    }

    private fun saveRule(existingItem: LexiconItem?, term: String, replacement: String, ignoreCase: Boolean, isRegex: Boolean, lang: String) {
        persist(
            if (existingItem == null) {
                rules + LexiconItem(term = term, replacement = replacement, ignoreCase = ignoreCase, isRegex = isRegex, lang = lang)
            } else rules.map {
                if (it.id != existingItem.id) it
                else it.copy(term = term, replacement = replacement, ignoreCase = ignoreCase, isRegex = isRegex, lang = lang)
            }
        )
    }

    /** Shows [newRules] at once and saves them, also if the screen is closed right after. */
    private fun persist(newRules: List<LexiconItem>) {
        rules = newRules
        lifecycleScope.launch {
            val isSaved = withContext(NonCancellable + fileIo) { LexiconManager.save(this@LexiconActivity, newRules) }
            if (!isSaved) {
                toast(getString(R.string.lexicon_save_failed), Toast.LENGTH_LONG)
                rules = withContext(fileIo) { LexiconManager.load(this@LexiconActivity) }
            }
        }
    }

    private fun performExport() {
        val exported = rules
        if (exported.isEmpty()) {
            toast(getString(R.string.no_rules_export))
            return
        }
        lifecycleScope.launch {
            val result = withContext(fileIo) {
                runCatching {
                    val file = File(cacheDir, "tts_output/supertonic_lexicon.json")
                    file.parentFile?.mkdirs()
                    file.writeText(LexiconManager.toJsonArray(exported).toString(2))
                    FileProvider.getUriForFile(this@LexiconActivity, "$packageName.fileprovider", file)
                }
            }
            val uri = result.getOrElse {
                toast(getString(R.string.export_failed_fmt, it.message))
                return@launch
            }
            val intent = Intent(Intent.ACTION_SEND)
                .setType("application/json")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(intent, getString(R.string.export_chooser_title)))
        }
    }

    private fun performImport(uri: Uri) {
        lifecycleScope.launch {
            val result = withContext(fileIo) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use { LexiconManager.parseImportJson(it.bufferedReader().readText()) }
                }
            }
            val import = result.getOrElse {
                toast(getString(R.string.import_error), Toast.LENGTH_LONG)
                return@launch
            } ?: return@launch
            val skipped = import.skippedCount

            if (import.items.isEmpty()) {
                val message = if (skipped > 0) getString(R.string.import_all_skipped_fmt, skipped) else getString(R.string.no_valid_rules)
                toast(message, Toast.LENGTH_LONG)
                return@launch
            }

            val (merged, counts) = LexiconManager.mergeImport(rules, import.items)
            val (added, updated) = counts
            if (added == 0 && updated == 0) {
                toast(if (skipped > 0) getString(R.string.import_no_changes_with_skipped_fmt, skipped) else getString(R.string.import_no_changes))
                return@launch
            }
            persist(merged)
            importMessage = if (skipped > 0) getString(R.string.import_stats_with_skipped_fmt, added, updated, skipped)
            else getString(R.string.import_stats_fmt, added, updated)
        }
    }

    private fun testPronunciation(text: String) {
        val service = playbackService
        if (service == null) {
            toast(getString(R.string.engine_error))
            return
        }
        lifecycleScope.launch {
            val prefs = getSharedPreferences("SupertonicPrefs", MODE_PRIVATE)
            val lang = prefs.getString("selected_lang", "en") ?: "en"
            val stylePath = withContext(Dispatchers.IO) {
                val context = this@LexiconActivity
                val version = AssetManager.resolveModelVersion(prefs.getString("preferred_model_engine", "default") ?: "default", lang)
                if (!AssetManager.isVersionReady(context, version)) return@withContext null
                AssetManager.stylePath(context, version, prefs.getString("selected_voice", "F3.json") ?: "F3.json")
            }
            if (stylePath == null) {
                toast("Assets not ready. Please download them on the main screen.", Toast.LENGTH_LONG)
                return@launch
            }
            // The carrier sentence and 10 steps make a short word audible and clear.
            val message = getString(R.string.testing_pronunciation_fmt, text.trim())
            toast(message)
            service.speakOnce("$message.", lang, stylePath, service.getSpeed(), 10)
        }
    }

    private fun toast(text: String, length: Int = Toast.LENGTH_SHORT) = Toast.makeText(this, text, length).show()

    override fun onDestroy() {
        super.onDestroy()
        if (isBound) unbindService(connection)
    }
}
