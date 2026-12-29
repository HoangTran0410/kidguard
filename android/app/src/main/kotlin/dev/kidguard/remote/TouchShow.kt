package dev.kidguard

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/** Where the mark is and how strong, [t] ms after it appeared (pure, unit-tested). */
object TouchShowLogic {
    /** How long the mark stays after the finger is up: at least two relay frames (333 ms), so the parent's picture shows it too. */
    const val STAY = 900L
    const val FADE = 250L
    const val R_DP = 22f

    fun total(ms: Long) = ms + STAY
    /** 0..1 along the swipe: a straight line at constant speed, like the gesture itself. */
    fun at(t: Long, ms: Long): Float = if (ms <= 0) 1f else (t.toFloat() / ms).coerceIn(0f, 1f)
    fun alpha(t: Long, ms: Long): Float = ((total(ms) - t).toFloat() / FADE).coerceIn(0f, 1f)

    /** Window box {left, top, right, bottom} around the line, [pad] px on each side, kept on the screen. */
    fun box(x1: Float, y1: Float, x2: Float, y2: Float, pad: Int, w: Int, h: Int): IntArray = intArrayOf(
        (minOf(x1, x2).toInt() - pad).coerceAtLeast(0), (minOf(y1, y2).toInt() - pad).coerceAtLeast(0),
        (maxOf(x1, x2).toInt() + pad).coerceAtMost(w), (maxOf(y1, y2).toInt() + pad).coerceAtMost(h))
}

/**
 * The parent's remote taps and swipes drawn on the kid's screen (input field `show`, docs/protocol.md "Input object").
 * One short-lived accessibility overlay just around the gesture, NOT_TOUCHABLE: it can never take a touch.
 */
object TouchShow {
    private val main = Handler(Looper.getMainLooper())
    private var view: Mark? = null

    /** [ms] = how long the finger is down from now (0 = already up). Any thread. */
    fun show(svc: AccessibilityService, x1: Float, y1: Float, x2: Float, y2: Float, ms: Long, w: Int, h: Int) {
        main.post {
            hide()
            val d = svc.resources.displayMetrics.density
            val b = TouchShowLogic.box(x1, y1, x2, y2, ((TouchShowLogic.R_DP + 6) * d).toInt(), w, h)
            if (b[2] <= b[0] || b[3] <= b[1]) return@post
            val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            // size as fields, never LayoutParams(w, h) = (type, flags): incident 2026-11-15, docs/decisions/launcher.md
            val lp = WindowManager.LayoutParams().apply {
                type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                flags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                format = PixelFormat.TRANSLUCENT; gravity = Gravity.TOP or Gravity.LEFT
                x = b[0]; y = b[1]; width = b[2] - b[0]; height = b[3] - b[1]
                title = "kgTouch"
                if (android.os.Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            val v = Mark(svc, x1, y1, x2, y2, ms, d)
            if (runCatching { wm.addView(v, lp) }.isFailure) return@post
            view = v
            main.postDelayed({ if (view === v) hide() }, TouchShowLogic.total(ms))
        }
    }

    private fun hide() {
        val v = view ?: return
        view = null
        runCatching { (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeViewImmediate(v) }
    }

    private class Mark(ctx: Context, private val x1: Float, private val y1: Float, private val x2: Float, private val y2: Float,
                       private val ms: Long, private val d: Float) : View(ctx) {
        private val t0 = SystemClock.uptimeMillis()
        private val loc = IntArray(2)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

        private fun paint(style: Paint.Style, color: Int, width: Float, a: Float) = p.apply {
            this.style = style; this.color = color; strokeWidth = width; alpha = (alpha * a).toInt()
        }

        override fun onDraw(c: Canvas) {
            val t = SystemClock.uptimeMillis() - t0
            val a = TouchShowLogic.alpha(t, ms); val k = TouchShowLogic.at(t, ms)
            // real screen pixels, wherever the system put this window (status bar / cutout insets): the mark is the true touch point
            getLocationOnScreen(loc)
            c.translate(-loc[0].toFloat(), -loc[1].toFloat())
            val x = x1 + (x2 - x1) * k; val y = y1 + (y2 - y1) * k; val r = TouchShowLogic.R_DP * d
            if (x1 != x2 || y1 != y2) {
                c.drawLine(x1, y1, x, y, paint(Paint.Style.STROKE, 0x99000000.toInt(), 8 * d, a))
                c.drawLine(x1, y1, x, y, paint(Paint.Style.STROKE, 0xFF3B82F6.toInt(), 5 * d, a))
            }
            c.drawCircle(x, y, r, paint(Paint.Style.FILL, 0x553B82F6, 0f, a))
            c.drawCircle(x, y, r, paint(Paint.Style.STROKE, 0xFFFFFFFF.toInt(), 4 * d, a))
            c.drawCircle(x, y, r, paint(Paint.Style.STROKE, 0xFF3B82F6.toInt(), 2 * d, a))
            c.drawCircle(x, y, 3 * d, paint(Paint.Style.FILL, 0xFF3B82F6.toInt(), 0f, a))
            if (a > 0f) postInvalidateOnAnimation()
        }
    }
}
