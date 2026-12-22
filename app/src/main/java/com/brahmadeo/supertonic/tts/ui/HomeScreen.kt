package com.brahmadeo.supertonic.tts.ui

import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.brahmadeo.supertonic.tts.R as AppR
import com.brahmadeo.supertonic.tts.ui.components.SpeedSlider
import com.brahmadeo.supertonic.tts.utils.LANGUAGES
import com.brahmadeo.supertonic.tts.utils.Voices
import com.brahmadeo.supertonic.tts.utils.languageOf
import com.brahmadeo.supertonic.tts.viewmodel.MainViewModel
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    vm: MainViewModel,
    onRead: (String) -> Unit,
    onResume: () -> Unit,
    onSavedAudioClick: () -> Unit,
    onHistoryClick: () -> Unit,
    onQueueClick: () -> Unit,
    onLexiconClick: () -> Unit,
    onOpenEbookClick: () -> Unit
) {
    val inputText = vm.inputText
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var prevInputText by remember { mutableStateOf(inputText) }
    LaunchedEffect(inputText) { // a text that arrives while the settings are open
        if (inputText != prevInputText) {
            prevInputText = inputText
            showSettings = false
        }
    }

    if (showSettings) {
        SettingsScreen(vm, onBack = { showSettings = false }, onLexiconClick = onLexiconClick)
        return
    }

    var showLibrary by remember { mutableStateOf(false) }
    var quickExpanded by rememberSaveable { mutableStateOf(true) }

    val placeholder = stringResource(AppR.string.default_input_text)
    val readLabel = when {
        vm.isInitializing -> stringResource(AppR.string.initializing)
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
                                onClick = { showLibrary = false; vm.clearAndStop() }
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
            // Top: the input fills the remaining space and scrolls inside itself.
            var isFocused by remember { mutableStateOf(false) }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp)
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { vm.inputText = it },
                    placeholder = {
                        if (!isFocused) {
                            Text(placeholder)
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
                                if (!pasted.isNullOrEmpty()) vm.inputText = inputText + pasted
                            }) {
                                Icon(Icons.Default.ContentPaste, contentDescription = stringResource(AppR.string.home_paste))
                            }
                            if (inputText.isNotEmpty()) {
                                IconButton(onClick = { vm.inputText = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = stringResource(AppR.string.home_clear))
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .onFocusChanged { isFocused = it.isFocused },
                    shape = MaterialTheme.shapes.large
                )
            }

            // Actions stay pinned under the input, so they are never pushed off screen.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SummaryActionRow(
                    inputText = inputText,
                    onRead = { onRead(inputText.ifEmpty { placeholder }) },
                    readLabel = readLabel
                )

                if (vm.canResume && !vm.isInitializing && !vm.isSynthesizing) {
                    val resumeContentDesc = stringResource(AppR.string.resume_content_description)
                    FilledTonalButton(
                        onClick = onResume,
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
                val voiceName = Voices.label(context, vm.voice)
                val langSummary = stringResource(
                    if (vm.isAutoLang && (vm.lang == "sk" || vm.lang == "en")) AppR.string.home_auto else languageOf(vm.lang).nameRes
                )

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
                                    "$voiceName · ${String.format(Locale.US, "%.1fx", vm.speed)} · $langSummary",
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
                                    // At most ~35% of the screen, so the input keeps room on small screens.
                                    .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.35f).dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        VoiceSelector(stringResource(AppR.string.voice_style_label), vm.voices, vm.voice, vm::selectVoice)
                                    }
                                    Box(modifier = Modifier.weight(1f)) {
                                        LanguageSelector(vm.lang, vm::chooseLang)
                                    }
                                }

                                SpeedSlider(vm.speed, vm::changeSpeed)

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

            if (vm.showMiniPlayer) {
                ElevatedCard(
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    ),
                    onClick = onResume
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
                                text = vm.miniPlayerTitle,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = vm::togglePlayback) {
                            Icon(
                                imageVector = if (vm.miniPlayerIsPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = stringResource(if (vm.miniPlayerIsPlaying) AppR.string.notif_pause else AppR.string.notif_play),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun VoiceSelector(label: String, voices: List<String>, selected: String, onSelected: (String) -> Unit) {
    val context = LocalContext.current
    DropdownSelector(label, voices, selected, { Voices.label(context, it) }, onSelected)
}

@Composable
internal fun LanguageSelector(selected: String, onSelected: (String) -> Unit) {
    DropdownSelector(
        stringResource(AppR.string.language_label),
        LANGUAGES.map { it.code },
        selected,
        { stringResource(languageOf(it).nameRes) },
        onSelected
    )
}
