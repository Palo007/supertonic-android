package com.brahmadeo.supertonic.tts.a11y

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** Walks the accessibility tree of the visible app windows and returns their text. */
object ScreenTextCollector {
    private const val MAX_DEPTH = 60
    private const val MAX_NODES = 3000

    /** All visible text of the app windows on screen, in reading order. Never throws; empty list on failure. */
    fun collect(service: AccessibilityService): List<TextBlock> {
        val out = ArrayList<TextBlock>()
        try {
            val counter = IntArray(1)
            val roots = ArrayList<Pair<AccessibilityNodeInfo, AccessibilityWindowInfo?>>()
            val windows = try { service.windows } catch (_: Throwable) { null }
            if (!windows.isNullOrEmpty()) {
                for (w in windows.sortedByDescending { it.layer }) {
                    when (w.type) {
                        AccessibilityWindowInfo.TYPE_INPUT_METHOD,
                        AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY,
                        AccessibilityWindowInfo.TYPE_SYSTEM,
                        AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER -> continue
                    }
                    try { w.root?.let { roots.add(it to w) } } catch (_: Throwable) {}
                }
            } else {
                service.rootInActiveWindow?.let { roots.add(it to null) }
            }
            val occluders = ArrayList<Rect>()
            val perWindow = ArrayList<Pair<Int, List<TextBlock>>>()
            for ((r, w) in roots) {
                val blocks = ArrayList<TextBlock>()
                try { walk(r, service.packageName, 0, counter, blocks, occluders, counter[0]) } catch (_: Throwable) {}
                val top = try { Rect().also { rr -> w?.getBoundsInScreen(rr) }.top } catch (_: Throwable) { 0 }
                perWindow.add(top to blocks)
                if (w != null && w.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    try {
                        val wb = Rect()
                        w.getBoundsInScreen(wb)
                        if (!wb.isEmpty) occluders.add(wb)
                    } catch (_: Throwable) {}
                }
            }
            android.util.Log.i("ScreenTextCollector", "windows=" + (windows?.joinToString { w ->
                "t${w.type}/l${w.layer}/" + (try { w.root?.packageName } catch (_: Throwable) { "?" })
            } ?: "null") + " blocks=" + perWindow.joinToString { it.second.size.toString() } +
                " nodes=" + counter[0])
            // Windows top to bottom (e.g. a split screen); document order inside each window.
            for ((_, blocks) in perWindow.sortedBy { it.first }) out.addAll(blocks)
        } catch (_: Throwable) {
        }
        return try { ScreenTextLayout.order(out) } catch (_: Throwable) { out }
    }

    private fun walk(
        node: AccessibilityNodeInfo,
        ownPackage: String?,
        depth: Int,
        counter: IntArray,
        out: MutableList<TextBlock>,
        occluders: List<Rect>,
        para: Int,
    ) {
        if (depth > MAX_DEPTH || counter[0] >= MAX_NODES) return
        val id = counter[0]++
        if (ownPackage != null && ownPackage == node.packageName?.toString()) return
        val visible = node.isVisibleToUser
        if (!visible) {
            // Off-screen content: skip it. But Chromium (Brave, Chrome) can report its web root as
            // invisible with zero height while the page inside is on screen, so look inside
            // degenerate containers; their children are checked one by one.
            val b = Rect()
            node.getBoundsInScreen(b)
            if (!b.isEmpty || node.childCount == 0) return
        }

        if (visible && !node.isPassword) {
            val childCount = node.childCount
            var text = node.text?.toString()
            if (text.isNullOrBlank() && childCount == 0) {
                val cn = node.className?.toString().orEmpty()
                if (!cn.contains("ImageView") && !cn.contains("Button")) {
                    text = node.contentDescription?.toString()
                }
            }
            if (!text.isNullOrBlank()) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (!r.isEmpty && occluders.none { it.contains(r.centerX(), r.centerY()) }) out.add(TextBlock(text, Box(r.left, r.top, r.right, r.bottom), para))
            }
        }

        // A node with several children is a paragraph/row container for the text below it;
        // single-child wrappers (e.g. a link around its text) keep the outer paragraph.
        val n = node.childCount
        val childPara = if (n >= 2) id else para
        for (i in 0 until n) {
            if (counter[0] >= MAX_NODES) return
            val child = try { node.getChild(i) } catch (_: Throwable) { null } ?: continue
            walk(child, ownPackage, depth + 1, counter, out, occluders, childPara)
        }
    }
}
