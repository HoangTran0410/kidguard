package dev.kidguard

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.accessibility.AccessibilityNodeInfo
import java.io.ByteArrayOutputStream

/**
 * The PIN / pattern screen in a remote view. Android blacks that window out of every capture (FLAG_SECURE), but accessibility
 * still lists its keys and gestures still reach it: the keys are drawn on the black frame where they really are, so the
 * parent's taps land. INCIDENT 2026-12-31. What the parent types is never logged, stored or drawn.
 */
object LockView {
    fun locked(c: Context) = runCatching { c.getSystemService(KeyguardManager::class.java).isKeyguardLocked }.getOrDefault(false)

    /** [f] as captured ([f] null = the phone refused the capture) -> the frame to send. Not a capture thread's problem: errors keep [f]. */
    fun over(svc: Acc, f: Acc.Frame?, w: Int, h: Int, maxSide: Int, quality: Int): Acc.Frame? {
        if (!locked(svc)) return f
        return runCatching {
            val src = f?.let { BitmapFactory.decodeByteArray(it.jpeg, 0, it.jpeg.size) }
            if (src != null && !dark(src)) return f
            val items = items(svc, w, h)
            if (items.isEmpty() && f == null) return null
            val k = minOf(1f, maxSide.toFloat() / maxOf(w, h))
            val bmp = Bitmap.createBitmap((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            cv.drawColor(Color.BLACK)
            src?.let { cv.drawBitmap(it, null, Rect(0, 0, bmp.width, bmp.height), null) }
            draw(cv, items, k, if (items.isEmpty()) svc.getString(R.string.lockview_none) else svc.getString(R.string.lockview_note))
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, maxOf(quality, 60), out)
            Acc.Frame(out.toByteArray(), w, h)
        }.getOrDefault(f)
    }

    private fun dark(b: Bitmap): Boolean {
        val px = ArrayList<Int>(40 * 60)
        for (y in 0 until 60) for (x in 0 until 40) px += b.getPixel((x * 2 + 1) * b.width / 80, (y * 2 + 1) * b.height / 120)
        return LockViewLogic.dark(px)
    }

    private fun items(svc: Acc, w: Int, h: Int): List<LockViewLogic.Item> {
        val out = ArrayList<LockViewLogic.Item>()
        var budget = 600
        fun label(n: AccessibilityNodeInfo, depth: Int): String {
            LockViewLogic.label(n.viewIdResourceName, n.text, n.contentDescription).let { if (it.isNotEmpty()) return it }
            if (depth > 0) for (i in 0 until n.childCount) n.getChild(i)?.let { c -> label(c, depth - 1).let { if (it.isNotEmpty()) return it } }
            return ""
        }
        fun walk(n: AccessibilityNodeInfo) {
            if (budget-- <= 0 || !n.isVisibleToUser) return
            val r = Rect().also { n.getBoundsInScreen(it) }
            val id = n.viewIdResourceName.orEmpty().substringAfterLast('/')
            if (LockViewLogic.isPattern(id, r.width(), r.height(), w)) { out += LockViewLogic.Item(r.left, r.top, r.right, r.bottom, "", true, true); return }
            // a full-screen clickable is the lock screen itself, not a key
            val key = n.isClickable && r.width() < w * 9 / 10 && r.height() < h / 3
            val text = if (key) label(n, 2) else if (n.childCount == 0) LockViewLogic.label(null, n.text, null) else ""
            if ((key || text.isNotEmpty()) && r.width() > 0 && r.height() > 0 && Rect.intersects(r, Rect(0, 0, w, h)))
                out += LockViewLogic.Item(r.left, r.top, r.right, r.bottom, text, key, false)
            if (!key) for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it) }
        }
        for (win in runCatching { svc.windows }.getOrDefault(emptyList())) win.root?.let { if (it.packageName != svc.packageName) walk(it) }
        return out
    }

    private fun draw(cv: Canvas, items: List<LockViewLogic.Item>, k: Float, note: String) {
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f; color = 0xFF8A93A3.toInt() }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2A3140.toInt() }
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }
        fun text(s: String, cx: Float, cy: Float, size: Float, max: Float) {
            txt.textSize = size
            txt.measureText(s).let { if (it > max && it > 0) txt.textSize = maxOf(8f, size * max / it) }
            cv.drawText(s, cx, cy - (txt.ascent() + txt.descent()) / 2, txt)
        }
        for (i in items) {
            val r = RectF(i.l * k, i.t * k, i.r * k, i.b * k)
            if (i.pattern) {
                cv.drawRoundRect(r, 12f, 12f, line)
                for ((x, y) in LockViewLogic.dots(i)) { cv.drawCircle(x * k, y * k, r.width() / 14, fill); cv.drawCircle(x * k, y * k, r.width() / 36, txt) }
            } else if (i.key) {
                val rr = minOf(r.width(), r.height()) / 2
                cv.drawRoundRect(r, rr, rr, fill); cv.drawRoundRect(r, rr, rr, line)
                if (i.label.isNotEmpty()) text(i.label, r.centerX(), r.centerY(), if (i.label.length <= 2) r.height() * .45f else 13f, r.width() - 8)
            } else text(i.label, r.centerX(), r.centerY(), 14f, cv.width - 16f)
        }
        text(note, cv.width / 2f, cv.height * .045f, 12f, cv.width - 16f)
    }
}

/** Pure part of [LockView] (unit-tested). */
object LockViewLogic {
    class Item(val l: Int, val t: Int, val r: Int, val b: Int, val label: String, val key: Boolean, val pattern: Boolean)

    /** Blacked out: at least 95 % of the sampled pixels are (nearly) black. The system bars may still show. */
    fun dark(px: List<Int>): Boolean = px.isNotEmpty() &&
        px.count { ((it shr 16) and 255) < 14 && ((it shr 8) and 255) < 14 && (it and 255) < 14 } * 100 >= px.size * 95

    private val DIGIT = Regex("(?:key|digit|num|number|btn|button)_?(\\d)$", RegexOption.IGNORE_CASE)
    /** What to write on a key: its text, its description, else the digit in its view id (`key5`). One line, short. */
    fun label(id: String?, text: CharSequence?, desc: CharSequence?): String {
        val s = text?.toString()?.trim().orEmpty().ifEmpty { desc?.toString()?.trim().orEmpty() }
            .ifEmpty { DIGIT.find(id.orEmpty().substringAfterLast('/'))?.groupValues?.get(1).orEmpty() }
        return s.substringBefore('\n').take(40)
    }

    /** The 3 x 3 grid itself (AOSP `lockPatternView`, OEM names alike), not the containers around it: about square and wide enough. */
    fun isPattern(id: String, w: Int, h: Int, screenW: Int): Boolean =
        id.contains("pattern", true) && w > screenW * 35 / 100 && h > 0 && w * 100 / h in 80..125

    fun dots(i: Item): List<Pair<Float, Float>> = (0 until 9).map { n ->
        i.l + (i.r - i.l) * (n % 3 * 2 + 1) / 6f to i.t + (i.b - i.t) * (n / 3 * 2 + 1) / 6f
    }

    /** Input `path`: 2..60 points of [0..1, 0..1], or null. */
    fun points(xy: List<Double>): List<Pair<Double, Double>>? =
        if (xy.size < 4 || xy.size > 120 || xy.size % 2 != 0 || xy.any { it.isNaN() || it < 0.0 || it > 1.0 }) null
        else xy.chunked(2).map { it[0] to it[1] }
}
