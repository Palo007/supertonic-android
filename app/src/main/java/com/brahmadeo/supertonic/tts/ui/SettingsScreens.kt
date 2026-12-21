package com.brahmadeo.supertonic.tts.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Accessibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.brahmadeo.supertonic.tts.R as AppR
import java.util.Locale
import kotlin.math.roundToInt

private const val PAGE_VOICE = "voice"
private const val PAGE_SUMMARIES = "summaries"
private const val PAGE_READER = "reader"
private const val PAGE_ADVANCED = "advanced"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    languages: Map<String, String>, currentLangCode: String, onLangChange: (String) -> Unit,
    voices: Map<String, String>, selectedVoiceFile: String, onVoiceChange: (String) -> Unit,
    preferredModelEngine: String, onPreferredModelEngineChange: (String) -> Unit, onCustomVoicesClick: () -> Unit,
    isMixingEnabled: Boolean, onMixingEnabledChange: (Boolean) -> Unit,
    selectedVoiceFile2: String, onVoice2Change: (String) -> Unit,
    mixAlpha: Float, onMixAlphaChange: (Float) -> Unit,
    speed: Float, onSpeedChange: (Float) -> Unit, steps: Int, onStepsChange: (Int) -> Unit,
    sentenceGap: Float, onSentenceGapChange: (Float) -> Unit,
    isAdvancedNormalizationEnabled: Boolean, onAdvancedNormalizationEnabledChange: (Boolean) -> Unit,
    isAutoLangEnabled: Boolean, onAutoLangEnabledChange: (Boolean) -> Unit,
    sibilanceMode: Int, onSibilanceModeChange: (Int) -> Unit,
    onResetClick: () -> Unit, onLexiconClick: () -> Unit,
    onDeleteV1Click: () -> Unit, onDeleteV2Click: () -> Unit, onDeleteV3Click: () -> Unit,
    canDeleteV1: Boolean, isV2Ready: Boolean, isV3Ready: Boolean
) {
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler { if (page != null) page = null else onBack() }

    val title = when (page) {
        PAGE_VOICE -> stringResource(AppR.string.setg_voice_speech)
        PAGE_SUMMARIES -> stringResource(AppR.string.setg_summaries)
        PAGE_READER -> stringResource(AppR.string.screen_reader_label)
        PAGE_ADVANCED -> stringResource(AppR.string.setg_advanced)
        else -> stringResource(AppR.string.setg_title)
    }

    val defaultVoiceFiles = remember {
        listOf(
            "M1.json", "M2.json", "M3.json", "M4.json", "M5.json",
            "F1.json", "F2.json", "F3.json", "F4.json", "F5.json"
        )
    }
    val voiceEntries = voices.toMap()
    val sortedVoiceNames = remember(voiceEntries) {
        voiceEntries.keys.toList().sortedWith { name1, name2 ->
            val file1 = voiceEntries[name1] ?: ""
            val file2 = voiceEntries[name2] ?: ""
            val isCustom1 = file1 !in defaultVoiceFiles
            val isCustom2 = file2 !in defaultVoiceFiles
            when {
                isCustom1 && !isCustom2 -> -1
                !isCustom1 && isCustom2 -> 1
                else -> name1.compareTo(name2, ignoreCase = true)
            }
        }
    }

    val defaultEngineLabel = stringResource(AppR.string.model_engine_default)
    val v1EngineLabel = stringResource(AppR.string.model_engine_v1)
    val v2EngineLabel = stringResource(AppR.string.model_engine_v2)
    val v3EngineLabel = stringResource(AppR.string.model_engine_v3)
    val selectedEngineLabel = when (preferredModelEngine) {
        "v1" -> v1EngineLabel
        "v2" -> v2EngineLabel
        "v3" -> v3EngineLabel
        else -> defaultEngineLabel
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = { if (page != null) page = null else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(AppR.string.setg_back))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (page) {
                PAGE_VOICE -> {
                    val voiceName = voices.entries.find { it.value == selectedVoiceFile }?.key ?: ""
                    DropdownSelector(
                        label = stringResource(AppR.string.voice_style_label),
                        options = sortedVoiceNames,
                        selectedOption = voiceName,
                        onOptionSelected = { name -> onVoiceChange(voices[name] ?: "M1.json") }
                    )
                    SliderWithLabel(
                        label = stringResource(AppR.string.speed_label),
                        value = speed,
                        onValueChange = onSpeedChange,
                        valueRange = com.brahmadeo.supertonic.tts.utils.PlaybackSpeedUtils.SLIDER_MIN_SPEED..com.brahmadeo.supertonic.tts.utils.PlaybackSpeedUtils.SLIDER_MAX_SPEED,
                        steps = com.brahmadeo.supertonic.tts.utils.PlaybackSpeedUtils.SLIDER_STEPS,
                        displayValue = String.format(Locale.US, "%.2fx", speed),
                        leadingIcon = Icons.Default.Speed,
                        isSpeedSlider = true
                    )
                    DropdownSelector(
                        label = stringResource(AppR.string.language_label),
                        options = languages.keys.toList(),
                        selectedOption = languages.entries.find { it.value == currentLangCode }?.key ?: "English",
                        onOptionSelected = { name -> onLangChange(languages[name] ?: "en") }
                    )
                    if (currentLangCode == "sk" || currentLangCode == "en") {
                        SettingSwitchRow(
                            label = stringResource(AppR.string.auto_lang_label),
                            description = stringResource(AppR.string.auto_lang_desc),
                            checked = isAutoLangEnabled,
                            onCheckedChange = onAutoLangEnabledChange
                        )
                    }
                    SettingsNavRow(
                        icon = Icons.AutoMirrored.Filled.LibraryBooks,
                        title = stringResource(AppR.string.action_custom_voices),
                        subtitle = null,
                        onClick = onCustomVoicesClick
                    )
                    SettingSwitchRow(
                        label = stringResource(AppR.string.mix_voices_label),
                        description = null,
                        checked = isMixingEnabled,
                        onCheckedChange = onMixingEnabledChange
                    )
                    AnimatedVisibility(visible = isMixingEnabled) {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            DropdownSelector(
                                label = stringResource(AppR.string.voice_style_2_label),
                                options = sortedVoiceNames,
                                selectedOption = voices.entries.find { it.value == selectedVoiceFile2 }?.key ?: "",
                                onOptionSelected = { name -> onVoice2Change(voices[name] ?: "M2.json") }
                            )
                            SliderWithLabel(
                                label = stringResource(AppR.string.mix_ratio_label),
                                value = mixAlpha,
                                onValueChange = onMixAlphaChange,
                                valueRange = 0f..1f,
                                steps = 9,
                                displayValue = "${(mixAlpha * 100).toInt()}%"
                            )
                        }
                    }
                }

                PAGE_SUMMARIES -> SummarySettingsSection()

                PAGE_READER -> ScreenReaderSettingsRow()

                PAGE_ADVANCED -> {
                    DropdownSelector(
                        label = stringResource(AppR.string.model_engine_label),
                        options = listOf(defaultEngineLabel, v1EngineLabel, v2EngineLabel, v3EngineLabel),
                        selectedOption = selectedEngineLabel,
                        onOptionSelected = { label ->
                            val code = when (label) {
                                v1EngineLabel -> "v1"
                                v2EngineLabel -> "v2"
                                v3EngineLabel -> "v3"
                                else -> "default"
                            }
                            onPreferredModelEngineChange(code)
                        }
                    )
                    SliderWithLabel(
                        label = stringResource(AppR.string.quality_label),
                        value = steps.toFloat(),
                        onValueChange = { onStepsChange(it.toInt()) },
                        valueRange = 1f..10f,
                        steps = 8,
                        displayValue = "$steps steps"
                    )
                    SliderWithLabel(
                        label = stringResource(AppR.string.sentence_gap_label),
                        value = sentenceGap,
                        onValueChange = { onSentenceGapChange((it * 20).roundToInt() / 20f) },
                        valueRange = 0f..1f,
                        steps = 19,
                        displayValue = String.format(Locale.US, "%.2f s", sentenceGap)
                    )
                    val sibilanceOptions = listOf(
                        stringResource(AppR.string.sibilance_off),
                        stringResource(AppR.string.sibilance_deesser_recommended),
                        stringResource(AppR.string.sibilance_high_shelf),
                        stringResource(AppR.string.sibilance_low_pass),
                        stringResource(AppR.string.sibilance_deesser_aggressive)
                    )
                    DropdownSelector(
                        label = stringResource(AppR.string.sibilance_reduction_label),
                        options = sibilanceOptions,
                        selectedOption = sibilanceOptions.getOrElse(sibilanceMode) { sibilanceOptions[0] },
                        onOptionSelected = { selected ->
                            val index = sibilanceOptions.indexOf(selected)
                            if (index >= 0) onSibilanceModeChange(index)
                        }
                    )
                    // Slovak has its own number/date rules; the English-style toggle does not apply.
                    if (currentLangCode != "en" && currentLangCode != "ko" && currentLangCode != "sk") {
                        SettingSwitchRow(
                            label = stringResource(AppR.string.advanced_normalization_label),
                            description = stringResource(AppR.string.advanced_normalization_desc),
                            checked = isAdvancedNormalizationEnabled,
                            onCheckedChange = onAdvancedNormalizationEnabledChange
                        )
                    }

                    DangerZone(
                        currentLangCode = currentLangCode,
                        onDeleteV1Click = onDeleteV1Click,
                        onDeleteV2Click = onDeleteV2Click,
                        onDeleteV3Click = onDeleteV3Click,
                        canDeleteV1 = canDeleteV1,
                        isV2Ready = isV2Ready,
                        isV3Ready = isV3Ready
                    )
                }

                else -> {
                    val voiceName = voices.entries.find { it.value == selectedVoiceFile }?.key ?: ""
                    val langName = languages.entries.find { it.value == currentLangCode }?.key ?: ""
                    SettingsNavRow(
                        icon = Icons.Default.RecordVoiceOver,
                        title = stringResource(AppR.string.setg_voice_speech),
                        subtitle = listOf(voiceName, String.format(Locale.US, "%.2fx", speed), langName)
                            .filter { it.isNotEmpty() }.joinToString(" · "),
                        onClick = { page = PAGE_VOICE }
                    )
                    SettingsNavRow(
                        icon = Icons.Default.AutoAwesome,
                        title = stringResource(AppR.string.setg_summaries),
                        subtitle = stringResource(AppR.string.setg_summaries_sub),
                        onClick = { page = PAGE_SUMMARIES }
                    )
                    val readerContext = androidx.compose.ui.platform.LocalContext.current
                    SettingsNavRow(
                        icon = Icons.Default.Accessibility,
                        title = stringResource(AppR.string.screen_reader_label),
                        subtitle = stringResource(
                            if (com.brahmadeo.supertonic.tts.a11y.A11yEnabler.isEnabled(readerContext))
                                AppR.string.setg_on else AppR.string.setg_off
                        ),
                        onClick = { page = PAGE_READER }
                    )
                    SettingsNavRow(
                        icon = Icons.AutoMirrored.Filled.LibraryBooks,
                        title = stringResource(AppR.string.setg_pronunciation),
                        subtitle = stringResource(AppR.string.setg_pronunciation_sub),
                        enabled = currentLangCode != "ko",
                        onClick = onLexiconClick
                    )
                    SettingsNavRow(
                        icon = Icons.Default.Tune,
                        title = stringResource(AppR.string.setg_advanced),
                        subtitle = selectedEngineLabel,
                        onClick = { page = PAGE_ADVANCED }
                    )
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingsNavRow(icon: ImageVector, title: String, subtitle: String?, enabled: Boolean = true, onClick: () -> Unit) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.38f),
        enabled = enabled,
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.large,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SettingSwitchRow(
    label: String,
    description: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (description != null) {
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun DangerZone(
    currentLangCode: String,
    onDeleteV1Click: () -> Unit,
    onDeleteV2Click: () -> Unit,
    onDeleteV3Click: () -> Unit,
    canDeleteV1: Boolean,
    isV2Ready: Boolean,
    isV3Ready: Boolean
) {
    SettingsGroup(title = stringResource(AppR.string.setg_danger_zone), icon = Icons.Default.Delete) {
        if (canDeleteV1) DangerRow(Icons.Default.Delete, stringResource(AppR.string.action_delete_v1)) { onDeleteV1Click() }
        if (isV2Ready && currentLangCode == "en") DangerRow(Icons.Default.Delete, stringResource(AppR.string.action_delete_v2)) { onDeleteV2Click() }
        if (isV3Ready && currentLangCode == "en") DangerRow(Icons.Default.Delete, stringResource(AppR.string.action_delete_v3)) { onDeleteV3Click() }
    }
}

@Composable
private fun DangerRow(icon: ImageVector, text: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.error)
        Spacer(modifier = Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
    }
}

/** Status of the app's own screen reader (accessibility service) with a shortcut to turn it on. */
@Composable
private fun ScreenReaderSettingsRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var enabled by remember { mutableStateOf(settingsIsScreenReaderEnabled(context)) }
    val lifecycle = (context as? androidx.lifecycle.LifecycleOwner)?.lifecycle
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) enabled = settingsIsScreenReaderEnabled(context)
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(AppR.string.screen_reader_label),
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                stringResource(if (enabled) AppR.string.screen_reader_desc_on else AppR.string.screen_reader_desc_off),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                TextButton(onClick = { settingsRequestAddReadScreenTile(context) }) {
                    Text(stringResource(AppR.string.screen_reader_add_tile))
                }
            }
            TextButton(onClick = {
                try {
                    context.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Exception) { }
            }) {
                Text(stringResource(AppR.string.screen_reader_open_settings))
            }
        }
    }
}

/** Android 13+: the system asks the user to add the Read screen tile to Quick Settings. */
private fun settingsRequestAddReadScreenTile(context: android.content.Context) {
    if (android.os.Build.VERSION.SDK_INT < 33) return
    try {
        val sbm = context.getSystemService(android.app.StatusBarManager::class.java) ?: return
        sbm.requestAddTileService(
            android.content.ComponentName(context, com.brahmadeo.supertonic.tts.a11y.ReadScreenTileService::class.java),
            context.getString(AppR.string.screen_reader_tile_label),
            android.graphics.drawable.Icon.createWithResource(context, AppR.drawable.ic_tile_read_screen),
            context.mainExecutor
        ) { }
    } catch (_: Exception) { }
}

private fun settingsIsScreenReaderEnabled(context: android.content.Context): Boolean =
    com.brahmadeo.supertonic.tts.a11y.A11yEnabler.isEnabled(context)
