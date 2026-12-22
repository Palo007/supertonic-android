package com.brahmadeo.supertonic.tts.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import com.brahmadeo.supertonic.tts.summary.SummaryLanguages
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.brahmadeo.supertonic.tts.R
import com.brahmadeo.supertonic.tts.summary.GeminiModels
import com.brahmadeo.supertonic.tts.summary.QuotaTracker
import com.brahmadeo.supertonic.tts.summary.SummaryPrefs
import androidx.compose.material3.Switch
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.brahmadeo.supertonic.tts.summary.SummaryStyle

@Composable
fun SummarySettingsSection() {
    val context = LocalContext.current
    var apiKey by remember { mutableStateOf(SummaryPrefs.apiKey(context) ?: "") }
    var style by remember { mutableStateOf(SummaryPrefs.defaultStyle(context)) }
    var model by remember { mutableStateOf(SummaryPrefs.model(context)) }
    var model2 by remember { mutableStateOf(SummaryPrefs.secondaryModel(context)) }
    var modelList by remember { mutableStateOf(GeminiModels.cached(context)) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshFailed by remember { mutableStateOf(false) }
    var timeoutSec by remember { mutableStateOf(SummaryPrefs.timeoutSec(context)) }
    var fast by remember { mutableStateOf(SummaryPrefs.fastThinking(context)) }
    val scope = rememberCoroutineScope()
    var allowed by remember { mutableStateOf(SummaryPrefs.allowedLangs(context)) }
    var fallback by remember { mutableStateOf(SummaryPrefs.fallbackLang(context)) }
    var showLangDialog by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.summary_settings_title), style = MaterialTheme.typography.titleMedium)

        ApiKeyField(apiKey) { apiKey = it; SummaryPrefs.setApiKey(context, it) }

        DropdownSelector(
            stringResource(R.string.summary_default_style),
            SummaryStyle.entries,
            style,
            { stringResource(it.labelRes) },
        ) { style = it; SummaryPrefs.setDefaultStyle(context, it) }

        val options = (modelList + model + model2).distinct()
        DropdownSelector(stringResource(R.string.summary_model), options, model, { it }) {
            model = it; SummaryPrefs.setModel(context, it)
        }
        QuotaLine(model)
        DropdownSelector(stringResource(R.string.summary_model_secondary), options, model2, { it }) {
            model2 = it; SummaryPrefs.setSecondaryModel(context, it)
        }
        QuotaLine(model2)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = when {
                    refreshing -> stringResource(R.string.summary_models_refreshing)
                    refreshFailed -> stringResource(R.string.summary_models_refresh_failed)
                    else -> ""
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (refreshFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                enabled = !refreshing && apiKey.isNotBlank(),
                onClick = {
                    refreshing = true; refreshFailed = false
                    scope.launch {
                        val list = GeminiModels.refresh(context, apiKey.trim())
                        refreshing = false
                        if (list == null) refreshFailed = true else modelList = list
                    }
                }
            ) { Text(stringResource(R.string.summary_models_refresh)) }
        }

        DropdownSelector(
            stringResource(R.string.summary_timeout),
            (SummaryPrefs.TIMEOUT_CHOICES + timeoutSec).distinct().sorted(),
            timeoutSec,
            { stringResource(R.string.summary_timeout_value, it) },
        ) { timeoutSec = it; SummaryPrefs.setTimeoutSec(context, it) }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.summary_fast_thinking), style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f))
            Switch(checked = fast, onCheckedChange = { fast = it; SummaryPrefs.setFastThinking(context, it) })
        }
        Text(
            text = stringResource(R.string.summary_models_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        val fallbackName = stringResource(SummaryLanguages.byCode(fallback).nameRes)
        DropdownSelector(
            stringResource(R.string.summary_fallback_language),
            SummaryLanguages.all.map { it.code },
            fallback,
            { stringResource(SummaryLanguages.byCode(it).nameRes) },
        ) {
            SummaryPrefs.setFallbackLang(context, it)
            fallback = it
            allowed = SummaryPrefs.allowedLangs(context)
        }

        val langNames = SummaryLanguages.all.filter { it.code in allowed }.map { stringResource(it.nameRes) }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.summary_languages), style = MaterialTheme.typography.bodyMedium)
                Text(
                    langNames.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = { showLangDialog = true }) {
                Text(stringResource(R.string.summary_languages_change))
            }
        }
        Text(
            text = stringResource(R.string.summary_languages_hint, fallbackName),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (showLangDialog) {
            val draft = remember { mutableStateListOf<String>().apply { addAll(allowed) } }
            AlertDialog(
                onDismissRequest = { showLangDialog = false },
                title = { Text(stringResource(R.string.summary_languages)) },
                text = {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 400.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        SummaryLanguages.all.forEach { lang ->
                            val isFallback = lang.code == fallback
                            val checked = isFallback || lang.code in draft
                            val toggle = {
                                if (!isFallback) {
                                    if (lang.code in draft) draft.remove(lang.code) else draft.add(lang.code)
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isFallback) { toggle() }
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { toggle() },
                                    enabled = !isFallback
                                )
                                val name = stringResource(lang.nameRes)
                                Text(if (isFallback) "$name ${stringResource(R.string.summary_languages_fallback)}" else name)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val result = draft.toSet() + fallback
                        SummaryPrefs.setAllowedLangs(context, result)
                        allowed = result
                        showLangDialog = false
                    }) { Text(stringResource(android.R.string.ok)) }
                },
                dismissButton = {
                    TextButton(onClick = { showLangDialog = false }) { Text(stringResource(android.R.string.cancel)) }
                }
            )
        }

        Text(
            text = stringResource(R.string.summary_privacy_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Today's local request count / learned limit / block for [model]. */
@Composable
private fun QuotaLine(model: String) {
    val context = LocalContext.current
    var st by remember(model) { mutableStateOf(QuotaTracker.status(context, model)) }
    // A summary may have run, or a block expired, while the page was in the back stack.
    LifecycleResumeEffect(model) {
        st = QuotaTracker.status(context, model)
        onPauseOrDispose {}
    }
    val text = when {
        st.blockedUntil != null -> stringResource(
            R.string.summary_quota_blocked,
            android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(st.blockedUntil!!))
        )
        st.dailyLimit != null -> stringResource(R.string.summary_quota_used_limit, st.usedToday, st.dailyLimit!!)
        else -> stringResource(R.string.summary_quota_used, st.usedToday)
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (st.exhausted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    )
}
