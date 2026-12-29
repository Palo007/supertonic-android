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
import android.view.accessibility.AccessibilityNodeInfo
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

    /** How much a tap reads: one section, to the end of the screen, or to the end of the text, also below the screen. */
    enum class Amount { SECTION, SCREEN, END }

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

    /** Stays as the user left it. */
    var amount: Amount
        get() = prefs.getString(KEY_AMOUNT, null).let { name -> Amount.entries.find { it.name == name } }
            // Before there were sections, this was a yes/no setting.
            ?: if (prefs.getBoolean(KEY_TO_END, false)) Amount.END else Amount.SCREEN
        private set(value) = prefs.edit().putString(KEY_AMOUNT, value.name).apply()

    /** Read a summary instead of the text itself. */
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

        private var refresh: () -> Unit = {}

        // One low panel at the bottom, so the page above stays free to tap or drag over.
        private val card = buildCard()
        private val cardParams = LayoutParams(
            cardWidth(), LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = dp(56) }

        init {
            setWillNotDraw(false)
            setBackgroundColor(0x22000000)
            addView(card, cardParams)
            // The layer spans the whole screen, nav bar included: keep the panel just above it.
            setOnApplyWindowInsetsListener { _, insets ->
                val nav = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
                } else {
                    @Suppress("DEPRECATION") insets.systemWindowInsetBottom
                }
                cardParams.bottomMargin = nav + dp(8)
                cardParams.width = cardWidth() // the screen may have been rotated
                card.layoutParams = cardParams
                insets
            }
        }

        private fun cardWidth() = min(screenSize().first - dp(24), dp(420))

        /** Two rows: how much to read, then the switch between the full text and its summary. */
        private fun buildCard(): View {
            val card = row().apply {
                orientation = LinearLayout.VERTICAL
                isClickable = true // swallow touches so they never reach the layer
                setPadding(dp(6), dp(6), dp(6), dp(5))
                background = pill(24, 0xFF1F2329.toInt()).apply { setStroke(dp(1), 0xFF3A414B.toInt()) }
            }
            // Three choices fit beside "All" only without icons.
            fun choice(value: Amount, label: Int) = value to button(null, label) { amount = value; refresh() }
            val choices = listOf(
                choice(Amount.SECTION, R.string.screen_reader_section),
                choice(Amount.SCREEN, R.string.screen_reader_on_screen),
                choice(Amount.END, R.string.screen_reader_to_end),
            )
            val amounts = row().apply {
                setPadding(dp(3), dp(3), dp(3), dp(3))
                background = pill(21, 0xFF14171B.toInt())
                for ((value, view) in choices) {
                    addView(view, LinearLayout.LayoutParams(0, dp(36), if (value == Amount.SCREEN) 1.3f else 1f))
                }
            }
            card.addView(row().apply {
                addView(amounts, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                addView(button(R.drawable.ic_reader_all, R.string.screen_reader_whole_screen) { callbacks.onWholeScreen() }
                    .apply { setPadding(dp(12), 0, dp(8), 0) }, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(42)))
                addView(icon(R.drawable.ic_reader_close).apply {
                    contentDescription = service.getString(R.string.screen_reader_cancel)
                    setPadding(dp(11), dp(11), dp(11), dp(11))
                    setOnClickListener { hideSelection() }
                }, LinearLayout.LayoutParams(dp(40), dp(42)))
            })

            val sparkle = icon(R.drawable.ic_reader_summary)
            val name = label(14f).apply { setText(R.string.screen_reader_summary) }
            val hint = label(12.5f).apply { setTextColor(MUTED); setPadding(dp(8), 0, dp(8), 0) }
            val toggle = Toggle()
            val summaryRow = row().apply {
                setPadding(dp(12), 0, dp(6), 0)
                addView(sparkle, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
                addView(name)
                // On a narrow screen the hint gives way, not the switch.
                addView(hint, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                addView(toggle, LinearLayout.LayoutParams(dp(42), dp(26)))
                setOnClickListener { summary = !summary; refresh() }
                accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = "android.widget.Switch"
                        info.isCheckable = true
                        @Suppress("DEPRECATION")
                        info.isChecked = summary
                    }
                }
            }
            card.addView(summaryRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(3) })

            refresh = {
                for ((value, view) in choices) {
                    val on = value == amount
                    view.isSelected = on
                    view.background = if (on) pill(18, 0xFF48515C.toInt()) else null
                }
                val color = if (summary) ACCENT else TEXT
                sparkle.setColorFilter(color)
                name.setTextColor(color)
                toggle.invalidate()
                hint.setText(
                    when (amount) {
                        Amount.SECTION -> if (summary) R.string.screen_reader_hint_section_summary else R.string.screen_reader_hint_section
                        Amount.SCREEN -> if (summary) R.string.screen_reader_hint_screen_summary else R.string.screen_reader_hint_screen
                        Amount.END -> if (summary) R.string.screen_reader_hint_end_summary else R.string.screen_reader_hint_end
                    }
                )
            }
            refresh()
            return card
        }

        private fun row() = LinearLayout(service).apply { gravity = Gravity.CENTER_VERTICAL }

        private fun pill(radius: Int, color: Int) = GradientDrawable().apply {
            cornerRadius = dp(radius).toFloat()
            setColor(color)
        }

        private fun icon(res: Int) = ImageView(service).apply {
            setImageResource(res)
            setColorFilter(TEXT)
        }

        private fun label(size: Float) = TextView(service).apply {
            setTextColor(TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        private fun button(icon: Int?, label: Int, onClick: () -> Unit) = row().apply {
            gravity = Gravity.CENTER
            if (icon != null) addView(icon(icon), LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) })
            addView(label(13f).apply { setText(label) })
            setOnClickListener { onClick() }
        }

        /** The on/off switch of the summary row; the row itself takes the tap. */
        private inner class Toggle : View(service) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

            override fun onDraw(canvas: Canvas) {
                val w = width.toFloat()
                val h = height.toFloat()
                val line = dp(2).toFloat()
                paint.color = if (summary) ACCENT else 0xFF8B96A3.toInt()
                canvas.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, paint)
                if (summary) {
                    paint.color = 0xFF0B2A45.toInt()
                    canvas.drawCircle(w - h / 2, h / 2, dp(9).toFloat(), paint)
                } else {
                    paint.color = 0xFF14171B.toInt()
                    canvas.drawRoundRect(line, line, w - line, h - line, h / 2 - line, h / 2 - line, paint)
                    paint.color = 0xFF8B96A3.toInt()
                    canvas.drawCircle(h / 2, h / 2, dp(7).toFloat(), paint)
                }
            }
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
        const val TEXT = 0xFFF1F4F8.toInt()
        const val MUTED = 0xFFA9B2BD.toInt()
        const val ACCENT = 0xFFA8D1FF.toInt()
        const val KEY_X = "reader_bubble_x"
        const val KEY_Y = "reader_bubble_y"
        const val KEY_AMOUNT = "reader_amount"
        const val KEY_TO_END = "reader_to_end"
        const val KEY_SUMMARY = "reader_summary"
    }
}
