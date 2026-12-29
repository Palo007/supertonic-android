package com.brahmadeo.supertonic.tts.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Collects a text to its end, also the part below the screen. Web pages list all their text at once;
 * other apps list only what is shown, so their container is scrolled with a slow drag.
 * A touch by the user cancels the drag: then the text found so far is read.
 */
class LongTextReader(private val service: AccessibilityService) {

    sealed interface Start {
        data class Tap(val x: Int, val y: Int) : Start
        data class Selection(val text: String) : Start
    }

    @Volatile private var cancelled = false
    val isCancelled get() = cancelled
    private val main = Handler(Looper.getMainLooper())

    /** Before each [read], on the thread that also calls [cancel]. */
    fun reset() { cancelled = false }

    /** Ends [read] early; its result is not wanted any more. */
    fun cancel() { cancelled = true }

    /**
     * Blocking; not for the main thread. Null when the start or enough text was not found.
     * With [section] it reads only to the end of the section.
     */
    fun read(start: Start, section: Boolean = false): String? {
        for (attempt in 0 until ATTEMPTS) {
            // A browser builds its tree only after the first request.
            if (attempt > 0) SystemClock.sleep(RETRY_MS)
            if (cancelled) return null
            for ((root, window) in windows()) {
                if (start is Start.Tap && !window.contains(start.x, start.y)) continue
                val pieces = LongText.flatten(copy(root))
                val found = when (start) {
                    is Start.Tap -> LongText.startAt(pieces, start.x, start.y).takeIf { it >= 0 }?.let { it to 0 }
                    is Start.Selection -> LongText.findSelection(pieces, start.text)
                }
                // A section can be short; a text right under the finger is not hidden by its app.
                val hit = section && start is Start.Tap && found != null && pieces[found.first].box.contains(start.x, start.y)
                if (found != null && (hit || pieces.sumOf { it.text.length } >= MIN_TREE_CHARS)) {
                    return readFrom(pieces, found.first, found.second, window, section).ifBlank { null }
                }
                // The tapped window is the top one; those below it are covered.
                if (start is Start.Tap) break
            }
        }
        return null
    }

    private fun readFrom(all: List<Piece>, start: Int, offset: Int, window: Box, section: Boolean): String {
        val container = LongText.containerOf(all[start], window.height)
        val node = container?.ref as? AccessibilityNodeInfo
        var read = listOf(all[start]) +
            all.drop(start + 1).filter { if (container != null) container in it.scrollers else it.visible }
        val pageWidth = container?.box?.width ?: window.width
        fun cut(pieces: List<Piece>) = if (section) LongText.section(pieces, pageWidth) else LongText.cut(pieces)
        var (block, ended) = cut(read)
        var steps = 0
        var unchanged = 0
        var maxUnchanged = MAX_UNCHANGED
        val inWeb = node != null && isInWeb(node)
        while (!ended && !cancelled && node != null && !inWeb && steps < MAX_STEPS &&
            unchanged < maxUnchanged && read.sumOf { it.text.length } < MAX_CHARS
        ) {
            if (!canScrollDown(node)) {
                // A list may still be loading its next part.
                SystemClock.sleep(RETRY_MS)
                if (!node.refresh() || !canScrollDown(node)) break
            }
            if (!drag(node)) break
            steps++
            SystemClock.sleep(SETTLE_MS)
            // Without this the nodes can still have the text from before the drag.
            if (Build.VERSION.SDK_INT >= 33) service.clearCache() else SystemClock.sleep(SETTLE_OLD_MS)
            if (!node.refresh()) break
            val shown = LongText.flatten(copy(node), read.maxOf { it.para } + 1)
            maxUnchanged = if (LongText.isFilledByOneText(shown, container.box)) MAX_UNCHANGED_IN_TEXT else MAX_UNCHANGED
            val merged = LongText.merge(read, shown)
            if (merged.size == read.size) unchanged++ else unchanged = 0
            read = merged
            val result = cut(read)
            block = result.first
            ended = result.second
        }
        Log.i(TAG, "pieces=${block.size} steps=$steps ended=$ended web=$inWeb container=${node != null} cancelled=$cancelled")
        return LongText.join(block, offset)
    }

    /** App windows with their bounds, top one first. */
    private fun windows(): List<Pair<AccessibilityNodeInfo, Box>> = try {
        service.windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }
            .mapNotNull { w ->
                val r = Rect().also(w::getBoundsInScreen)
                w.root?.takeIf { it.packageName?.toString() != service.packageName }?.let { it to r.toBox() }
            }
    } catch (e: Exception) {
        Log.w(TAG, "windows failed", e)
        emptyList()
    }

    private fun Rect.toBox() = Box(left, top, right, bottom)

    private fun isWebView(node: AccessibilityNodeInfo) = node.className?.contains("WebView") == true

    private fun isInWeb(node: AccessibilityNodeInfo): Boolean =
        generateSequence(node) { it.parent }.take(MAX_DEPTH).any(::isWebView)

    private fun copy(root: AccessibilityNodeInfo): UiNode {
        val until = SystemClock.elapsedRealtime() + MAX_COPY_MS
        val pressableHeight = (PRESSABLE_MAX_DP * service.resources.displayMetrics.density).toInt()
        var count = 0
        fun visit(node: AccessibilityNodeInfo, depth: Int, outerWeb: Boolean): UiNode {
            count++
            val web = outerWeb || isWebView(node)
            val children = ArrayList<UiNode>()
            if (depth < MAX_DEPTH && !node.isPassword) {
                for (i in 0 until node.childCount) {
                    if (cancelled || count >= MAX_NODES || SystemClock.elapsedRealtime() > until) break
                    val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                    children.add(visit(child, depth + 1, web))
                }
            }
            val cls = node.className?.toString().orEmpty()
            val button = cls.contains("Button")
            val box = Rect().also(node::getBoundsInScreen).toBox()
            val text = when {
                node.isPassword -> ""
                !node.text.isNullOrBlank() -> node.text.toString()
                children.isEmpty() && !button && !cls.contains("Image") -> node.contentDescription?.toString().orEmpty()
                else -> ""
            }
            // Text that can be selected is clickable too, but not a button.
            val selectable = !node.text.isNullOrBlank() && (node.isLongClickable && cls.contains("TextView") ||
                Build.VERSION.SDK_INT >= 33 && node.isTextSelectable)
            val scroller = scrollsVertically(node, cls)
            return UiNode(
                text = text,
                box = box,
                visible = node.isVisibleToUser,
                pressable = button || (!web && !selectable && node.isClickable && box.height <= pressableHeight),
                editable = node.isEditable,
                scroller = scroller,
                web = web,
                described = node.text.isNullOrBlank() && text.isNotEmpty(),
                heading = Build.VERSION.SDK_INT >= 28 && node.isHeading,
                selected = node.textSelectionStart >= 0 && node.textSelectionStart != node.textSelectionEnd,
                children = if (scroller && !web) LongText.topToBottom(children) else children,
                ref = node,
            )
        }
        return visit(root, 0, isInWeb(root))
    }

    private fun scrollsVertically(node: AccessibilityNodeInfo, cls: String): Boolean {
        val ids = node.actionList.map { it.id }
        if (AccessibilityAction.ACTION_SCROLL_DOWN.id in ids || AccessibilityAction.ACTION_SCROLL_UP.id in ids) return true
        if (AccessibilityAction.ACTION_SCROLL_LEFT.id in ids || AccessibilityAction.ACTION_SCROLL_RIGHT.id in ids) return false
        if (cls.contains("Horizontal") || cls.contains("ViewPager")) return false
        val grid = node.collectionInfo
        if (grid != null && grid.rowCount == 1 && grid.columnCount > 1) return false
        return node.isScrollable
    }

    private fun canScrollDown(node: AccessibilityNodeInfo): Boolean {
        val ids = node.actionList.map { it.id }
        val down = AccessibilityAction.ACTION_SCROLL_DOWN.id in ids
        val vertical = down || AccessibilityAction.ACTION_SCROLL_UP.id in ids
        return if (vertical) down else AccessibilityAction.ACTION_SCROLL_FORWARD.id in ids
    }

    /** Moves the content up by about half of the container; the finger stops before it lifts, so nothing flings. */
    private fun drag(node: AccessibilityNodeInfo): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        val r = Rect().also(node::getBoundsInScreen)
        if (r.height() < MIN_DRAG_HEIGHT || r.left < 0 || r.top < 0) return false
        val x = r.exactCenterX()
        val from = r.top + r.height() * 0.75f
        val to = r.top + r.height() * 0.2f
        val move = GestureDescription.StrokeDescription(Path().apply { moveTo(x, from); lineTo(x, to) }, 0, DRAG_MS, true)
        if (!dispatch(move)) return false
        return dispatch(move.continueStroke(Path().apply { moveTo(x, to); lineTo(x, to - 1f) }, 0, HOLD_MS, false))
    }

    private fun dispatch(stroke: GestureDescription.StrokeDescription): Boolean {
        val done = CountDownLatch(1)
        var completed = false
        val callback = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gesture: GestureDescription?) { completed = true; done.countDown() }
            override fun onCancelled(gesture: GestureDescription?) { done.countDown() }
        }
        if (!service.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), callback, main)) return false
        return done.await(GESTURE_TIMEOUT_MS, TimeUnit.MILLISECONDS) && completed
    }

    private companion object {
        const val TAG = "LongTextReader"
        const val ATTEMPTS = 3
        const val RETRY_MS = 400L
        const val SETTLE_MS = 250L
        const val SETTLE_OLD_MS = 250L
        const val DRAG_MS = 300L
        const val HOLD_MS = 120L
        const val GESTURE_TIMEOUT_MS = 3_000L
        const val MIN_DRAG_HEIGHT = 200
        const val MAX_STEPS = 80
        /** Drags that show nothing new: the container does not really move. */
        const val MAX_UNCHANGED = 3
        /** One text can be many screens long. */
        const val MAX_UNCHANGED_IN_TEXT = 25
        const val MAX_CHARS = 150_000
        /** Same limit as ScreenReaderService: below it the app hides its text and OCR takes over. */
        const val MIN_TREE_CHARS = 240
        const val MAX_DEPTH = 80
        const val MAX_NODES = 20_000
        const val MAX_COPY_MS = 8_000L
        const val PRESSABLE_MAX_DP = 72
    }
}
