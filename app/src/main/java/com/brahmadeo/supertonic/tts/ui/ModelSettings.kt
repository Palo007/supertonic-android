package com.brahmadeo.supertonic.tts.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.brahmadeo.supertonic.tts.R
import com.brahmadeo.supertonic.tts.viewmodel.MainViewModel
import com.brahmadeo.supertonic.tts.viewmodel.ModelQuestion

private const val BYTES_PER_MB = 1024L * 1024L

private class ModelInfo(val version: String, val name: Int, val description: Int, val downloadMb: Int)

private val MODELS = listOf(
    ModelInfo("v3", R.string.model_v3_name, R.string.model_v3_desc, 200),
    ModelInfo("v1", R.string.model_v1_name, R.string.model_v1_desc, 250)
)

/** Which model reads, and the download and removal of each. */
@Composable
fun ModelSettingsSection(vm: MainViewModel) {
    DropdownSelector(
        stringResource(R.string.model_engine_label),
        // v1 is offered once it is on the phone; its card below downloads it
        listOfNotNull("default", "v3", "v1".takeIf { it in vm.readyVersions || it == vm.engine }),
        vm.engine,
        { stringResource(engineLabel(it)) },
        vm::chooseEngine
    )
    Text(
        stringResource(R.string.model_engine_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    MODELS.forEach { ModelCard(vm, it) }
}

@Composable
private fun ModelCard(vm: MainViewModel, model: ModelInfo) {
    val isReady = model.version in vm.readyVersions
    val status = if (isReady) {
        val megabytes = ((vm.modelSizes[model.version] ?: 0) / BYTES_PER_MB).toInt()
        val inUse = model.version == vm.modelVersion
        stringResource(if (inUse) R.string.model_in_use else R.string.model_downloaded, megabytes)
    } else {
        stringResource(R.string.model_not_downloaded, model.downloadMb)
    }
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.large
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(model.name), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(model.description), style = MaterialTheme.typography.bodyMedium)
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!isReady) {
                Button(onClick = { vm.downloadModel(model.version) }) { Text(stringResource(R.string.model_download)) }
                if ((vm.modelSizes[model.version] ?: 0) > 0) {
                    TextButton(onClick = { vm.deleteModel(model.version) }) {
                        Text(stringResource(R.string.model_remove_partial), color = MaterialTheme.colorScheme.error)
                    }
                }
                return@Column
            }
            if (model.version == "v3" && vm.isV3Outdated) {
                Button(onClick = { vm.downloadModel(model.version) }) { Text(stringResource(R.string.model_update)) }
            }
            if (vm.canDeleteModel) {
                TextButton(onClick = { vm.modelQuestion = ModelQuestion.Delete(model.version) }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            } else if (vm.readyVersions.size == 1) {
                Text(
                    stringResource(R.string.model_last_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
