package com.brahmadeo.supertonic.tts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.brahmadeo.supertonic.tts.R
import com.brahmadeo.supertonic.tts.utils.Voices
import com.brahmadeo.supertonic.tts.viewmodel.MainViewModel
import com.brahmadeo.supertonic.tts.viewmodel.ModelQuestion

/** The dialogs of the home and settings screens; the view model says which one is open. */
@Composable
fun MainDialogs(vm: MainViewModel, onPlayNow: (String) -> Unit, onImportVoice: () -> Unit) {
    vm.queueQuestion?.let { text ->
        ConfirmDialog(
            title = stringResource(R.string.playback_active_title),
            text = stringResource(R.string.playback_active_message),
            confirm = stringResource(R.string.add_to_queue),
            onConfirm = { vm.queueQuestion = null; vm.addToQueue(text) },
            dismiss = stringResource(R.string.play_now),
            onDismissClick = { vm.queueQuestion = null; onPlayNow(text) },
            onClose = { vm.queueQuestion = null }
        )
    }

    when (val question = vm.modelQuestion) {
        is ModelQuestion.Download -> ConfirmDialog(
            title = stringResource(if (question.choice != null) R.string.v3_download_title else R.string.v3_update_title),
            text = stringResource(if (question.choice != null) R.string.v3_download_message else R.string.v3_update_message),
            confirm = stringResource(R.string.v3_download_button),
            onConfirm = { vm.downloadFor(question.choice) },
            onClose = { vm.modelQuestion = null }
        )
        is ModelQuestion.Delete -> {
            val isV1 = question.version == "v1"
            ConfirmDialog(
                title = stringResource(if (isV1) R.string.v1_delete_title else R.string.v3_delete_title),
                text = stringResource(if (isV1) R.string.v1_delete_message else R.string.v3_delete_message),
                confirm = stringResource(R.string.delete),
                isDestructive = true,
                onConfirm = { vm.deleteModel(question.version) },
                onClose = { vm.modelQuestion = null }
            )
        }
        null -> {}
    }

    if (vm.showCustomVoices) CustomVoicesDialog(vm, onImportVoice)

    vm.voiceToDelete?.let { file ->
        ConfirmDialog(
            title = stringResource(R.string.delete_voice_title),
            text = stringResource(R.string.delete_voice_message, Voices.label(LocalContext.current, file)),
            confirm = stringResource(R.string.delete),
            isDestructive = true,
            onConfirm = { vm.deleteVoice(file) },
            onClose = { vm.voiceToDelete = null }
        )
    }
}

@Composable
private fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
    isDestructive: Boolean = false,
    dismiss: String = stringResource(R.string.cancel),
    onDismissClick: () -> Unit = onClose
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = if (isDestructive) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                else ButtonDefaults.textButtonColors()
            ) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismissClick) { Text(dismiss) } }
    )
}

@Composable
private fun CustomVoicesDialog(vm: MainViewModel, onImport: () -> Unit) {
    val context = LocalContext.current
    val ownVoices = vm.voices.filterNot { Voices.isBuiltIn(it) }
    val linkStyle = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))

    AlertDialog(
        onDismissRequest = { vm.showCustomVoices = false },
        title = { Text(stringResource(R.string.custom_voices_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    text = stringResource(R.string.custom_voices_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = buildAnnotatedString {
                        append("Tip: Voice styles are .json files containing speaker characteristics. You can extract them from your own voice recordings using the external python project: ")
                        withLink(LinkAnnotation.Url("https://github.com/saurabhv749/supertonic3-voice-clone", styles = linkStyle)) {
                            append("supertonic3-voice-clone")
                        }
                        append(" on a computer.")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.import_voice_style_button))
                }
                if (ownVoices.isEmpty()) {
                    Text(
                        text = "No custom voices imported yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                } else {
                    Column(
                        modifier = Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (file in ownVoices) {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = Voices.label(context, file),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { vm.voiceToDelete = file }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Delete Voice",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.showCustomVoices = false }) { Text(stringResource(R.string.close_button)) }
        }
    )
}
