package vn.khachung.giuten

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Bộ lọc làm đẹp trang scan.
 *
 * Vì sao chữ ký xanh hay bị thành đen ở các app scan khác: bộ lọc "tăng cường/tài liệu"
 * thường chuyển ảnh sang xám rồi tăng tương phản → mọi nét mực (xanh, đỏ) đều thành đen.
 *
 * Bộ lọc "Màu nét" ở đây:
 *  1. Ước lượng màu nền giấy (kể cả bóng đổ) rồi CHIA cho nền → giấy trắng tinh, mất bóng,
 *     nhưng tỉ lệ màu của mực được giữ nguyên.
 *  2. Kéo mức đen/trắng + gamma → chữ đậm, nền sạch.
 *  3. Điểm ảnh gần xám → đưa về xám trung tính (chữ đen sạch, không ám màu);
 *     điểm ảnh có màu rõ (mực xanh, dấu đỏ) → TĂNG độ bão hòa để màu tươi hơn.
 *  4. Làm nét (unsharp mask).
 */
object Enhance {

    enum class Mode(val label: String) {
        COLOR("🎨 Màu nét"),
        ORIGINAL("📷 Gốc"),
        BW("⚫ Đen trắng")
    }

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

    fun process(src: Bitmap, mode: Mode): Bitmap {
        if (mode == Mode.ORIGINAL) return src
        val w = src.width
        val h = src.height
        val n = w * h
        val px = IntArray(n)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val bg = background(src)

        val lut = if (mode == Mode.BW) levelsLut(80, 210, 1.7) else levelsLut(28, 232, 1.35)

        for (i in 0 until n) {
            val c = px[i]
            val b = bg[i]
            var r = norm((c shr 16) and 255, (b shr 16) and 255)
            var g = norm((c shr 8) and 255, (b shr 8) and 255)
            var bl = norm(c and 255, b and 255)

            if (mode == Mode.BW) {
                val y = lut[(r * 77 + g * 150 + bl * 29) shr 8]
                px[i] = (0xFF shl 24) or (y shl 16) or (y shl 8) or y
            } else {
                r = lut[r]; g = lut[g]; bl = lut[bl]
                val y = (r * 77 + g * 150 + bl * 29) shr 8
                val chroma = max(r, max(g, bl)) - min(r, min(g, bl))
                val k = when {
                    chroma < 14 -> 0      // gần xám → xám trung tính (chữ đen, nền trắng sạch)
                    chroma < 30 -> 100    // màu nhạt → giữ nguyên
                    else -> 165           // mực màu rõ (chữ ký xanh, dấu đỏ) → tươi hơn
                }
                r = clamp(y + (r - y) * k / 100)
                g = clamp(y + (g - y) * k / 100)
                bl = clamp(y + (bl - y) * k / 100)
                px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
            }
        }
        // Làm nét: ghi kết quả vào bg (tái sử dụng bộ nhớ)
        sharpen(px, bg, w, h, if (mode == Mode.BW) 70 else 60)
        return Bitmap.createBitmap(bg, w, h, Bitmap.Config.ARGB_8888)
    }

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
                val nr = clamp(r + (r - sr / 9) * amount / 100)
                val ng = clamp(g + (g - sg / 9) * amount / 100)
                val nb = clamp(b + (b - sb / 9) * amount / 100)
                dst[i] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
    }
}
