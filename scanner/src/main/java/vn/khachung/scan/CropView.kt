package vn.khachung.scan

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

/** Màn hình cắt / làm thẳng thủ công: kéo 4 góc tới mép tờ giấy. */
class CropView(ctx: Context) : View(ctx) {

    var bitmap: Bitmap? = null
        set(v) { field = v; invalidate() }

    /** TL, TR, BR, BL – tọa độ chuẩn hóa 0..1 */
    val quad = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)

    private val dst = RectF()
    private val density = resources.displayMetrics.density
    private val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FACC15")
        strokeWidth = 3 * density
        style = Paint.Style.STROKE
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#33FACC15") }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FACC15") }
    private val handleBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
    }
    private var active = -1

    fun setQuad(q: FloatArray?) {
        val src = q ?: floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        System.arraycopy(src, 0, quad, 0, 8)
        invalidate()
    }

    fun reset() = setQuad(null)

    private fun layoutRect() {
        val b = bitmap ?: return
        val pad = 24 * density
        val aw = width - 2 * pad
        val ah = height - 2 * pad
        val s = min(aw / b.width, ah / b.height)
        val w = b.width * s
        val h = b.height * s
        val l = (width - w) / 2
        val t = (height - h) / 2
        dst.set(l, t, l + w, t + h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.parseColor("#111827"))
        val b = bitmap ?: return
        layoutRect()
        canvas.drawBitmap(b, null, dst, imgPaint)
        val path = Path()
        for (i in 0 until 4) {
            val x = dst.left + quad[i * 2] * dst.width()
            val y = dst.top + quad[i * 2 + 1] * dst.height()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, linePaint)
        for (i in 0 until 4) {
            val x = dst.left + quad[i * 2] * dst.width()
            val y = dst.top + quad[i * 2 + 1] * dst.height()
            canvas.drawCircle(x, y, 13 * density, handlePaint)
            canvas.drawCircle(x, y, 13 * density, handleBorder)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (bitmap == null || dst.width() <= 0f) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                var best = -1
                var bestD = 56 * density
                for (i in 0 until 4) {
                    val x = dst.left + quad[i * 2] * dst.width()
                    val y = dst.top + quad[i * 2 + 1] * dst.height()
                    val d = hypot(e.x - x, e.y - y)
                    if (d < bestD) { bestD = d; best = i }
                }
                active = best
                parent?.requestDisallowInterceptTouchEvent(true)
                return active >= 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (active < 0) return false
                quad[active * 2] = ((e.x - dst.left) / dst.width()).coerceIn(0f, 1f)
                quad[active * 2 + 1] = ((e.y - dst.top) / dst.height()).coerceIn(0f, 1f)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                active = -1
                return true
            }
        }
        return super.onTouchEvent(e)
    }
}
