package com.brahmadeo.supertonic.tts.utils

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.min

/** The pages of a PDF as pictures. Reads the file at once and throws if it is damaged or locked. */
class PdfPages(file: File) {

    private val renderer = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).let { descriptor ->
        try {
            PdfRenderer(descriptor) // closes the descriptor with itself
        } catch (e: Exception) {
            descriptor.close()
            throw e
        }
    }

    /** PdfRenderer can have only one page open, and must not be closed meanwhile. */
    private val lock = Mutex()

    val count = renderer.pageCount

    /** The page, as large as it fits into [maxWidth] x [maxHeight] pixels. */
    suspend fun render(index: Int, maxWidth: Int, maxHeight: Int): Result<Bitmap> = withContext(Dispatchers.IO) {
        lock.withLock {
            runCatching {
                renderer.openPage(index).use { page ->
                    val scale = min(maxWidth.toFloat() / page.width, maxHeight.toFloat() / page.height)
                    val bitmap = createBitmap(
                        (page.width * scale).toInt().coerceAtLeast(1),
                        (page.height * scale).toInt().coerceAtLeast(1)
                    )
                    bitmap.eraseColor(Color.WHITE) // the renderer draws only the print, not the paper
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                }
            }
        }
    }

    suspend fun close() = lock.withLock { renderer.close() }
}
