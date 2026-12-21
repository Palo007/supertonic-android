package com.brahmadeo.supertonic.tts.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.brahmadeo.supertonic.tts.R as AppR
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    inputText: String,
    onInputTextChange: (String) -> Unit,
    placeholderText: String,
    isInitializing: Boolean,
    isSynthesizing: Boolean,
    onSynthesizeClick: () -> Unit,

    languages: Map<String, String>,
    currentLangCode: String,
    onLangChange: (String) -> Unit,

    voices: Map<String, String>,
    selectedVoiceFile: String,
    onVoiceChange: (String) -> Unit,

    preferredModelEngine: String,
    onPreferredModelEngineChange: (String) -> Unit,
    onCustomVoicesClick: () -> Unit,

    isMixingEnabled: Boolean,
    onMixingEnabledChange: (Boolean) -> Unit,
    selectedVoiceFile2: String,
    onVoice2Change: (String) -> Unit,
    mixAlpha: Float,
    onMixAlphaChange: (Float) -> Unit,

    speed: Float,
    onSpeedChange: (Float) -> Unit,
    steps: Int,
    onStepsChange: (Int) -> Unit,
    sentenceGap: Float = 0.2f,
    onSentenceGapChange: (Float) -> Unit = {},

    isAdvancedNormalizationEnabled: Boolean,
    onAdvancedNormalizationEnabledChange: (Boolean) -> Unit,
    isAutoLangEnabled: Boolean = true,
    onAutoLangEnabledChange: (Boolean) -> Unit = {},

    sibilanceMode: Int,
    onSibilanceModeChange: (Int) -> Unit,

    onResetClick: () -> Unit,
    onSavedAudioClick: () -> Unit,
    onHistoryClick: () -> Unit,
    onQueueClick: () -> Unit,
    onLexiconClick: () -> Unit,
    onDeleteV1Click: () -> Unit,
    onDeleteV2Click: () -> Unit,
    onDeleteV3Click: () -> Unit,
    onOpenEbookClick: () -> Unit,
    canDeleteV1: Boolean,
    isV2Ready: Boolean,
    isV3Ready: Boolean,

    canResume: Boolean,
    onResumeClick: () -> Unit,

    showMiniPlayer: Boolean,
    miniPlayerTitle: String,
    miniPlayerIsPlaying: Boolean,
    onMiniPlayerClick: () -> Unit,
    onMiniPlayerPlayPauseClick: () -> Unit
) {
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var prevInputText by remember { mutableStateOf(inputText) }
    LaunchedEffect(inputText) {
        if (inputText != prevInputText) {
            prevInputText = inputText
            if (showSettings) showSettings = false
        }
    }

    if (showSettings) {
        BackHandler { showSettings = false }
        SettingsScreen(
            onBack = { showSettings = false },
            languages = languages,
            currentLangCode = currentLangCode,
            onLangChange = onLangChange,
            voices = voices,
            selectedVoiceFile = selectedVoiceFile,
            onVoiceChange = onVoiceChange,
            preferredModelEngine = preferredModelEngine,
            onPreferredModelEngineChange = onPreferredModelEngineChange,
            onCustomVoicesClick = onCustomVoicesClick,
            isMixingEnabled = isMixingEnabled,
            onMixingEnabledChange = onMixingEnabledChange,
            selectedVoiceFile2 = selectedVoiceFile2,
            onVoice2Change = onVoice2Change,
            mixAlpha = mixAlpha,
            onMixAlphaChange = onMixAlphaChange,
            speed = speed,
            onSpeedChange = onSpeedChange,
            steps = steps,
            onStepsChange = onStepsChange,
            sentenceGap = sentenceGap,
            onSentenceGapChange = onSentenceGapChange,
            isAdvancedNormalizationEnabled = isAdvancedNormalizationEnabled,
            onAdvancedNormalizationEnabledChange = onAdvancedNormalizationEnabledChange,
            isAutoLangEnabled = isAutoLangEnabled,
            onAutoLangEnabledChange = onAutoLangEnabledChange,
            sibilanceMode = sibilanceMode,
            onSibilanceModeChange = onSibilanceModeChange,
            onResetClick = onResetClick,
            onLexiconClick = onLexiconClick,
            onDeleteV1Click = onDeleteV1Click,
            onDeleteV2Click = onDeleteV2Click,
            onDeleteV3Click = onDeleteV3Click,
            canDeleteV1 = canDeleteV1,
            isV2Ready = isV2Ready,
            isV3Ready = isV3Ready
        )
        return
    }

    var showLibrary by remember { mutableStateOf(false) }
    var quickExpanded by rememberSaveable { mutableStateOf(true) }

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

    val isLoading = isInitializing || isSynthesizing
    val readLabel = when {
        isInitializing -> stringResource(AppR.string.initializing)
        isSynthesizing -> stringResource(AppR.string.notif_synthesizing)
        else -> stringResource(AppR.string.synthesize_button)
    }

    val context = LocalContext.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(AppR.string.app_name),
                        style = MaterialTheme.typography.headlineMedium
                    )
                },
                actions = {
                    Box {
                        IconButton(onClick = { showLibrary = true }) {
                            Icon(Icons.Default.Menu, contentDescription = stringResource(AppR.string.home_library))
                        }
                        DropdownMenu(
                            expanded = showLibrary,
                            onDismissRequest = { showLibrary = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(AppR.string.action_saved)) },
                                leadingIcon = { Icon(Icons.Default.Save, contentDescription = null) },
                                onClick = { showLibrary = false; onSavedAudioClick() }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(AppR.string.action_queue)) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null) },
                                onClick = { showLibrary = false; onQueueClick() }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(AppR.string.action_history)) },
                                leadingIcon = { Icon(Icons.Default.History, contentDescription = null) },
                                onClick = { showLibrary = false; onHistoryClick() }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(AppR.string.action_open_ebook)) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.LibraryBooks, contentDescription = null) },
                                onClick = { showLibrary = false; onOpenEbookClick() }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource(AppR.string.home_clear_and_stop)) },
                                leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                                onClick = { showLibrary = false; onResetClick() }
                            )
                        }
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(AppR.string.home_settings))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .imePadding()
                .navigationBarsPadding()
        ) {
            // Top: input + actions (scrolls, takes remaining space)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                var isFocused by remember { mutableStateOf(false) }
                var isTextExpanded by remember { mutableStateOf(true) }
                var lineCount by remember { mutableIntStateOf(0) }

                LaunchedEffect(inputText) {
                    if (inputText.length > 500 && !isFocused) {
                        isTextExpanded = false
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box {
                        Text(
                            text = inputText,
                            style = LocalTextStyle.current,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(0.dp)
                                .alpha(0f),
                            onTextLayout = { lineCount = it.lineCount }
                        )

                        OutlinedTextField(
                            value = inputText,
                            onValueChange = onInputTextChange,
                            placeholder = {
                                if (!isFocused) {
                                    Text(placeholderText)
                                }
                            },
                            label = { Text(stringResource(AppR.string.input_label)) },
                            trailingIcon = {
                                Row {
                                    IconButton(onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        val pasted = cm?.primaryClip
                                            ?.takeIf { it.itemCount > 0 }
                                            ?.getItemAt(0)
                                            ?.coerceToText(context)
                                            ?.toString()
                                        if (!pasted.isNullOrEmpty()) onInputTextChange(inputText + pasted)
                                    }) {
                                        Icon(Icons.Default.ContentPaste, contentDescription = stringResource(AppR.string.home_paste))
                                    }
                                    if (inputText.isNotEmpty()) {
                                        IconButton(onClick = { onInputTextChange("") }) {
                                            Icon(Icons.Default.Close, contentDescription = stringResource(AppR.string.home_clear))
                                        }
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (isTextExpanded) Modifier.heightIn(min = 200.dp, max = 320.dp)
                                    else Modifier.heightIn(max = 130.dp)
                                )
                                .onFocusChanged {
                                    isFocused = it.isFocused
                                    if (it.isFocused) isTextExpanded = true
                                },
                            maxLines = if (isTextExpanded) 30 else 5,
                            shape = MaterialTheme.shapes.large
                        )
                    }

                    if (lineCount > 5) {
                        Text(
                            text = if (isTextExpanded) "Show less" else "Show more (${lineCount - 5} more lines)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .align(Alignment.End)
                                .padding(end = 8.dp)
                                .clickable { isTextExpanded = !isTextExpanded }
                        )
                    }
                }

                SummaryActionRow(
                    inputText = inputText,
                    onRead = onSynthesizeClick,
                    readLabel = readLabel,
                    readEnabled = true
                )

                if (canResume && !isLoading) {
                    val resumeContentDesc = stringResource(AppR.string.resume_content_description)
                    FilledTonalButton(
                        onClick = onResumeClick,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = resumeContentDesc }
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(resumeContentDesc)
                    }
                }
            }

            // Bottom: quick settings (hidden while the keyboard is open) + mini player
            if (!imeVisible) {
                val voiceName = voices.entries.find { it.value == selectedVoiceFile }?.key
                    ?: selectedVoiceFile.removeSuffix(".json")
                val langName = languages.entries.find { it.value == currentLangCode }?.key ?: "English"
                val langSummary =
                    if (isAutoLangEnabled && (currentLangCode == "sk" || currentLangCode == "en"))
                        stringResource(AppR.string.home_auto) else langName

                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { quickExpanded = !quickExpanded }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (quickExpanded)
                                    stringResource(AppR.string.home_quick_settings)
                                else
                                    "$voiceName · ${String.format(Locale.US, "%.1fx", speed)} · $langSummary",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = if (quickExpanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                                contentDescription = stringResource(
                                    if (quickExpanded) AppR.string.home_collapse else AppR.string.home_expand
                                ),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (quickExpanded) {
                            Column(
                                modifier = Modifier
                                    .heightIn(max = 380.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        DropdownSelector(
                                            label = stringResource(AppR.string.voice_style_label),
                                            options = sortedVoiceNames,
                                            selectedOption = voices.entries.find { it.value == selectedVoiceFile }?.key ?: "",
                                            onOptionSelected = { name -> onVoiceChange(voices[name] ?: "M1.json") }
                                        )
                                    }
                                    Box(modifier = Modifier.weight(1f)) {
                                        DropdownSelector(
                                            label = stringResource(AppR.string.language_label),
                                            options = languages.keys.toList(),
                                            selectedOption = langName,
                                            onOptionSelected = { name -> onLangChange(languages[name] ?: "en") }
                                        )
                                    }
                                }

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

                                TextButton(
                                    onClick = { showSettings = true },
                                    modifier = Modifier.align(Alignment.End)
                                ) {
                                    Text(stringResource(AppR.string.home_more_settings))
                                }
                            }
                        }
                    }
                }
            }

            if (showMiniPlayer) {
                ElevatedCard(
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    ),
                    onClick = onMiniPlayerClick
                ) {
                    Row(
                        modifier = Modifier
                            .padding(12.dp)
                            .fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(AppR.string.now_playing_title),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = miniPlayerTitle,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = onMiniPlayerPlayPauseClick) {
                            Icon(
                                imageVector = if (miniPlayerIsPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (miniPlayerIsPlaying) "Pause" else "Play",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}
