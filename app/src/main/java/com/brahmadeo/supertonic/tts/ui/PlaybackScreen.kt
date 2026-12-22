package com.brahmadeo.supertonic.tts.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.brahmadeo.supertonic.tts.R
import com.brahmadeo.supertonic.tts.ui.components.SpeedSlider
import com.brahmadeo.supertonic.tts.utils.PlaybackSpeedUtils
import java.util.Locale
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaybackScreen(
    sentences: List<String>,
    currentIndex: Int,
    isPlaying: Boolean,
    isServiceActive: Boolean,
    isExporting: Boolean,
    exportCurrent: Int,
    exportTotal: Int,
    sleepTimerSecondsRemaining: Int,
    currentSpeed: Float,
    onSpeedChange: (Float) -> Unit,
    onBackClick: () -> Unit,
    onHomeClick: () -> Unit,
    onItemClick: (Int) -> Unit,
    onPlayPauseClick: () -> Unit,
    onStopClick: () -> Unit,
    onExportClick: () -> Unit,
    onCancelExportClick: () -> Unit,
    onSleepTimerClick: () -> Unit
) {
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    var showSpeedSheet by remember { mutableStateOf(false) }

    val isActive = isServiceActive || isPlaying
    val targetBottomPadding = if (isActive) 210.dp else 140.dp
    val bottomPadding by animateDpAsState(targetValue = targetBottomPadding, label = "playback_bottom_padding")

    // Auto-scroll to active sentence
    LaunchedEffect(currentIndex, isActive, sentences) {
        if (currentIndex in sentences.indices) {
            val layoutInfo = listState.layoutInfo
            val activeItem = layoutInfo.visibleItemsInfo.find { it.index == currentIndex }

            // The target, not the animated value: the card is obscuring this much once it has grown.
            val bottomPaddingPx = with(density) { targetBottomPadding.toPx() }
            val unobscuredEnd = layoutInfo.viewportEndOffset - bottomPaddingPx

            val isObscured = activeItem == null ||
                    activeItem.offset < layoutInfo.viewportStartOffset ||
                    (activeItem.offset + activeItem.size) > unobscuredEnd

            if (isObscured) {
                listState.animateScrollToItem(currentIndex)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Now Playing", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close"
                        )
                    }
                },
                actions = {
                    SpeedPill(speed = currentSpeed, compact = false, onClick = { showSpeedSheet = true })

                    IconButton(onClick = onHomeClick) {
                        Icon(imageVector = Icons.Default.Home, contentDescription = "Home")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                )
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    top = 16.dp,
                    start = 16.dp,
                    end = 16.dp,
                    bottom = bottomPadding
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(sentences) { index, sentence ->
                    SentenceItem(
                        text = sentence,
                        isActive = index == currentIndex,
                        onClick = { onItemClick(index) }
                    )
                }
            }

            // Enhanced Player Card
            ElevatedCard(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(16.dp)
                    .fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                elevation = CardDefaults.elevatedCardElevation(defaultElevation = 8.dp),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            ) {
                Column(
                    modifier = Modifier.padding(20.dp)
                ) {
                    if (isActive) {
                        ReadingProgress(
                            currentIndex = currentIndex,
                            total = sentences.size,
                            speed = currentSpeed,
                            onSpeedClick = { showSpeedSheet = true }
                        )
                        Spacer(modifier = Modifier.height(24.dp))
                    }

                    PlayerControls(
                        isPlaying = isPlaying,
                        isServiceActive = isServiceActive,
                        isExporting = isExporting,
                        sleepTimerSecondsRemaining = sleepTimerSecondsRemaining,
                        onStopClick = onStopClick,
                        onSleepTimerClick = onSleepTimerClick,
                        onPlayPauseClick = onPlayPauseClick,
                        onChaptersClick = onBackClick,
                        onExportClick = onExportClick
                    )
                }
            }

            if (isExporting) {
                ExportOverlay(current = exportCurrent, total = exportTotal, onCancel = onCancelExportClick)
            }

            if (showSpeedSheet) {
                SpeedSheet(speed = currentSpeed, onSpeedChange = onSpeedChange, onDismiss = { showSpeedSheet = false })
            }
        }
    }
}

/** Current speed, opens the speed sheet. [compact] is the smaller one in the player card. */
@Composable
private fun SpeedPill(speed: Float, compact: Boolean, onClick: () -> Unit) {
    val isHigh = PlaybackSpeedUtils.isHighSpeed(speed)
    val accent = if (isHigh) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Surface(
        shape = RoundedCornerShape(if (compact) 12.dp else 20.dp),
        color = if (isHigh) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
        border = if (compact) null else BorderStroke(1.dp, accent.copy(alpha = if (isHigh) 0.5f else 0.4f)),
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(end = if (compact) 0.dp else 4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = if (compact) 8.dp else 10.dp, vertical = if (compact) 2.dp else 6.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Speed,
                contentDescription = "Playback Speed",
                modifier = Modifier.size(if (compact) 13.dp else 16.dp),
                tint = accent
            )
            Spacer(modifier = Modifier.width(if (compact) 3.dp else 4.dp))
            Text(
                text = String.format(Locale.US, "%.2fx", speed),
                style = if (compact) MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp) else MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = accent
            )
        }
    }
}

@Composable
private fun ReadingProgress(currentIndex: Int, total: Int, speed: Float, onSpeedClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Progress",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SpeedPill(speed = speed, compact = true, onClick = onSpeedClick)
        Text(
            text = "${currentIndex + 1} / $total",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
    Spacer(modifier = Modifier.height(8.dp))
    LinearProgressIndicator(
        progress = { if (total > 0) (currentIndex + 1).toFloat() / total else 0f },
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun PlayerControls(
    isPlaying: Boolean,
    isServiceActive: Boolean,
    isExporting: Boolean,
    sleepTimerSecondsRemaining: Int,
    onStopClick: () -> Unit,
    onSleepTimerClick: () -> Unit,
    onPlayPauseClick: () -> Unit,
    onChaptersClick: () -> Unit,
    onExportClick: () -> Unit
) {
    val isActive = isServiceActive || isPlaying
    val primary = MaterialTheme.colorScheme.primary
    val neutral = MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlayerAction(
            icon = Icons.Default.Close,
            label = stringResource(R.string.stop_label),
            tint = neutral,
            labelColor = neutral.copy(alpha = 0.6f),
            enabled = isActive,
            onClick = onStopClick
        )

        val isTimerRunning = sleepTimerSecondsRemaining > 0 && isActive
        val timerLabel = stringResource(R.string.timer_label)
        PlayerAction(
            icon = Icons.Default.Snooze,
            label = if (isTimerRunning) {
                String.format(Locale.US, "%02d:%02d", sleepTimerSecondsRemaining / 60, sleepTimerSecondsRemaining % 60)
            } else {
                timerLabel
            },
            tint = if (isTimerRunning) primary else neutral,
            labelColor = if (isTimerRunning) primary else neutral.copy(alpha = 0.6f),
            enabled = isActive,
            onClick = onSleepTimerClick,
            bold = isTimerRunning,
            // While the timer runs the visible label is only the time left.
            iconDescription = timerLabel
        )

        FloatingActionButton(
            onClick = onPlayPauseClick,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shape = MaterialTheme.shapes.large,
            elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 0.dp),
            modifier = Modifier.size(56.dp)
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (isPlaying) "Pause" else "Play",
                modifier = Modifier.size(32.dp)
            )
        }

        PlayerAction(
            icon = Icons.AutoMirrored.Filled.MenuBook,
            label = stringResource(R.string.chapters_label),
            tint = primary,
            labelColor = primary.copy(alpha = 0.8f),
            enabled = true,
            onClick = onChaptersClick
        )

        PlayerAction(
            icon = Icons.Default.Save,
            label = stringResource(R.string.save_label),
            tint = primary,
            labelColor = primary.copy(alpha = 0.8f),
            enabled = !isExporting && (isServiceActive || !isPlaying),
            onClick = onExportClick
        )
    }
}

@Composable
private fun PlayerAction(
    icon: ImageVector,
    label: String,
    tint: Color,
    labelColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    bold: Boolean = false,
    iconDescription: String? = null
) {
    val disabled = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .height(56.dp)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = iconDescription,
            modifier = Modifier.size(24.dp),
            tint = if (enabled) tint else disabled
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            color = if (enabled) labelColor else disabled
        )
    }
}

@Composable
private fun ExportOverlay(current: Int, total: Int, onCancel: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize()
        ) {
            Card(
                modifier = Modifier
                    .width(300.dp)
                    .padding(16.dp),
                shape = MaterialTheme.shapes.extraLarge
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Saving Audio...",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    if (total > 0) {
                        val progress = current.toFloat() / total
                        Box(contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.size(80.dp),
                                strokeWidth = 6.dp
                            )
                            Text(
                                text = "${(progress * 100).toInt()}%",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "$current / $total chunks",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        CircularProgressIndicator(
                            modifier = Modifier.size(80.dp),
                            strokeWidth = 6.dp
                        )
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                    TextButton(
                        onClick = onCancel,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("Cancel")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpeedSheet(speed: Float, onSpeedChange: (Float) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Playback Speed",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = { onSpeedChange(PlaybackSpeedUtils.DEFAULT_PLAYBACK_SPEED) }) {
                    Text("Reset (1.10x)")
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Preset Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PlaybackSpeedUtils.SPEED_PRESETS.forEach { preset ->
                    val isSelected = abs(speed - preset) < 0.02f
                    val isPresetHigh = PlaybackSpeedUtils.isHighSpeed(preset)
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSpeedChange(preset) },
                        label = {
                            Text(
                                text = String.format(Locale.US, "%.2fx", preset),
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = if (isPresetHigh) MaterialTheme.colorScheme.errorContainer else Color(0xFFE8F5E9),
                            selectedLabelColor = if (isPresetHigh) MaterialTheme.colorScheme.error else Color(0xFF2E7D32)
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            SpeedSlider(speed = speed, onSpeedChange = onSpeedChange)

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Done")
            }
        }
    }
}

@Composable
private fun SentenceItem(
    text: String,
    isActive: Boolean,
    onClick: () -> Unit
) {
    // The parser writes the "Footnote:" prefix into the sentence itself.
    val isFootnote = text.startsWith("Footnote:", ignoreCase = true)
    val containerColor by animateColorAsState(
        when {
            isActive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
            isFootnote -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
            else -> MaterialTheme.colorScheme.surface
        }
    )
    val contentColor by animateColorAsState(
        when {
            isActive -> MaterialTheme.colorScheme.onPrimaryContainer
            isFootnote -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> MaterialTheme.colorScheme.onSurface
        }
    )

    Card(
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor
        ),
        border = when {
            isActive -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
            isFootnote -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        },
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isActive) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .height(24.dp)
                        .background(MaterialTheme.colorScheme.primary, MaterialTheme.shapes.extraSmall)
                )
                Spacer(modifier = Modifier.width(12.dp))
            }
            Text(
                text = text,
                style = when {
                    isActive -> MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold)
                    isFootnote -> MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic)
                    else -> MaterialTheme.typography.bodyLarge
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}
