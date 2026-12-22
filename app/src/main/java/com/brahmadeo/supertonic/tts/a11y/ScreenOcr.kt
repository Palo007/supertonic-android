package com.brahmadeo.supertonic.tts.a11y

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.WindowManager
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * Fallback for apps that draw text without exposing it to accessibility (X/Twitter posts):
 * takes a screenshot through the accessibility service and recognises text on-device (ML Kit,
 * bundled model). The bitmap is never saved or sent anywhere. Call from a worker thread only.
 */
object ScreenOcr {
    private const val TAG = "ScreenOcr"
    private const val SHOT_TIMEOUT_MS = 3_000L
    private const val RATE_LIMIT_RETRY_MS = 1_100L

    /** Recognised lines in screen pixels, one paragraph id per ML Kit block. Empty on any failure. */
    fun recognize(service: AccessibilityService): List<TextBlock> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        var bmp: Bitmap? = null
        try {
            bmp = screenshot(service) ?: return emptyList()
            val image = InputImage.fromBitmap(bmp, 0)
            // Closed after every use: the model sits in native memory and OCR is rare.
            val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).use {
                Tasks.await(it.process(image), 15, TimeUnit.SECONDS)
            }

            val screen = service.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            val fx = screen.width().toFloat() / bmp.width
            val fy = screen.height().toFloat() / bmp.height

            val out = ArrayList<TextBlock>()
            text.textBlocks.forEachIndexed { bi, block ->
                for (line in block.lines) {
                    val r = line.boundingBox ?: continue
                    if (line.text.isBlank()) continue
                    out.add(
                        TextBlock(
                            line.text,
                            Box((r.left * fx).toInt(), (r.top * fy).toInt(), (r.right * fx).toInt(), (r.bottom * fy).toInt()),
                            bi + 1,
                        )
                    )
                }
            }
            val ordered = ScreenTextLayout.order(out)
            Log.i(TAG, "ocr blocks=${ordered.size} bitmap=${bmp.width}x${bmp.height}")
            return ordered
        } catch (t: Throwable) {
            Log.w(TAG, "ocr failed", t)
            return emptyList()
        } finally {
            bmp?.recycle()
        }
    }

    /** Software ARGB_8888 copy of the screen, or null. Retries once if rate limited. */
    private fun screenshot(service: AccessibilityService): Bitmap? {
        if (Build.VERSION.SDK_INT < 30) return null
        for (attempt in 0 until 2) {
            val shot = CompletableFuture<Bitmap?>()
            var error = -1
            val direct = Executor { it.run() }
            service.takeScreenshot(Display.DEFAULT_DISPLAY, direct, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    val buf = result.hardwareBuffer
                    var bmp: Bitmap? = null
                    try {
                        bmp = Bitmap.wrapHardwareBuffer(buf, result.colorSpace)?.let { hw ->
                            val c = hw.copy(Bitmap.Config.ARGB_8888, false)
                            hw.recycle()
                            c
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "screenshot decode failed", t)
                    } finally {
                        try { buf.close() } catch (_: Throwable) {}
                        // false: the caller gave up already, nobody else will free the copy.
                        if (!shot.complete(bmp)) bmp?.recycle()
                    }
                }

                override fun onFailure(errorCode: Int) {
                    error = errorCode
                    shot.complete(null)
                }
            })
            val bitmap = try {
                shot.get(SHOT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (e: Exception) { // timeout or interrupt
                Log.w(TAG, "screenshot timeout", e)
                // The callback may have completed it just now: free what it stored.
                if (!shot.complete(null)) shot.get()?.recycle()
                return null
            }
            if (bitmap != null) return bitmap
            Log.w(TAG, "screenshot failed code=$error")
            if (error == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && attempt == 0) {
                try { Thread.sleep(RATE_LIMIT_RETRY_MS) } catch (_: InterruptedException) { return null }
                continue
            }
            return null
        }
        return null
    }
}
