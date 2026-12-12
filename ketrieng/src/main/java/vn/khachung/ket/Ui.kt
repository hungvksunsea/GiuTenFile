package vn.khachung.ket

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

object C {
    const val PRIMARY = 0xFF0F3D3E.toInt()
    const val ACCENT = 0xFFE8D5A8.toInt()
    const val BG = 0xFFF6F4EF.toInt()
    const val TEXT = 0xFF1F2933.toInt()
    const val MUTED = 0xFF6B7280.toInt()
    const val DANGER = 0xFFB42318.toInt()
}

val bg = Executors.newSingleThreadExecutor()

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun round(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = radius
    if (stroke > 0) setStroke(stroke, strokeColor)
}

fun Context.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

fun Context.btn(text: String, filled: Boolean = false, onClick: () -> Unit): Button =
    Button(this).apply {
        this.text = text
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(if (filled) Color.WHITE else C.PRIMARY)
        background = round(if (filled) C.PRIMARY else Color.TRANSPARENT, dp(10).toFloat(), if (filled) 0 else dp(1), C.PRIMARY)
        stateListAnimator = null
        setPadding(dp(12), 0, dp(12), 0)
        minHeight = dp(44); minimumHeight = dp(44)
        setOnClickListener { onClick() }
    }

fun Context.label(text: String, sp: Float = 14f, color: Int = C.TEXT, bold: Boolean = false) = TextView(this).apply {
    this.text = text
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    setTextColor(color)
    if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
}

fun fmtSize(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> String.format(Locale.US, "%.0f KB", b / 1024.0)
    b < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", b / 1048576.0)
    else -> String.format(Locale.US, "%.2f GB", b / 1073741824.0)
}

fun fmtDate(ms: Long): String = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(Date(ms))

fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

/** Hộp thoại nhập chữ. */
fun Activity.ask(title: String, hint: String, initial: String = "", password: Boolean = false,
                 numeric: Boolean = false, onOk: (String) -> Unit) {
    val e = EditText(this).apply {
        setText(initial); this.hint = hint; setSelection(initial.length)
        inputType = when {
            numeric && password -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else -> InputType.TYPE_CLASS_TEXT
        }
    }
    val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e) }
    AlertDialog.Builder(this).setTitle(title).setView(box)
        .setPositiveButton("OK") { _, _ -> onOk(e.text.toString()) }
        .setNegativeButton("Huỷ", null).show()
}

/** Chạy việc nặng ở nền với hộp tiến trình. */
class Work(private val act: Activity, title: String) {
    private val msg = act.label("Đang xử lý…", 14f, C.MUTED)
    private val dlg: AlertDialog

    init {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(act.dp(24), act.dp(12), act.dp(24), act.dp(8))
            addView(ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true })
            addView(msg)
        }
        dlg = AlertDialog.Builder(act).setTitle(title).setView(box).setCancelable(false).show()
    }

    fun say(s: String) = act.runOnUiThread { msg.text = s }

    fun <T> run(task: (Work) -> T, done: (T) -> Unit) {
        bg.execute {
            val r = try { Result.success(task(this)) } catch (t: Throwable) { Result.failure(t) }
            act.runOnUiThread {
                try { dlg.dismiss() } catch (_: Exception) {}
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                r.onSuccess(done).onFailure {
                    AlertDialog.Builder(act).setTitle("Có lỗi")
                        .setMessage(it.message ?: it.javaClass.simpleName)
                        .setPositiveButton("OK", null).show()
                }
            }
        }
    }
}

/** Ô vuông trong lưới. */
class SquareFrame(c: Context) : FrameLayout(c) {
    override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, w)
}

/** Ảnh phóng to/thu nhỏ bằng 2 ngón, chạm đúp để phóng, vuốt ngang để sang ảnh khác. */
class ZoomImageView(c: Context) : ImageView(c) {
    var onSwipe: ((Int) -> Unit)? = null
    var onTap: (() -> Unit)? = null

    private val m = Matrix()
    private var base = 1f
    private val vals = FloatArray(9)

    init {
        scaleType = ScaleType.MATRIX
        setBackgroundColor(Color.BLACK)
    }

    private fun curScale(): Float { m.getValues(vals); return vals[Matrix.MSCALE_X] }
    private val zoomed get() = curScale() > base * 1.02f

    fun reset() {
        val d = drawable ?: return
        if (width == 0 || height == 0) return
        val dw = d.intrinsicWidth.toFloat(); val dh = d.intrinsicHeight.toFloat()
        base = minOf(width / dw, height / dh)
        m.reset()
        m.postScale(base, base)
        m.postTranslate((width - dw * base) / 2f, (height - dh * base) / 2f)
        imageMatrix = m
    }

    override fun setImageBitmap(bm: android.graphics.Bitmap?) {
        super.setImageBitmap(bm); post { reset() }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh); reset()
    }

    private fun fix() {
        val d = drawable ?: return
        val r = RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        m.mapRect(r)
        var dx = 0f; var dy = 0f
        if (r.width() <= width) dx = (width - r.width()) / 2f - r.left
        else if (r.left > 0) dx = -r.left
        else if (r.right < width) dx = width - r.right
        if (r.height() <= height) dy = (height - r.height()) / 2f - r.top
        else if (r.top > 0) dy = -r.top
        else if (r.bottom < height) dy = height - r.bottom
        m.postTranslate(dx, dy)
        imageMatrix = m
    }

    private val sg = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            var f = d.scaleFactor
            val s = curScale()
            if (s * f < base) f = base / s
            if (s * f > base * 8) f = base * 8 / s
            m.postScale(f, f, d.focusX, d.focusY)
            fix(); return true
        }
    })

    private val gd = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { onTap?.invoke(); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (zoomed) reset() else {
                val f = 2.5f
                m.postScale(f, f, e.x, e.y); fix()
            }
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (!zoomed) return false
            m.postTranslate(-dx, -dy); fix(); return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (zoomed || abs(vx) < 600 || abs(vx) < abs(vy) * 1.5f) return false
            onSwipe?.invoke(if (vx < 0) 1 else -1); return true
        }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean {
        sg.onTouchEvent(e)
        if (!sg.isInProgress) gd.onTouchEvent(e)
        if (zoomed) parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }
}

fun View.lp(w: Int, h: Int, weight: Float = 0f) = apply {
    layoutParams = LinearLayout.LayoutParams(w, h, weight)
}

fun gravityCenter() = Gravity.CENTER
