package vn.hungvk.dichnhanh

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.Toast

/**
 * Lớp phủ toàn màn hình: vẽ bản dịch tiếng Việt đè đúng vị trí chữ gốc.
 * Chạm 1 lần = đóng; Nhấn giữ = sao chép toàn bộ bản dịch; Chạm 2 lần = ẩn/hiện để xem chữ gốc.
 */
@SuppressLint("ViewConstructor")
class TranslationOverlayView(
    context: Context,
    private val blocks: List<TextBlock>,
    private val onClose: () -> Unit,
) : View(context) {

    private val density = resources.displayMetrics.density
    private val scaled = resources.displayMetrics.scaledDensity
    private val pad = 3 * density
    private val radius = 6 * density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF7FFFDE7.toInt() }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFA000.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.2f * density
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF111111.toInt() }
    private val hintPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt(); textSize = 13 * scaled; textAlign = Paint.Align.CENTER
    }
    private val hintBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC000000.toInt() }

    private var layouts: List<Pair<RectF, StaticLayout>>? = null
    private var hidden = false
    private val loc = IntArray(2)

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { onClose(); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean { hidden = !hidden; invalidate(); return true }
        override fun onLongPress(e: MotionEvent) {
            val all = blocks.joinToString("\n") { it.text }
            context.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("Bản dịch", all))
            Toast.makeText(context, "Đã sao chép bản dịch", Toast.LENGTH_SHORT).show()
        }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = gestures.onTouchEvent(event)

    private fun buildLayouts(): List<Pair<RectF, StaticLayout>> = blocks.map { b ->
        val innerW = maxOf(b.rect.width(), (60 * density).toInt()) - (2 * pad).toInt()
        val innerH = b.rect.height() - 2 * pad
        var size = (b.lineHeight * 0.78f).coerceIn(10 * scaled, 24 * scaled)
        var layout: StaticLayout
        while (true) {
            textPaint.textSize = size
            layout = StaticLayout.Builder.obtain(b.text, 0, b.text.length, TextPaint(textPaint), innerW)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setLineSpacing(0f, 1f)
                .build()
            if (layout.height <= innerH || size <= 9 * scaled) break
            size -= 0.5f * scaled
        }
        val rect = RectF(
            b.rect.left.toFloat(),
            b.rect.top.toFloat(),
            b.rect.left + innerW + 2 * pad,
            b.rect.top + maxOf(b.rect.height().toFloat(), layout.height + 2 * pad)
        )
        rect to layout
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Toạ độ OCR là toạ độ màn hình thật -> bù vị trí cửa sổ lớp phủ
        getLocationOnScreen(loc)
        if (!hidden) {
            canvas.save()
            canvas.translate(-loc[0].toFloat(), -loc[1].toFloat())
            canvas.drawColor(0x26000000)
            val ls = layouts ?: buildLayouts().also { layouts = it }
            for ((r, l) in ls) {
                canvas.drawRoundRect(r, radius, radius, bgPaint)
                canvas.drawRoundRect(r, radius, radius, borderPaint)
                canvas.save()
                canvas.translate(r.left + pad, r.top + pad)
                l.draw(canvas)
                canvas.restore()
            }
            canvas.restore()
        }
        val hint = if (hidden) "Chạm 2 lần: hiện lại bản dịch" else "Chạm: đóng • Chạm 2 lần: xem bản gốc • Giữ: sao chép"
        val y = height - 48 * density
        val w = hintPaint.measureText(hint) + 24 * density
        canvas.drawRoundRect(
            RectF(width / 2f - w / 2, y - 22 * density, width / 2f + w / 2, y + 10 * density),
            16 * density, 16 * density, hintBg
        )
        canvas.drawText(hint, width / 2f, y, hintPaint)
    }
}
