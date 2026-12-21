package com.brahmadeo.supertonic.tts.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.brahmadeo.supertonic.tts.R
import com.brahmadeo.supertonic.tts.summary.InAppPhase
import com.brahmadeo.supertonic.tts.summary.SummaryFailure
import com.brahmadeo.supertonic.tts.summary.SummaryLanguages
import com.brahmadeo.supertonic.tts.summary.SummaryOptions
import com.brahmadeo.supertonic.tts.summary.SummaryPrefs
import com.brahmadeo.supertonic.tts.summary.SummaryResultMode
import com.brahmadeo.supertonic.tts.summary.SummaryStyle
import com.brahmadeo.supertonic.tts.summary.rememberInAppSummaryController

private enum class ChipKind { STYLE, LANG, RESULT }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SummaryActionRow(
    inputText: String,
    onRead: () -> Unit,
    readLabel: String,
    readEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val controller = rememberInAppSummaryController()

    // Saved defaults (re-read whenever this composable re-enters composition).
    var savedStyle by remember { mutableStateOf(SummaryPrefs.defaultStyle(context)) }
    var savedLang by remember { mutableStateOf(SummaryPrefs.outputLang(context)) }
    var savedMode by remember { mutableStateOf(SummaryPrefs.resultMode(context)) }
    // Per-summary overrides.
    var style by remember { mutableStateOf(savedStyle) }
    var lang by remember { mutableStateOf(savedLang) }
    var mode by remember { mutableStateOf(savedMode) }

    var showKeyDialog by remember { mutableStateOf(false) }

    fun runSummary() {
        controller.summarize(inputText, SummaryOptions(style, lang, mode))
    }

    val failure = controller.errorFailure
    LaunchedEffect(failure, controller.error) {
        if (controller.error != null &&
            (failure == SummaryFailure.NO_API_KEY || failure == SummaryFailure.BAD_API_KEY)
        ) showKeyDialog = true
    }

    val keyFailure = failure == SummaryFailure.NO_API_KEY || failure == SummaryFailure.BAD_API_KEY

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onRead, enabled = readEnabled, modifier = Modifier.weight(1f)) {
                Text("▶ $readLabel", maxLines = 1)
            }
            FilledTonalButton(
                onClick = {
                    if (controller.hasApiKey()) runSummary() else showKeyDialog = true
                },
                enabled = inputText.isNotBlank(),
                modifier = Modifier.weight(1f),
            ) { Text("✨ " + stringResource(R.string.sumrow_summarize), maxLines = 1) }
        }

        // Option chips
        val allowed = remember { SummaryPrefs.allowedLangs(context) + SummaryPrefs.fallbackLang(context) }
        val langs = SummaryLanguages.all.filter { it.code in allowed }
        val sameText = stringResource(R.string.sumrow_same_as_text)
        val styleLabel = stringResource(style.labelRes)
        val langLabel = lang?.let { stringResource(SummaryLanguages.byCode(it).nameRes) } ?: sameText

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OptionChip(
                label = "✨ $styleLabel ▾",
                highlighted = style != savedStyle,
                onMakeDefault = { SummaryPrefs.setDefaultStyle(context, style); savedStyle = style },
            ) { close ->
                SummaryStyle.entries.forEach { s ->
                    RadioItem(stringResource(s.labelRes), s == style) { style = s; close() }
                }
            }
            OptionChip(
                label = "$langLabel ▾",
                highlighted = lang != savedLang,
                onMakeDefault = { SummaryPrefs.setOutputLang(context, lang); savedLang = lang },
            ) { close ->
                RadioItem(sameText, lang == null) { lang = null; close() }
                langs.forEach { l ->
                    RadioItem(stringResource(l.nameRes), lang == l.code) { lang = l.code; close() }
                }
            }
            OptionChip(
                label = stringResource(
                    if (mode == SummaryResultMode.READ_ALOUD) R.string.sumrow_result_read else R.string.sumrow_result_show
                ) + " ▾",
                highlighted = mode != savedMode,
                onMakeDefault = { SummaryPrefs.setResultMode(context, mode); savedMode = mode },
            ) { close ->
                RadioItem(stringResource(R.string.sumrow_result_show_option), mode == SummaryResultMode.SHOW_FIRST) {
                    mode = SummaryResultMode.SHOW_FIRST; close()
                }
                RadioItem(stringResource(R.string.sumrow_result_read_option), mode == SummaryResultMode.READ_ALOUD) {
                    mode = SummaryResultMode.READ_ALOUD; close()
                }
            }
        }
    }

    if (showKeyDialog) {
        ApiKeyDialog(
            initial = SummaryPrefs.apiKey(context) ?: "",
            onSave = { key ->
                SummaryPrefs.setApiKey(context, key)
                showKeyDialog = false
                runSummary()
            },
            onCancel = { showKeyDialog = false; controller.dismiss() },
        )
    }

    val showSheet = (controller.phase == InAppPhase.WORKING || controller.summary != null || controller.error != null) &&
        !(controller.error != null && keyFailure)
    LaunchedEffect(showSheet) { if (showSheet) controller.syncReading() }
    if (showSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { controller.dismiss() }, sheetState = sheetState) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                controller.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                val summary = controller.summary
                when {
                    controller.phase == InAppPhase.WORKING -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.summary_working), Modifier.weight(1f))
                        TextButton(onClick = { controller.cancel(); controller.dismiss() }) {
                            Text(stringResource(R.string.summary_cancel))
                        }
                    }

                    summary != null -> {
                        val maxH = (LocalConfiguration.current.screenHeightDp * 0.6f).dp
                        Column(Modifier.heightIn(max = maxH).verticalScroll(rememberScrollState())) {
                            Text(summary, style = MaterialTheme.typography.bodyLarge)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (controller.reading) {
                                FilledTonalButton(onClick = { controller.stopReading() }) {
                                    Text(stringResource(R.string.summary_stop))
                                }
                            } else {
                                FilledTonalButton(onClick = { controller.readSummary() }) {
                                    Text(stringResource(R.string.sumrow_read_aloud))
                                }
                            }
                            OutlinedButton(onClick = { copyToClipboard(context, summary) }) {
                                Text(stringResource(R.string.sumrow_copy))
                            }
                            TextButton(onClick = { controller.dismiss() }) {
                                Text(stringResource(R.string.summary_close))
                            }
                        }
                    }

                    else -> TextButton(onClick = { controller.dismiss() }) {
                        Text(stringResource(R.string.summary_close))
                    }
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("summary", text))
}

@Composable
private fun RadioItem(label: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { RadioButton(selected = selected, onClick = null) },
        onClick = onClick,
    )
}

/** Surface-based chip: tap opens [options] menu, long-press opens a "Make default" menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OptionChip(
    label: String,
    highlighted: Boolean,
    onMakeDefault: () -> Unit,
    options: @Composable (close: () -> Unit) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var defaultOpen by remember { mutableStateOf(false) }
    Box {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
            contentColor = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant,
            border = BorderStroke(
                1.dp,
                if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
            ),
            modifier = Modifier.combinedClickable(
                onClick = { menuOpen = true },
                onLongClick = { defaultOpen = true },
            ),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            options { menuOpen = false }
        }
        DropdownMenu(expanded = defaultOpen, onDismissRequest = { defaultOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.sumrow_make_default)) },
                onClick = { onMakeDefault(); defaultOpen = false },
            )
        }
    }
}

@Composable
private fun ApiKeyDialog(initial: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    var key by remember { mutableStateOf(initial) }
    var showKey by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.sumrow_key_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text(stringResource(R.string.summary_api_key)) },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = stringResource(
                                    if (showKey) R.string.summary_api_key_hide else R.string.summary_api_key_show
                                )
                            )
                        }
                    },
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.summary_api_key_link),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable {
                        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        try { context.startActivity(i) } catch (_: Exception) {}
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(key.trim()) }, enabled = key.isNotBlank()) {
                Text(stringResource(R.string.sumrow_save))
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.summary_cancel)) } },
    )
}
