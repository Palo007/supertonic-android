package com.brahmadeo.supertonic.tts.ui

import android.os.Environment
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import androidx.compose.ui.res.stringResource
import com.brahmadeo.supertonic.tts.R
import com.brahmadeo.supertonic.tts.ui.components.EmptyState
import com.brahmadeo.supertonic.tts.ui.components.SwipeToDeleteContainer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The time is read once: asking the file system on every recomposition is slow. */
data class SavedAudio(val file: File, val modified: Long)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SavedAudioScreen(
    onBackClick: () -> Unit,
    onPlayAudio: (File) -> Unit,
    onShareAudio: (List<File>) -> Unit
) {
    var files by remember { mutableStateOf(emptyList<SavedAudio>()) }
    var filesToDelete by remember { mutableStateOf<List<File>>(emptyList()) }

    val context = LocalContext.current

    // Selection State
    var isSelectionMode by remember { mutableStateOf(false) }
    val selectedFiles = remember { mutableStateListOf<File>() }
    val coroutineScope = rememberCoroutineScope()

    suspend fun loadFiles() {
        val loaded = withContext(Dispatchers.IO) {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: File(context.filesDir, "Music")
            dir.listFiles { _, name -> name.endsWith(".wav") }.orEmpty()
                .map { SavedAudio(it, it.lastModified()) }
                .sortedByDescending { it.modified }
        }
        selectedFiles.clear()
        isSelectionMode = false
        files = loaded
    }

    LaunchedEffect(Unit) {
        loadFiles()
    }

    if (filesToDelete.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { filesToDelete = emptyList() },
            title = { Text(stringResource(R.string.delete_audio_title)) },
            text = {
                Text(
                    if (filesToDelete.size == 1) {
                        stringResource(R.string.delete_audio_confirm_single, filesToDelete[0].name)
                    } else {
                        stringResource(R.string.delete_audio_confirm_multiple, filesToDelete.size)
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targets = filesToDelete
                        coroutineScope.launch {
                            withContext(Dispatchers.IO) { targets.forEach { it.delete() } }
                            loadFiles()
                            filesToDelete = emptyList()
                        }
                    }
                ) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { filesToDelete = emptyList() }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    Scaffold(
        topBar = {
            if (isSelectionMode) {
                TopAppBar(
                    title = { Text(stringResource(R.string.selected_count, selectedFiles.size)) },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                selectedFiles.clear()
                                isSelectionMode = false
                            }
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel selection")
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                val selectAll = selectedFiles.size < files.size
                                selectedFiles.clear()
                                if (selectAll) selectedFiles.addAll(files.map { it.file })
                            }
                        ) {
                            Icon(Icons.Default.SelectAll, contentDescription = "Select all")
                        }
                        IconButton(
                            enabled = selectedFiles.isNotEmpty(),
                            onClick = {
                                onShareAudio(selectedFiles.toList())
                            }
                        ) {
                            Icon(Icons.Default.Share, contentDescription = "Share selected")
                        }
                        IconButton(
                            enabled = selectedFiles.isNotEmpty(),
                            onClick = {
                                filesToDelete = selectedFiles.toList()
                            }
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete selected")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        navigationIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        actionIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                )
            } else {
                TopAppBar(
                    title = { Text(stringResource(R.string.saved_audio_title)) },
                    navigationIcon = {
                        IconButton(onClick = onBackClick) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                    )
                )
            }
        }
    ) { paddingValues ->
        Box(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            if (files.isEmpty()) {
                EmptyState(
                    Icons.Default.AudioFile,
                    "No saved audio",
                    "Synthesized audio files you save will appear here"
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(files, key = { it.file.path }) { audio ->
                        val file = audio.file
                        val isSelected = selectedFiles.contains(file)
                        SwipeToDeleteContainer(
                            enabled = !isSelectionMode,
                            onDelete = { filesToDelete = listOf(file) }
                        ) {
                            SavedAudioItem(
                                audio = audio,
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                onShare = { onShareAudio(listOf(file)) },
                                onItemClick = {
                                    if (isSelectionMode) {
                                        if (isSelected) {
                                            selectedFiles.remove(file)
                                            if (selectedFiles.isEmpty()) {
                                                isSelectionMode = false
                                            }
                                        } else {
                                            selectedFiles.add(file)
                                        }
                                    } else {
                                        onPlayAudio(file)
                                    }
                                },
                                onItemLongClick = {
                                    if (!isSelectionMode) {
                                        isSelectionMode = true
                                        selectedFiles.add(file)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SavedAudioItem(
    audio: SavedAudio,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onShare: () -> Unit,
    onItemClick: () -> Unit,
    onItemLongClick: () -> Unit
) {
    val dateString = remember(audio.modified) {
        SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault()).format(Date(audio.modified))
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onItemClick,
                onLongClick = onItemLongClick
            )
    ) {
        Row(
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSelectionMode) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onItemClick() },
                    modifier = Modifier.padding(end = 8.dp)
                )
            } else {
                Icon(
                    Icons.Default.AudioFile,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp)
                )
                Spacer(modifier = Modifier.width(16.dp))
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = audio.file.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = dateString,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (!isSelectionMode) {
                IconButton(onClick = onShare) {
                    Icon(
                        Icons.Default.Share,
                        contentDescription = "Share",
                        tint = MaterialTheme.colorScheme.outline
                    )
                }
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = null, // tapping the row plays
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
