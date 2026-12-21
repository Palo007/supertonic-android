package com.brahmadeo.supertonic.tts.summary

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.brahmadeo.supertonic.tts.R

enum class SharePhase { CHOOSE, WORKING, DONE }

/** What the sheet shows. [summary] non-null means a summary exists. */
data class ShareUiState(
    val phase: SharePhase = SharePhase.CHOOSE,
    val title: String = "",
    val summary: String? = null,
    val error: String? = null,
    val reading: Boolean = false,
    val defaultStyle: SummaryStyle = SummaryStyle.MEDIUM,
)

fun failureMessage(ctx: Context, e: SummaryException): String {
    val base = failureBase(ctx, e)
    val detail = e.message?.takeIf { it.isNotBlank() && it != e.failure.name }
    return if (e.failure == SummaryFailure.UNKNOWN && detail != null) "$base: $detail" else base
}

private fun failureBase(ctx: Context, e: SummaryException): String = ctx.getString(
    when (e.failure) {
        SummaryFailure.NO_API_KEY -> R.string.summary_err_no_api_key
        SummaryFailure.BAD_API_KEY -> R.string.summary_err_bad_api_key
        SummaryFailure.QUOTA -> R.string.summary_err_quota
        SummaryFailure.NETWORK -> R.string.summary_err_network
        SummaryFailure.TIMEOUT -> R.string.summary_err_timeout
        SummaryFailure.NO_SUBTITLES -> R.string.summary_err_no_subtitles
        SummaryFailure.VIDEO_UNAVAILABLE -> R.string.summary_err_video_unavailable
        SummaryFailure.NO_TEXT -> R.string.summary_err_no_text
        SummaryFailure.BLOCKED -> R.string.summary_err_blocked
        SummaryFailure.EMPTY_RESPONSE -> R.string.summary_err_empty
        SummaryFailure.UNKNOWN -> R.string.summary_err_unknown
    }
)

/** Small pill at the bottom of the screen for instant mode. */
@Composable
fun InstantPill(onCancel: () -> Unit, reading: Boolean = false) {
    Box(Modifier.fillMaxSize().navigationBarsPadding().padding(16.dp), contentAlignment = Alignment.BottomCenter) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 6.dp,
        ) {
            Row(
                Modifier.padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(
                    Modifier.size(20.dp), strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.inversePrimary,
                )
                Text(stringResource(if (reading) R.string.summary_reading else R.string.summary_summarizing), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.summary_cancel), color = MaterialTheme.colorScheme.inversePrimary)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SummarySheet(
    state: ShareUiState,
    onStyle: (SummaryStyle) -> Unit,
    onReadFull: () -> Unit,
    onOpen: () -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.title.isNotBlank()) {
                Text(state.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            state.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }

            when {
                state.phase == SharePhase.WORKING -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.summary_working), Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.summary_cancel)) }
                }

                state.summary != null -> {
                    val maxH = (LocalConfiguration.current.screenHeightDp * 0.6f).dp
                    Column(Modifier.heightIn(max = maxH).verticalScroll(rememberScrollState())) {
                        Text(state.summary, style = MaterialTheme.typography.bodyLarge)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.reading) {
                            FilledTonalButton(onClick = onStop) { Text(stringResource(R.string.summary_stop)) }
                        }
                        OutlinedButton(onClick = onOpen) { Text(stringResource(R.string.summary_open_in_app)) }
                        TextButton(onClick = onClose) { Text(stringResource(R.string.summary_close)) }
                    }
                }

                else -> {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SummaryStyle.entries.forEach { s ->
                            if (s == state.defaultStyle) {
                                Button(onClick = { onStyle(s) }) { Text(stringResource(s.labelRes)) }
                            } else {
                                FilledTonalButton(onClick = { onStyle(s) }) { Text(stringResource(s.labelRes)) }
                            }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onReadFull) { Text(stringResource(R.string.summary_read_full)) }
                        OutlinedButton(onClick = onOpen) { Text(stringResource(R.string.summary_open_in_app)) }
                    }
                }
            }
        }
    }
}
