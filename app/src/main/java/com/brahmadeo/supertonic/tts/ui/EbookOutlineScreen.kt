package com.brahmadeo.supertonic.tts.ui

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.edit
import com.brahmadeo.supertonic.tts.utils.PdfPages
import com.brahmadeo.supertonic.tts.utils.flattenToc
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Publication
import java.util.Locale

/** An open book. A PDF is shown by its [pages], any other book by its [chapters]. */
class OutlineBook(val publication: Publication, val pages: PdfPages?, val title: String) {
    /** With the depth in the table of contents. */
    val chapters: List<Pair<Link, Int>> = publication.tableOfContents.ifEmpty { publication.readingOrder }.flattenToc()

    /** By href, like the other two. */
    val wordCounts = mutableStateMapOf<String, Int>()
    var countingHref by mutableStateOf<String?>(null)
    var lastReadHref by mutableStateOf<String?>(null)
}

/** [book] is null while it is being opened. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EbookOutlineScreen(
    book: OutlineBook?,
    isExtracting: Boolean,
    onBack: () -> Unit,
    onChapterClick: (Publication, Link) -> Unit,
    onLoadPages: (Publication, List<Int>) -> Unit
) {
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(book?.title ?: "Ebook Details") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                )
                if (book != null) ReadingOptions(withFootnotes = book.pages == null)
            }
        }
    ) { paddingValues ->
        Box(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            if (book == null) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            } else if (book.pages != null) {
                PageGrid(book.pages, onLoadPages = { onLoadPages(book.publication, it) })
            } else {
                ChapterList(book, onChapterClick = { onChapterClick(book.publication, it) })
            }

            if (isExtracting) {
                // A Surface also keeps touches away from what is behind it.
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator()
                        Text("Extracting text...", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadingOptions(withFootnotes: Boolean) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("SupertonicPrefs", Context.MODE_PRIVATE) }

    Row(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        PrefSwitch("Direct Play", prefs, "pref_direct_playback", default = true, Modifier.weight(1f))
        PrefSwitch("Auto-Play Next", prefs, "pref_auto_play_next", default = false, Modifier.weight(1f))
    }
    if (withFootnotes) {
        HorizontalDivider()
        FootnoteOption(prefs)
    }
    HorizontalDivider()
}

@Composable
private fun PrefSwitch(text: String, prefs: SharedPreferences, key: String, default: Boolean, modifier: Modifier) {
    var isOn by remember { mutableStateOf(prefs.getBoolean(key, default)) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(
            checked = isOn,
            onCheckedChange = {
                isOn = it
                prefs.edit { putBoolean(key, it) }
            }
        )
    }
}

@Composable
private fun FootnoteOption(prefs: SharedPreferences) {
    var mode by remember { mutableStateOf(prefs.getString("pref_footnote_mode", null) ?: "filter_citations") }
    val (label, explanation, next) = when (mode) {
        "all" -> Triple("Read All", "Read all notes aloud", "off")
        "filter_citations" -> Triple("Skip Citations", "Skip citations, read explanatory prose", "all")
        else -> Triple("Off", "Don't read notes aloud", "filter_citations")
    }
    Row(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text("Footnotes", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(explanation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FilterChip(
            selected = mode != "off",
            onClick = {
                mode = next
                prefs.edit { putString("pref_footnote_mode", next) }
            },
            label = { Text(label) }
        )
    }
}

@Composable
private fun ChapterList(book: OutlineBook, onChapterClick: (Link) -> Unit) {
    val lastReadIndex = remember(book, book.lastReadHref) {
        book.chapters.indexOfFirst { (link, _) -> link.href.toString() == book.lastReadHref }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(lastReadIndex) {
        if (lastReadIndex != -1) listState.scrollToItem(lastReadIndex)
    }

    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        itemsIndexed(book.chapters) { index, (link, level) ->
            val href = link.href.toString()
            val wordCount = book.wordCounts[href]
            ListItem(
                headlineContent = {
                    Text(
                        text = link.title ?: href,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = (level * 16).dp)
                    )
                },
                trailingContent = {
                    if (wordCount != null) {
                        Text(
                            text = String.format(Locale.US, "%,d words", wordCount),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (book.countingHref == href) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                },
                modifier = Modifier
                    .alpha(if (index <= lastReadIndex) 0.5f else 1f)
                    .clickable { onChapterClick(link) }
            )
        }
    }
}

@Composable
private fun PageGrid(pages: PdfPages, onLoadPages: (List<Int>) -> Unit) {
    val selected = remember { mutableStateListOf<Int>() }
    var isSelecting by remember { mutableStateOf(false) }
    var previewIndex by remember { mutableStateOf<Int?>(null) }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, bottom = if (selected.isEmpty()) 16.dp else 80.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            items(pages.count) { index ->
                PageThumbnail(
                    pages = pages,
                    index = index,
                    isSelected = index in selected,
                    isSelecting = isSelecting,
                    onClick = {
                        if (!isSelecting) previewIndex = index
                        else if (!selected.remove(index)) selected.add(index)
                    },
                    onLongClick = {
                        isSelecting = !isSelecting
                        selected.clear()
                        if (isSelecting) selected.add(index)
                    }
                )
            }
        }

        if (selected.isNotEmpty()) {
            Button(
                onClick = {
                    onLoadPages(selected.toList())
                    selected.clear()
                    isSelecting = false
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp)
                    .fillMaxWidth(0.8f)
            ) {
                Text("Load ${selected.size} Page(s)")
            }
        }
    }

    previewIndex?.let { index ->
        PagePreviewDialog(
            pages = pages,
            index = index,
            onDismiss = { previewIndex = null },
            onLoadPage = {
                previewIndex = null
                onLoadPages(listOf(index))
            }
        )
    }
}

@Composable
private fun PageThumbnail(
    pages: PdfPages,
    index: Int,
    isSelected: Boolean,
    isSelecting: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val picture by produceState<Result<Bitmap>?>(null, pages, index) { value = pages.render(index, 300, 400) }
    val colors = MaterialTheme.colorScheme

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Box(
            modifier = Modifier
                .aspectRatio(0.75f)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceVariant)
                .border(
                    width = if (isSelected || isSelecting) 3.dp else 1.dp,
                    color = when {
                        isSelected -> colors.primary
                        isSelecting -> colors.secondary
                        else -> colors.outline
                    },
                    shape = RoundedCornerShape(8.dp)
                )
        ) {
            if (picture == null) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp).align(Alignment.Center), strokeWidth = 2.dp)
            }
            picture?.getOrNull()?.let {
                Image(it.asImageBitmap(), contentDescription = "Page ${index + 1}", modifier = Modifier.fillMaxSize())
            }

            if (isSelected) {
                Box(modifier = Modifier.fillMaxSize().background(colors.primary.copy(alpha = 0.2f)))
            }
            if (isSelected || isSelecting) {
                Icon(
                    imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.Check,
                    contentDescription = null,
                    tint = if (isSelected) colors.primary else colors.secondary,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)
                )
            }
        }
        Text(
            text = "${index + 1}",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@Composable
private fun PagePreviewDialog(pages: PdfPages, index: Int, onDismiss: () -> Unit, onLoadPage: () -> Unit) {
    val window = LocalWindowInfo.current.containerSize
    val maxHeight = with(LocalDensity.current) { window.height.toDp() } * 0.6f
    val picture by produceState<Result<Bitmap>?>(null, pages, index) { value = pages.render(index, window.width, window.height) }

    Dialog(onDismissRequest = onDismiss) {
        Card(shape = RoundedCornerShape(8.dp)) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Page ${index + 1} Preview", style = MaterialTheme.typography.headlineSmall)

                val bitmap = picture?.getOrNull()
                if (picture == null) {
                    CircularProgressIndicator(modifier = Modifier.size(48.dp))
                } else if (bitmap != null) {
                    Image(
                        bitmap.asImageBitmap(),
                        contentDescription = "Page ${index + 1}",
                        modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight)
                    )
                } else {
                    Text("Error loading preview", color = MaterialTheme.colorScheme.error)
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(onClick = onLoadPage) { Text("Load Page") }
                }
            }
        }
    }
}
