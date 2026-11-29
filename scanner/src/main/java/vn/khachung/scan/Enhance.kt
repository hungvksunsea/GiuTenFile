package vn.khachung.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Xử lý ảnh trang scan.
 *
 * Vì sao chữ ký xanh hay bị thành đen ở app khác: bộ lọc "tài liệu" chuyển sang xám rồi
 * tăng tương phản → mọi nét mực đều thành đen. Chế độ "Màu nét" ở đây chia ảnh cho màu nền
 * giấy (xóa bóng, nền trắng) nhưng GIỮ tỉ lệ màu của mực, rồi làm tươi các nét có màu.
 */
object Enhance {

    enum class Mode(val label: String) {
        ORIGINAL("Gốc"),
        COLOR("Màu nét"),
        GRAY("Độ xám"),
        BW("Đen trắng")
    }

    /** Thông số chỉnh của 1 trang. shadow/sharpen/glare: 0..100 */
    class Params(
        var mode: Mode = Mode.COLOR,
        var shadow: Int = 80,
        var sharpen: Int = 50,
        var glare: Int = 0,
        var flatten: Boolean = true      // tự làm phẳng trang cong / vênh
    ) {
        fun copy() = Params(mode, shadow, sharpen, glare, flatten)
    }

    // ───────────────────────── Đọc ảnh ─────────────────────────

    fun load(ctx: Context, uri: Uri, maxSide: Int): Bitmap? {
        val cr = ctx.contentResolver
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (max(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val longSide = max(bmp.width, bmp.height)
        if (longSide <= maxSide) return bmp
        val s = maxSide.toFloat() / longSide
        val scaled = Bitmap.createScaledBitmap(
            bmp, max(1, (bmp.width * s).toInt()), max(1, (bmp.height * s).toInt()), true
        )
        if (scaled !== bmp) bmp.recycle()
        return scaled
    }

    // ───────────────────────── Xoay & cắt ─────────────────────────

    fun rotate(b: Bitmap, deg: Int): Bitmap {
        val d = ((deg % 360) + 360) % 360
        if (d == 0) return b
        val m = Matrix().apply { postRotate(d.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    /** Cắt + làm thẳng theo tứ giác (TL, TR, BR, BL) tọa độ chuẩn hóa 0..1. */
    fun warp(b: Bitmap, q: FloatArray): Bitmap {
        val w = b.width.toFloat()
        val h = b.height.toFloat()
        val src = FloatArray(8) { i -> q[i] * (if (i % 2 == 0) w else h) }
        val top = hypot(src[2] - src[0], src[3] - src[1])
        val bottom = hypot(src[4] - src[6], src[5] - src[7])
        val left = hypot(src[6] - src[0], src[7] - src[1])
        val right = hypot(src[4] - src[2], src[5] - src[3])
        val ow = max(1, max(top, bottom).toInt())
        val oh = max(1, max(left, right).toInt())
        val dst = floatArrayOf(0f, 0f, ow.toFloat(), 0f, ow.toFloat(), oh.toFloat(), 0f, oh.toFloat())
        val m = Matrix()
        m.setPolyToPoly(src, 0, dst, 0, 4)
        val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    fun isFullQuad(q: FloatArray?): Boolean =
        q == null || (q[0] <= 0.001f && q[1] <= 0.001f && q[2] >= 0.999f && q[3] <= 0.001f &&
                q[4] >= 0.999f && q[5] >= 0.999f && q[6] <= 0.001f && q[7] >= 0.999f)

    /** Xoay tứ giác 90° theo chiều kim đồng hồ (dùng khi xoay trang sau khi đã cắt). */
    fun rotateQuadCw(q: FloatArray): FloatArray {
        // điểm (x,y) → (1-y, x); thứ tự góc dịch theo: TL mới = BL cũ
        val pts = Array(4) { i -> floatArrayOf(1f - q[i * 2 + 1], q[i * 2]) }
        val order = intArrayOf(3, 0, 1, 2)
        return FloatArray(8) { i -> pts[order[i / 2]][i % 2] }
    }

    fun prepare(src: Bitmap, rotation: Int, quad: FloatArray?): Bitmap {
        val r = rotate(src, rotation)
        if (isFullQuad(quad)) return r
        val out = warp(r, quad!!)
        if (r !== src) r.recycle()
        return out
    }

    // ───────────────────────── Bộ lọc ─────────────────────────

    fun process(src: Bitmap, p: Params): Bitmap {
        if (p.mode == Mode.ORIGINAL) return src
        val w = src.width
        val h = src.height
        val n = w * h
        val px = IntArray(n)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val bg = background(src)

        // Màu giấy chuẩn (vùng sáng nhất) và độ sáng nền trung vị
        val samples = ArrayList<Int>()
        var refR = 0; var refG = 0; var refB = 0; var refL = -1
        var i0 = 0
        while (i0 < n) {
            val c = bg[i0]
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            val l = (r * 77 + g * 150 + b * 29) shr 8
            samples.add(l)
            if (l > refL) { refL = l; refR = r; refG = g; refB = b }
            i0 += 13
        }
        samples.sort()
        val medianL = if (samples.isEmpty()) 200 else samples[samples.size / 2]

        val s = p.shadow.coerceIn(0, 100)          // 0: không xóa bóng, 100: xóa hoàn toàn
        val glare = p.glare.coerceIn(0, 100)

        // ── Lượt 1: chia nền (xóa bóng) + khử chói, lưu lại & đo độ đậm của mực ──
        val hist = IntArray(256)
        for (i in 0 until n) {
            val c = px[i]
            val b0 = bg[i]
            val bgR = (b0 shr 16) and 255
            val bgG = (b0 shr 8) and 255
            val bgB = b0 and 255
            val effR = (refR * (100 - s) + bgR * s) / 100
            val effG = (refG * (100 - s) + bgG * s) / 100
            val effB = (refB * (100 - s) + bgB * s) / 100
            var r = norm((c shr 16) and 255, effR)
            var g = norm((c shr 8) and 255, effG)
            var bl = norm(c and 255, effB)
            if (glare > 0) {
                val bgL = (bgR * 77 + bgG * 150 + bgB * 29) shr 8
                val mask = ((bgL - medianL) * 256 / 35).coerceIn(0, 256) * glare / 100
                val f = 256 + mask * 2
                r = 255 - min(255, (255 - r) * f / 256)
                g = 255 - min(255, (255 - g) * f / 256)
                bl = 255 - min(255, (255 - bl) * f / 256)
            }
            px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
            hist[(r * 77 + g * 150 + bl * 29) shr 8]++
        }
        // Điểm đen tự động: 1% điểm ảnh tối nhất → gần đen tuyệt đối (chữ đậm như bản OPPO)
        var acc = 0
        var p1 = 0
        while (p1 < 255 && acc + hist[p1] < n / 100) { acc += hist[p1]; p1++ }
        val black = (p1 + 8).coerceIn(20, 150)

        val lut = when (p.mode) {
            Mode.BW -> levelsLut(max(80, black + 25), 205, 1.8)
            Mode.GRAY -> levelsLut(max(15, black - 8), 226, 1.35)
            else -> levelsLut(black, 220, 1.45)   // white 220: xóa vết mờ, chữ in hằn mặt sau
        }

        // ── Lượt 2: tông màu + giữ/tăng màu mực ──
        for (i in 0 until n) {
            val c = px[i]
            var r = (c shr 16) and 255
            var g = (c shr 8) and 255
            var bl = c and 255
            when (p.mode) {
                Mode.BW, Mode.GRAY -> {
                    val y = lut[(r * 77 + g * 150 + bl * 29) shr 8]
                    px[i] = (0xFF shl 24) or (y shl 16) or (y shl 8) or y
                }
                else -> {
                    r = lut[r]; g = lut[g]; bl = lut[bl]
                    val y = (r * 77 + g * 150 + bl * 29) shr 8
                    val chroma = max(r, max(g, bl)) - min(r, min(g, bl))
                    val k = when {
                        chroma < 14 -> 0      // gần xám → xám trung tính: chữ đen, nền trắng sạch
                        chroma < 30 -> 100    // màu nhạt → giữ nguyên
                        else -> 165           // mực màu (chữ ký xanh, dấu đỏ) → tươi hơn
                    }
                    r = clamp(y + (r - y) * k / 100)
                    g = clamp(y + (g - y) * k / 100)
                    bl = clamp(y + (bl - y) * k / 100)
                    px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
                }
            }
        }

        // ── Làm sạch mép: dải 1,2% sát viền (thường là nền ngoài tờ giấy / góc đen) → trắng ──
        val band = (min(w, h) * 12 / 1000) + 2
        val white = 0xFFFFFFFF.toInt()
        for (y in 0 until h) {
            val row = y * w
            if (y < band || y >= h - band) {
                for (x in 0 until w) px[row + x] = white
            } else {
                for (x in 0 until band) { px[row + x] = white; px[row + w - 1 - x] = white }
            }
        }

        val amount = p.sharpen.coerceIn(0, 100) * 9 / 5
        if (amount > 0) {
            sharpen(px, bg, w, h, amount)
            return Bitmap.createBitmap(bg, w, h, Bitmap.Config.ARGB_8888)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Ảnh dùng cho nhận dạng chữ: xám, tương phản cao. */
    fun forOcr(src: Bitmap): Bitmap = process(src, Params(Mode.GRAY, 90, 40, 30))

    private fun norm(v: Int, b: Int): Int {
        val bb = if (b < 70) 70 else b
        val r = v * 255 / bb
        return if (r > 255) 255 else r
    }

    private fun clamp(v: Int) = if (v < 0) 0 else if (v > 255) 255 else v

    private fun levelsLut(black: Int, white: Int, gamma: Double): IntArray {
        val lut = IntArray(256)
        for (v in 0..255) {
            val t = ((v - black).toDouble() / (white - black)).coerceIn(0.0, 1.0)
            lut[v] = (t.pow(gamma) * 255.0 + 0.5).toInt().coerceIn(0, 255)
        }
        return lut
    }

    /** Ảnh nền giấy: thu nhỏ → lọc max (xóa chữ) → làm mờ → phóng to lại. */
    private fun background(src: Bitmap): IntArray {
        val w = src.width
        val h = src.height
        val sw = max(4, w / 20)
        val sh = max(4, h / 20)
        val small = Bitmap.createScaledBitmap(src, sw, sh, true)
        var a = IntArray(sw * sh)
        small.getPixels(a, 0, sw, 0, 0, sw, sh)
        if (small !== src) small.recycle()
        repeat(2) { a = maxFilter(a, sw, sh) }
        a = boxBlur(a, sw, sh)
        val sb = Bitmap.createBitmap(a, sw, sh, Bitmap.Config.ARGB_8888)
        val big = Bitmap.createScaledBitmap(sb, w, h, true)
        sb.recycle()
        val out = IntArray(w * h)
        big.getPixels(out, 0, w, 0, 0, w, h)
        big.recycle()
        return out
    }

    private fun maxFilter(a: IntArray, w: Int, h: Int): IntArray {
        val o = IntArray(a.size)
        for (y in 0 until h) for (x in 0 until w) {
            var mr = 0; var mg = 0; var mb = 0
            for (dy in -1..1) {
                val yy = (y + dy).coerceIn(0, h - 1)
                for (dx in -1..1) {
                    val c = a[yy * w + (x + dx).coerceIn(0, w - 1)]
                    mr = max(mr, (c shr 16) and 255)
                    mg = max(mg, (c shr 8) and 255)
                    mb = max(mb, c and 255)
                }
            }
            o[y * w + x] = (0xFF shl 24) or (mr shl 16) or (mg shl 8) or mb
        }
        return o
    }

    private fun boxBlur(a: IntArray, w: Int, h: Int): IntArray {
        val o = IntArray(a.size)
        for (y in 0 until h) for (x in 0 until w) {
            var sr = 0; var sg = 0; var sb = 0
            for (dy in -1..1) {
                val yy = (y + dy).coerceIn(0, h - 1)
                for (dx in -1..1) {
                    val c = a[yy * w + (x + dx).coerceIn(0, w - 1)]
                    sr += (c shr 16) and 255
                    sg += (c shr 8) and 255
                    sb += c and 255
                }
            }
            o[y * w + x] = (0xFF shl 24) or ((sr / 9) shl 16) or ((sg / 9) shl 8) or (sb / 9)
        }
        return o
    }

    private fun sharpen(src: IntArray, dst: IntArray, w: Int, h: Int, amount: Int) {
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1) {
                    dst[i] = src[i]
                    continue
                }
                var sr = 0; var sg = 0; var sb = 0
                for (dy in -1..1) {
                    val row = (y + dy) * w + x
                    for (dx in -1..1) {
                        val c = src[row + dx]
                        sr += (c shr 16) and 255
                        sg += (c shr 8) and 255
                        sb += c and 255
                    }
                }
                val c = src[i]
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                val b = c and 255
                dst[i] = (0xFF shl 24) or
                        (clamp(r + (r - sr / 9) * amount / 100) shl 16) or
                        (clamp(g + (g - sg / 9) * amount / 100) shl 8) or
                        clamp(b + (b - sb / 9) * amount / 100)
            }
        }
    }
}
