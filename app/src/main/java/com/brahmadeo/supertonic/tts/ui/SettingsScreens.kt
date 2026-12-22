package com.brahmadeo.supertonic.tts.ui

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.brahmadeo.supertonic.tts.R as AppR
import com.brahmadeo.supertonic.tts.a11y.A11yEnabler
import com.brahmadeo.supertonic.tts.a11y.ReadScreenTileService
import com.brahmadeo.supertonic.tts.ui.components.SpeedSlider
import com.brahmadeo.supertonic.tts.utils.Voices
import com.brahmadeo.supertonic.tts.utils.languageOf
import com.brahmadeo.supertonic.tts.viewmodel.MainViewModel
import com.brahmadeo.supertonic.tts.viewmodel.ModelQuestion
import java.util.Locale
import kotlin.math.roundToInt

private const val PAGE_VOICE = "voice"
private const val PAGE_SUMMARIES = "summaries"
private const val PAGE_READER = "reader"
private const val PAGE_ADVANCED = "advanced"

/** By sibilance mode, see SupertonicTTS.sibilanceMode. */
private val SIBILANCE_LABELS = listOf(
    AppR.string.sibilance_off,
    AppR.string.sibilance_deesser_recommended,
    AppR.string.sibilance_high_shelf,
    AppR.string.sibilance_low_pass,
    AppR.string.sibilance_deesser_aggressive
)

private fun engineLabel(engine: String): Int = when (engine) {
    "v1" -> AppR.string.model_engine_v1
    "v3" -> AppR.string.model_engine_v3
    else -> AppR.string.model_engine_default
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit, onLexiconClick: () -> Unit) {
    val context = LocalContext.current
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler { if (page != null) page = null else onBack() }

    val title = when (page) {
        PAGE_VOICE -> stringResource(AppR.string.setg_voice_speech)
        PAGE_SUMMARIES -> stringResource(AppR.string.setg_summaries)
        PAGE_READER -> stringResource(AppR.string.screen_reader_label)
        PAGE_ADVANCED -> stringResource(AppR.string.setg_advanced)
        else -> stringResource(AppR.string.setg_title)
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
                    VoiceSelector(stringResource(AppR.string.voice_style_label), vm.voices, vm.voice, vm::selectVoice)
                    SpeedSlider(vm.speed, vm::changeSpeed)
                    LanguageSelector(vm.lang, vm::chooseLang)
                    if (vm.lang == "sk" || vm.lang == "en") {
                        SettingSwitchRow(
                            label = stringResource(AppR.string.auto_lang_label),
                            description = stringResource(AppR.string.auto_lang_desc),
                            checked = vm.isAutoLang,
                            onCheckedChange = { vm.isAutoLang = it }
                        )
                    }
                    SettingsNavRow(
                        icon = Icons.AutoMirrored.Filled.LibraryBooks,
                        title = stringResource(AppR.string.action_custom_voices),
                        subtitle = null,
                        onClick = { vm.showCustomVoices = true }
                    )
                    SettingSwitchRow(
                        label = stringResource(AppR.string.mix_voices_label),
                        checked = vm.isMixing,
                        onCheckedChange = { vm.isMixing = it }
                    )
                    AnimatedVisibility(visible = vm.isMixing) {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            VoiceSelector(stringResource(AppR.string.voice_style_2_label), vm.voices, vm.voice2) { vm.voice2 = it }
                            SliderWithLabel(
                                label = stringResource(AppR.string.mix_ratio_label),
                                value = vm.mixAlpha,
                                onValueChange = { vm.mixAlpha = it },
                                valueRange = 0f..1f,
                                steps = 9,
                                displayValue = "${(vm.mixAlpha * 100).roundToInt()}%"
                            )
                        }
                    }
                }

                PAGE_SUMMARIES -> SummarySettingsSection()

                PAGE_READER -> ScreenReaderSettingsRow()

                PAGE_ADVANCED -> {
                    DropdownSelector(
                        stringResource(AppR.string.model_engine_label),
                        listOf("default", "v1", "v3"),
                        vm.engine,
                        { stringResource(engineLabel(it)) },
                        vm::chooseEngine
                    )
                    SliderWithLabel(
                        label = stringResource(AppR.string.quality_label),
                        value = vm.steps.toFloat(),
                        onValueChange = { vm.steps = it.roundToInt() },
                        valueRange = 1f..10f,
                        steps = 8,
                        displayValue = "${vm.steps} steps"
                    )
                    SliderWithLabel(
                        label = stringResource(AppR.string.sentence_gap_label),
                        value = vm.sentenceGap,
                        onValueChange = { vm.sentenceGap = (it * 20).roundToInt() / 20f },
                        valueRange = 0f..1f,
                        steps = 19,
                        displayValue = String.format(Locale.US, "%.2f s", vm.sentenceGap)
                    )
                    DropdownSelector(
                        stringResource(AppR.string.sibilance_reduction_label),
                        SIBILANCE_LABELS.indices.toList(),
                        vm.sibilanceMode,
                        { stringResource(SIBILANCE_LABELS.getOrElse(it) { SIBILANCE_LABELS[0] }) }
                    ) { vm.sibilanceMode = it }
                    // Slovak has its own number/date rules; the English-style toggle does not apply.
                    if (vm.lang != "en" && vm.lang != "ko" && vm.lang != "sk") {
                        SettingSwitchRow(
                            label = stringResource(AppR.string.advanced_normalization_label),
                            description = stringResource(AppR.string.advanced_normalization_desc),
                            checked = vm.isAdvancedNormalization,
                            onCheckedChange = { vm.isAdvancedNormalization = it }
                        )
                    }

                    if (vm.canDeleteV1 || vm.canDeleteV3) {
                        SettingsGroup(title = stringResource(AppR.string.setg_danger_zone), icon = Icons.Default.Delete) {
                            if (vm.canDeleteV1) {
                                DangerRow(stringResource(AppR.string.action_delete_v1)) { vm.modelQuestion = ModelQuestion.Delete("v1") }
                            }
                            if (vm.canDeleteV3) {
                                DangerRow(stringResource(AppR.string.action_delete_v3)) { vm.modelQuestion = ModelQuestion.Delete("v3") }
                            }
                        }
                    }
                }

                else -> {
                    SettingsNavRow(
                        icon = Icons.Default.RecordVoiceOver,
                        title = stringResource(AppR.string.setg_voice_speech),
                        subtitle = listOf(
                            Voices.label(context, vm.voice),
                            String.format(Locale.US, "%.2fx", vm.speed),
                            stringResource(languageOf(vm.lang).nameRes)
                        ).joinToString(" · "),
                        onClick = { page = PAGE_VOICE }
                    )
                    SettingsNavRow(
                        icon = Icons.Default.AutoAwesome,
                        title = stringResource(AppR.string.setg_summaries),
                        subtitle = stringResource(AppR.string.setg_summaries_sub),
                        onClick = { page = PAGE_SUMMARIES }
                    )
                    SettingsNavRow(
                        icon = Icons.Default.Accessibility,
                        title = stringResource(AppR.string.screen_reader_label),
                        subtitle = stringResource(
                            if (A11yEnabler.isEnabled(context)) AppR.string.setg_on else AppR.string.setg_off
                        ),
                        onClick = { page = PAGE_READER }
                    )
                    SettingsNavRow(
                        icon = Icons.AutoMirrored.Filled.LibraryBooks,
                        title = stringResource(AppR.string.setg_pronunciation),
                        subtitle = stringResource(AppR.string.setg_pronunciation_sub),
                        enabled = vm.lang != "ko",
                        onClick = onLexiconClick
                    )
                    SettingsNavRow(
                        icon = Icons.Default.Tune,
                        title = stringResource(AppR.string.setg_advanced),
                        subtitle = stringResource(engineLabel(vm.engine)),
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
private fun DangerRow(text: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
        Spacer(modifier = Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
    }
}

/** Status of the app's own screen reader (accessibility service) with a shortcut to turn it on. */
@Composable
private fun ScreenReaderSettingsRow() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(A11yEnabler.isEnabled(context)) }
    LifecycleResumeEffect(context) { // the user may come back from the system settings
        enabled = A11yEnabler.isEnabled(context)
        onPauseOrDispose { }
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
            if (Build.VERSION.SDK_INT >= 33) {
                TextButton(onClick = { requestReadScreenTile(context) }) {
                    Text(stringResource(AppR.string.screen_reader_add_tile))
                }
            }
            TextButton(onClick = {
                try {
                    context.startActivity(
                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Exception) { }
            }) {
                Text(stringResource(AppR.string.screen_reader_open_settings))
            }
        }
    }
}

/** Android 13+: the system asks the user to add the Read screen tile to Quick Settings. */
private fun requestReadScreenTile(context: Context) {
    if (Build.VERSION.SDK_INT < 33) return
    try {
        val sbm = context.getSystemService(StatusBarManager::class.java) ?: return
        sbm.requestAddTileService(
            ComponentName(context, ReadScreenTileService::class.java),
            context.getString(AppR.string.screen_reader_tile_label),
            android.graphics.drawable.Icon.createWithResource(context, AppR.drawable.ic_tile_read_screen),
            context.mainExecutor
        ) { }
    } catch (_: Exception) { }
}
