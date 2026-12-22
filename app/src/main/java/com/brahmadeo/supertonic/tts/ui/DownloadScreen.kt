package com.brahmadeo.supertonic.tts.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.brahmadeo.supertonic.tts.R
import com.brahmadeo.supertonic.tts.viewmodel.DownloadState

private const val BYTES_PER_MB = 1024.0 * 1024.0

/** [onClose] stops the download or leaves a failed one; null if the app has no other model to go back to. */
@Composable
fun DownloadScreen(state: DownloadState, onRetry: () -> Unit, onClose: (() -> Unit)?) {
    BackHandler(enabled = onClose != null) { onClose?.invoke() }
    val error = state.error
    val message = stringResource(if (state.version == "v1") R.string.download_message_v1 else R.string.download_message_v3)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = if (error != null) stringResource(R.string.download_failed) else stringResource(R.string.downloading_models),
                style = MaterialTheme.typography.headlineMedium,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = error ?: message,
                style = MaterialTheme.typography.bodyMedium,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            
            if (error == null) {
                Spacer(modifier = Modifier.height(32.dp))
                LinearProgressIndicator(
                    progress = { state.progress },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = state.status,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val done = state.doneBytes / BYTES_PER_MB
                val mbText = when {
                    state.totalBytes > 0 -> "%.1f / %.1f MB".format(done, state.totalBytes / BYTES_PER_MB)
                    state.doneBytes > 0 -> "%.1f MB".format(done)
                    else -> ""
                }
                if (mbText.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = mbText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Spacer(modifier = Modifier.height(32.dp))
                Button(onClick = onRetry) {
                    Text(stringResource(R.string.retry_download))
                }
            }
            if (onClose != null) {
                Spacer(modifier = Modifier.height(16.dp))
                TextButton(onClick = onClose) {
                    Text(stringResource(if (error == null) R.string.cancel else R.string.close_button))
                }
            }
        }
    }
}
