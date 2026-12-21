package com.brahmadeo.supertonic.tts.a11y

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.WindowManager
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Fallback for apps that draw text without exposing it to accessibility (X/Twitter posts):
 * takes a screenshot through the accessibility service and recognises text on-device (ML Kit,
 * bundled model). The bitmap is never saved or sent anywhere. Call from a worker thread only.
 */
object ScreenOcr {
    private const val TAG = "ScreenOcr"
    private const val SHOT_TIMEOUT_MS = 3_000L
    private const val RATE_LIMIT_RETRY_MS = 1_100L

    @Volatile private var recognizer: TextRecognizer? = null

    private fun recognizer(): TextRecognizer =
        recognizer ?: synchronized(this) {
            recognizer ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also { recognizer = it }
        }

    /** Recognised lines in screen pixels, one paragraph id per ML Kit block. Empty on any failure. */
    fun recognize(service: AccessibilityService): List<TextBlock> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        var bmp: Bitmap? = null
        try {
            bmp = screenshot(service) ?: return emptyList()
            val text = Tasks.await(recognizer().process(InputImage.fromBitmap(bmp, 0)), 15, TimeUnit.SECONDS)

            val (sw, sh) = screenSize(service)
            val fx = if (sw > 0) sw.toFloat() / bmp.width else 1f
            val fy = if (sh > 0) sh.toFloat() / bmp.height else 1f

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
            val ordered = try { ScreenTextLayout.order(out) } catch (_: Throwable) { out }
            Log.i(TAG, "ocr blocks=${ordered.size} bitmap=${bmp.width}x${bmp.height}")
            return ordered
        } catch (t: Throwable) {
            Log.w(TAG, "ocr failed", t)
            return emptyList()
        } finally {
            try { bmp?.recycle() } catch (_: Throwable) {}
        }
    }

    private fun screenSize(service: AccessibilityService): Pair<Int, Int> = try {
        val wm = service.getSystemService(WindowManager::class.java)
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(m)
        m.widthPixels to m.heightPixels
    } catch (_: Throwable) { 0 to 0 }

    /** Software ARGB_8888 copy of the screen, or null. Retries once if rate limited. */
    private fun screenshot(service: AccessibilityService): Bitmap? {
        if (Build.VERSION.SDK_INT < 30) return null
        for (attempt in 0 until 2) {
            val latch = CountDownLatch(1)
            var result: Bitmap? = null
            var error = -1
            val direct = Executor { it.run() }
            val abandoned = AtomicBoolean(false)
            service.takeScreenshot(Display.DEFAULT_DISPLAY, direct, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(shot: AccessibilityService.ScreenshotResult) {
                    val buf = shot.hardwareBuffer
                    try {
                        if (abandoned.get()) return // late arrival: just release the buffer below
                        val bmp = Bitmap.wrapHardwareBuffer(buf, shot.colorSpace)?.let { hw ->
                            val c = hw.copy(Bitmap.Config.ARGB_8888, false)
                            hw.recycle()
                            c
                        }
                        if (abandoned.get()) {
                            try { bmp?.recycle() } catch (_: Throwable) {}
                        } else {
                            result = bmp
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "screenshot decode failed", t)
                    } finally {
                        try { buf.close() } catch (_: Throwable) {}
                        latch.countDown()
                    }
                }

                override fun onFailure(errorCode: Int) {
                    error = errorCode
                    latch.countDown()
                }
            })
            if (!latch.await(SHOT_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                abandoned.set(true)
                Log.w(TAG, "screenshot timeout")
                // Callback may have run between await and set: free what it stored.
                try { result?.recycle() } catch (_: Throwable) {}
                return null
            }
            result?.let { return it }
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
