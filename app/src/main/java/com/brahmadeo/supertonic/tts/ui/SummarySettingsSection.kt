package com.brahmadeo.supertonic.tts.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.brahmadeo.supertonic.tts.R
import com.brahmadeo.supertonic.tts.summary.SummaryPrefs
import com.brahmadeo.supertonic.tts.summary.SummaryStyle

@Composable
fun SummarySettingsSection() {
    val context = LocalContext.current
    var apiKey by remember { mutableStateOf(SummaryPrefs.apiKey(context) ?: "") }
    var showKey by remember { mutableStateOf(false) }
    var style by remember { mutableStateOf(SummaryPrefs.defaultStyle(context)) }
    var model by remember {
        mutableStateOf(SummaryPrefs.model(context).takeIf { it != SummaryPrefs.DEFAULT_MODEL } ?: "")
    }
    val styles = SummaryStyle.entries
    val labels = styles.map { stringResource(it.labelRes) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.summary_settings_title), style = MaterialTheme.typography.titleMedium)

        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it; SummaryPrefs.setApiKey(context, it) },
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
            modifier = Modifier.fillMaxWidth()
        )

        Text(
            text = stringResource(R.string.summary_api_key_link),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable {
                val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { context.startActivity(i) } catch (_: Exception) {}
            }
        )

        DropdownSelector(
            label = stringResource(R.string.summary_default_style),
            options = labels,
            selectedOption = labels[styles.indexOf(style)],
            onOptionSelected = { sel ->
                val idx = labels.indexOf(sel)
                if (idx >= 0) {
                    style = styles[idx]
                    SummaryPrefs.setDefaultStyle(context, style)
                }
            }
        )

        OutlinedTextField(
            value = model,
            onValueChange = { model = it; SummaryPrefs.setModel(context, it) },
            label = { Text(stringResource(R.string.summary_model)) },
            placeholder = { Text(SummaryPrefs.DEFAULT_MODEL) },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth()
        )

        Text(
            text = stringResource(R.string.summary_privacy_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
