package com.brahmadeo.supertonic.tts.a11y

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.brahmadeo.supertonic.tts.R
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Full-screen selection layer plus a small floating play/pause bubble that is shown only while
 * one of our reads is running, drawn as accessibility overlay windows.
 * All methods must be called on the main thread.
 */
class ReaderOverlay(
    private val service: AccessibilityService,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onBubbleTap()
        fun onTogglePause()
        fun onStop()
        fun onTap(x: Int, y: Int)
        fun onArea(box: Box)
        fun onWholeScreen()
    }

    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private val prefs = service.getSharedPreferences("SupertonicPrefs", Context.MODE_PRIVATE)
    private val slop = ViewConfiguration.get(service).scaledTouchSlop
    private val bubbleSize = dp(52)

    private var playing = false
    private var active = false

    private var bubbleView: FrameLayout? = null
    private var bubbleIcon: ImageView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var selectionView: SelectionLayer? = null
    private var bubbleAttached = false

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), service.resources.displayMetrics
    ).toInt()

    private fun screenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            Pair(b.width(), b.height())
        } else {
            @Suppress("DEPRECATION")
            val dm = android.util.DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }
            Pair(dm.widthPixels, dm.heightPixels)
        }
    }

    // ---------------------------------------------------------------- bubble

    fun showBubble() {
        if (selectionView != null) return
        val view = bubbleView ?: createBubble().also { bubbleView = it }
        val (sw, sh) = screenSize()
        val savedX = prefs.getInt(KEY_X, sw - bubbleSize)
        val savedY = prefs.getInt(KEY_Y, (sh * 0.35f).toInt())
        // Re-snap to the nearest edge inside the current screen size (handles rotation).
        val y = savedY.coerceIn(0, max(0, sh - bubbleSize))
        val x = if (savedX + bubbleSize / 2 < sw / 2) 0 else max(0, sw - bubbleSize)
        val lp = bubbleParams ?: WindowManager.LayoutParams(
            bubbleSize, bubbleSize,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }.also { bubbleParams = it }
        lp.x = x
        lp.y = y
        updateBubbleIcon()
        try {
            if (bubbleAttached) wm.updateViewLayout(view, lp) else {
                wm.addView(view, lp)
                bubbleAttached = true
            }
        } catch (e: Exception) {
            Log.w(TAG, "showBubble failed", e)
        }
    }

    private fun createBubble(): FrameLayout {
        val root = FrameLayout(service)
        root.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xE0303030.toInt())
        }
        val icon = ImageView(service).apply {
            setColorFilter(Color.WHITE)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val pad = dp(12)
        root.addView(icon, FrameLayout.LayoutParams(bubbleSize, bubbleSize))
        icon.setPadding(pad, pad, pad, pad)
        bubbleIcon = icon
        root.setOnTouchListener(BubbleTouch())
        return root
    }

    private fun updateBubbleIcon() {
        bubbleIcon?.setImageResource(
            when {
                playing -> android.R.drawable.ic_media_pause
                active -> android.R.drawable.ic_media_play
                else -> android.R.drawable.ic_lock_silent_mode_off
            }
        )
    }

    fun setPlaybackState(playing: Boolean, active: Boolean) {
        this.playing = playing
        this.active = active
        updateBubbleIcon()
        syncBubble()
    }

    val isSelecting: Boolean get() = selectionView != null

    /** A tap reads to the end of the text, also below the screen. Stays as the user left it. */
    var toEnd: Boolean
        get() = prefs.getBoolean(KEY_TO_END, false)
        private set(value) = prefs.edit().putBoolean(KEY_TO_END, value).apply()

    /** Read a summary instead of the text; a tap then always takes the text to its end. */
    var summary: Boolean
        get() = prefs.getBoolean(KEY_SUMMARY, false)
        private set(value) = prefs.edit().putBoolean(KEY_SUMMARY, value).apply()

    /** The bubble exists only while a read runs and the selection layer is not shown. */
    private fun syncBubble() {
        if (active && selectionView == null) showBubble() else removeBubbleView()
    }

    private inner class BubbleTouch : View.OnTouchListener {
        private var downRawX = 0f
        private var downRawY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false
        private var longFired = false
        private val longPress = Runnable {
            longFired = true
            if (active) callbacks.onStop() else callbacks.onWholeScreen()
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val lp = bubbleParams ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = e.rawX; downRawY = e.rawY
                    startX = lp.x; startY = lp.y
                    dragging = false; longFired = false
                    handler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downRawX
                    val dy = e.rawY - downRawY
                    if (!dragging && !longFired && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        handler.removeCallbacks(longPress)
                    }
                    if (dragging) {
                        lp.x = (startX + dx).toInt()
                        lp.y = (startY + dy).toInt()
                        try { wm.updateViewLayout(v, lp) } catch (_: Exception) {}
                    }
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPress)
                    if (dragging) {
                        snapAndSave(v, lp)
                    } else if (!longFired) {
                        v.performClick()
                        if (active) callbacks.onTogglePause() else callbacks.onBubbleTap()
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPress)
                    if (dragging) snapAndSave(v, lp)
                }
            }
            return true
        }
    }

    private fun snapAndSave(v: View, lp: WindowManager.LayoutParams) {
        val (sw, sh) = screenSize()
        lp.x = if (lp.x + bubbleSize / 2 < sw / 2) 0 else max(0, sw - bubbleSize)
        lp.y = lp.y.coerceIn(0, max(0, sh - bubbleSize))
        try { wm.updateViewLayout(v, lp) } catch (_: Exception) {}
        prefs.edit().putInt(KEY_X, lp.x).putInt(KEY_Y, lp.y).apply()
    }

    private fun removeBubbleView() {
        val v = bubbleView ?: return
        handler.removeCallbacksAndMessages(null)
        if (!bubbleAttached) return
        bubbleAttached = false
        try { wm.removeViewImmediate(v) } catch (e: Exception) {
            Log.w(TAG, "remove bubble failed", e)
        }
    }

    // ------------------------------------------------------------- selection

    fun showSelection() {
        if (selectionView != null) return
        removeBubbleView()
        val layer = SelectionLayer()
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        try {
            wm.addView(layer, lp)
            selectionView = layer
        } catch (e: Exception) {
            Log.w(TAG, "showSelection failed", e)
            syncBubble()
        }
    }

    fun hideSelection() {
        val v = selectionView ?: return
        selectionView = null
        try { wm.removeViewImmediate(v) } catch (e: Exception) {
            Log.w(TAG, "remove selection failed", e)
        }
        syncBubble()
    }

    /** Re-clamps the bubble after a configuration (rotation) change. */
    fun onConfigurationChanged() {
        if (selectionView == null && bubbleAttached) showBubble()
    }

    fun removeAll() {
        handler.removeCallbacksAndMessages(null)
        selectionView?.let { v ->
            try { wm.removeViewImmediate(v) } catch (_: Exception) {}
        }
        selectionView = null
        removeBubbleView()
        bubbleView = null
        bubbleIcon = null
        bubbleParams = null
    }

    private inner class SelectionLayer : FrameLayout(service) {
        private val fillPaint = Paint().apply { color = 0x332196F3; style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF2196F3.toInt(); style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat()
        }
        private var startX = 0f
        private var startY = 0f
        private var curX = 0f
        private var curY = 0f
        private var dragging = false

        // One compact pill at the bottom, so the whole page above stays free to tap or drag over.
        private val card = buildCard()
        private val cardParams = LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = dp(56) }

        init {
            setWillNotDraw(false)
            setBackgroundColor(0x22000000)
            addView(card, cardParams)
            // The layer spans the whole screen, nav bar included: keep the pill just above it.
            setOnApplyWindowInsetsListener { _, insets ->
                val nav = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
                } else {
                    @Suppress("DEPRECATION") insets.systemWindowInsetBottom
                }
                cardParams.bottomMargin = nav + dp(8)
                card.layoutParams = cardParams
                insets
            }
        }

        private fun buildCard(): View {
            val card = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true // swallow touches so they never reach the layer
                setPadding(dp(14), 0, dp(2), 0)
                background = GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat()
                    setColor(0xE6303030.toInt())
                }
            }
            card.addView(TextView(service).apply {
                text = service.getString(R.string.screen_reader_hint)
                setTextColor(0xCCFFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                // On a narrow screen the hint gives way, not the buttons.
            }, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 1f))
            card.addView(switchButton(R.string.screen_reader_to_end, { toEnd }) { toEnd = it })
            card.addView(switchButton(R.string.screen_reader_summary, { summary }) { summary = it })
            card.addView(textButton(service.getString(R.string.screen_reader_whole_screen)) {
                callbacks.onWholeScreen()
            })
            card.addView(textButton("\u2715") { hideSelection() }.apply {
                contentDescription = service.getString(R.string.screen_reader_cancel)
            })
            return card
        }

        private fun switchButton(label: Int, isOn: () -> Boolean, set: (Boolean) -> Unit): TextView {
            lateinit var button: TextView
            fun show() {
                button.isSelected = isOn()
                button.setTextColor(if (isOn()) 0xFF102027.toInt() else 0xFF90CAF9.toInt())
                button.background = if (!isOn()) null else GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat()
                    setColor(0xFF90CAF9.toInt())
                }
            }
            button = textButton(service.getString(label)) { set(!isOn()); show() }
            show()
            return button
        }

        private fun textButton(label: String, onClick: () -> Unit) = TextView(service).apply {
            text = label
            setTextColor(0xFF90CAF9.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            isAllCaps = false
            gravity = Gravity.CENTER
            minHeight = dp(40)
            minWidth = dp(40)
            setPadding(dp(10), 0, dp(10), 0)
            isClickable = true
            setOnClickListener { onClick() }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = e.rawX; startY = e.rawY
                    curX = startX; curY = startY
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    curX = e.rawX; curY = e.rawY
                    if (!dragging && (abs(curX - startX) > slop || abs(curY - startY) > slop)) {
                        dragging = true
                    }
                    if (dragging) invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    curX = e.rawX; curY = e.rawY
                    if (dragging) {
                        dragging = false
                        val box = Box(
                            min(startX, curX).toInt(), min(startY, curY).toInt(),
                            max(startX, curX).toInt(), max(startY, curY).toInt()
                        )
                        invalidate()
                        callbacks.onArea(box)
                    } else {
                        performClick()
                        callbacks.onTap(curX.toInt(), curY.toInt())
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    invalidate()
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (!dragging) return
            // rawX/rawY are screen coords; convert to view coords in case the layer is inset.
            val loc = IntArray(2)
            getLocationOnScreen(loc)
            val l = min(startX, curX) - loc[0]
            val t = min(startY, curY) - loc[1]
            val r = max(startX, curX) - loc[0]
            val b = max(startY, curY) - loc[1]
            canvas.drawRect(l, t, r, b, fillPaint)
            canvas.drawRect(l, t, r, b, strokePaint)
        }
    }

    private companion object {
        const val TAG = "ReaderOverlay"
        const val KEY_X = "reader_bubble_x"
        const val KEY_Y = "reader_bubble_y"
        const val KEY_TO_END = "reader_to_end"
        const val KEY_SUMMARY = "reader_summary"
    }
}
