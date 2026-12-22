package com.brahmadeo.supertonic.tts.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.brahmadeo.supertonic.tts.R
import com.brahmadeo.supertonic.tts.utils.PlaybackSpeedUtils
import java.util.Locale

/** The playback speed card: green up to the high-speed threshold, error colours above it. */
@Composable
fun SpeedSlider(
    speed: Float,
    onSpeedChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onSpeedChangeFinished: (() -> Unit)? = null
) {
    val isHighSpeed = PlaybackSpeedUtils.isHighSpeed(speed)
    val isDark = isSystemInDarkTheme()
    val error = MaterialTheme.colorScheme.error
    val errorContainer = MaterialTheme.colorScheme.errorContainer

    val containerBg by animateColorAsState(
        when {
            isHighSpeed -> errorContainer.copy(alpha = if (isDark) 0.35f else 0.45f)
            isDark -> Color(0xFF1B3B22).copy(alpha = 0.45f)
            else -> Color(0xFFE8F5E9).copy(alpha = 0.85f)
        },
        label = "speed_bg"
    )
    val borderColor by animateColorAsState(
        when {
            isHighSpeed -> error.copy(alpha = 0.4f)
            isDark -> Color(0xFF81C784).copy(alpha = 0.4f)
            else -> Color(0xFF4CAF50).copy(alpha = 0.5f)
        },
        label = "speed_border"
    )
    val accentColor by animateColorAsState(
        when {
            isHighSpeed -> error
            isDark -> Color(0xFF81C784)
            else -> Color(0xFF2E7D32)
        },
        label = "speed_accent"
    )
    val inactiveTrackColor by animateColorAsState(
        when {
            isHighSpeed -> error.copy(alpha = 0.24f)
            isDark -> Color(0xFF2E7D32).copy(alpha = 0.3f)
            else -> Color(0xFFA5D6A7).copy(alpha = 0.6f)
        },
        label = "speed_inactive_track"
    )

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = containerBg,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(18.dp), tint = accentColor)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.speed_label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = accentColor.copy(alpha = 0.15f),
                        modifier = Modifier.padding(end = 6.dp)
                    ) {
                        Text(
                            text = if (isHighSpeed) "Fast (DSP)" else "Natural",
                            style = MaterialTheme.typography.labelSmall,
                            color = accentColor,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = String.format(Locale.US, "%.2fx", speed),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = accentColor
                    )
                }
            }
            Slider(
                value = speed,
                onValueChange = onSpeedChange,
                onValueChangeFinished = onSpeedChangeFinished,
                valueRange = PlaybackSpeedUtils.SLIDER_MIN_SPEED..PlaybackSpeedUtils.SLIDER_MAX_SPEED,
                steps = PlaybackSpeedUtils.SLIDER_STEPS,
                colors = SliderDefaults.colors(
                    thumbColor = accentColor,
                    activeTrackColor = accentColor,
                    inactiveTrackColor = inactiveTrackColor,
                    activeTickColor = Color.Transparent,
                    inactiveTickColor = Color.Transparent
                )
            )
        }
    }
}
