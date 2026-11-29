package vn.khachung.scan

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Làm phẳng trang giấy bị cong / vênh dựa trên dòng chữ.
 *
 * Ý tưởng: trên trang phẳng, các dòng chữ nằm ngang. Chia ảnh thành các dải dọc, đo
 * "hồ sơ mực" theo chiều cao của từng dải và so khớp với dải bên cạnh để biết dòng chữ
 * bị lệch lên/xuống bao nhiêu → dựng trường dịch chuyển mượt (đa thức bậc 3) → kéo thẳng.
 */
object Dewarp {

    private const val NS = 16   // số dải dọc
    private const val NB = 6    // số băng ngang (cho phép độ cong thay đổi từ trên xuống dưới)

    fun apply(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 200 || h < 200) return src

        // 1. Ảnh nhỏ để ước lượng (đã làm sạch nền → mực rõ ràng)
        val s = 800f / max(w, h)
        val sw = max(64, (w * s).toInt())
        val sh = max(64, (h * s).toInt())
        val small0 = Bitmap.createScaledBitmap(src, sw, sh, true)
        val small = Enhance.process(small0, Enhance.Params(Enhance.Mode.GRAY, 100, 0, 0))
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        if (small !== small0) small.recycle()
        if (small0 !== src) small0.recycle()

        val g = IntArray(px.size) { px[it] and 255 }
        var mean = 0.0
        for (v in g) mean += v
        mean /= g.size
        var varSum = 0.0
        for (v in g) varSum += (v - mean) * (v - mean)
        val std = sqrt(varSum / g.size)
        val thr = min(mean - 0.5 * std, 170.0)

        // 2. Hồ sơ mực của từng dải dọc
        val stripW = sw / NS
        val prof = Array(NS) { DoubleArray(sh) }
        for (st in 0 until NS) {
            val x0 = st * stripW
            val x1 = if (st == NS - 1) sw else x0 + stripW
            for (y in 0 until sh) {
                var c = 0
                val row = y * sw
                for (x in x0 until x1) if (g[row + x] < thr) c++
                prof[st][y] = c.toDouble()
            }
            // làm mượt 3 điểm
            val p = prof[st]
            val tmp = p.copyOf()
            for (y in 1 until sh - 1) p[y] = (tmp[y - 1] + tmp[y] + tmp[y + 1]) / 3.0
        }

        // 3. So khớp dải kề nhau, cộng dồn độ lệch từ dải giữa ra hai bên
        val bandH = sh / NB
        val maxAcc = sh / 10.0
        val shift = Array(NS) { DoubleArray(NB) }
        val center = NS / 2
        for (b in 0 until NB) {
            val y0 = max(0, b * bandH - bandH / 2)
            val y1 = min(sh, (b + 1) * bandH + bandH / 2)
            for (dir in intArrayOf(1, -1)) {
                var acc = 0.0
                var cur = center
                while (cur + dir in 0 until NS) {
                    val nxt = cur + dir
                    val off = acc.roundToInt()
                    val r0 = max(0, y0 + off)
                    val r1 = min(sh, y1 + off)
                    var best = 0
                    var bestV = -1e18
                    if (r1 - r0 >= 10) {
                        val ref = prof[cur]
                        var refMean = 0.0
                        for (y in r0 until r1) refMean += ref[y]
                        refMean /= (r1 - r0)
                        for (dd in -6..6) {
                            val a0 = r0 + dd
                            if (a0 < 0) continue
                            val len = min(r1 - r0, sh - a0)
                            if (len < 10) continue
                            var curMean = 0.0
                            for (k in 0 until len) curMean += prof[nxt][a0 + k]
                            curMean /= len
                            var v = 0.0
                            for (k in 0 until len) v += (ref[r0 + k] - refMean) * (prof[nxt][a0 + k] - curMean)
                            if (v > bestV) { bestV = v; best = dd }
                        }
                        // độ tin cậy
                        var e1 = 0.0; var e2 = 0.0
                        for (y in r0 until r1) { e1 += ref[y] * ref[y]; e2 += prof[nxt][y] * prof[nxt][y] }
                        val q = bestV / (sqrt(e1 * e2) + 1e-9)
                        if (q < 0.3) best = 0
                    }
                    acc = (acc + best).coerceIn(-maxAcc, maxAcc)
                    shift[nxt][b] = acc
                    cur = nxt
                }
            }
        }

        // 4. Làm mượt theo chiều ngang bằng đa thức bậc 3
        val xs = DoubleArray(NS) { (it + 0.5) * stripW }
        val coef = Array(NB) { b -> polyfit3(xs, DoubleArray(NS) { shift[it][b] }) }
        var maxShift = 0.0
        for (b in 0 until NB) for (x in xs) maxShift = max(maxShift, abs(poly(coef[b], x)))
        if (maxShift < 1.5) return src     // trang đã phẳng

        // 5. Trường dịch chuyển ở độ phân giải gốc
        val inv = 1.0 / s
        val bandVals = Array(NB) { b -> FloatArray(w) { x -> (poly(coef[b], x * s.toDouble()) * inv).toFloat() } }
        val bandY = DoubleArray(NB) { (it + 0.5) * bandH * inv }

        val srcPx = IntArray(w * h)
        src.getPixels(srcPx, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        for (y in 0 until h) {
            // nội suy tuyến tính giữa 2 băng
            var j = 0
            while (j < NB - 2 && y > bandY[j + 1]) j++
            val t = ((y - bandY[j]) / (bandY[j + 1] - bandY[j])).coerceIn(0.0, 1.0).toFloat()
            val a = bandVals[j]
            val bb = bandVals[j + 1]
            val row = y * w
            for (x in 0 until w) {
                val sy = y + a[x] * (1f - t) + bb[x] * t
                val yf = sy.coerceIn(0f, (h - 1).toFloat())
                val yi = yf.toInt()
                val y2 = min(h - 1, yi + 1)
                val f = ((yf - yi) * 256).toInt()
                val c1 = srcPx[yi * w + x]
                val c2 = srcPx[y2 * w + x]
                val r = (((c1 shr 16) and 255) * (256 - f) + ((c2 shr 16) and 255) * f) shr 8
                val gg = (((c1 shr 8) and 255) * (256 - f) + ((c2 shr 8) and 255) * f) shr 8
                val bl = ((c1 and 255) * (256 - f) + (c2 and 255) * f) shr 8
                out[row + x] = (0xFF shl 24) or (r shl 16) or (gg shl 8) or bl
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun poly(c: DoubleArray, x: Double) = c[0] + x * (c[1] + x * (c[2] + x * c[3]))

    /** Bình phương tối thiểu bậc 3 (chuẩn hóa x để ổn định số). */
    private fun polyfit3(xs: DoubleArray, ys: DoubleArray): DoubleArray {
        val sc = xs.maxOrNull() ?: 1.0
        val m = Array(4) { DoubleArray(5) }
        for (i in xs.indices) {
            val x = xs[i] / sc
            val pw = doubleArrayOf(1.0, x, x * x, x * x * x)
            for (r in 0 until 4) {
                for (c in 0 until 4) m[r][c] += pw[r] * pw[c]
                m[r][4] += pw[r] * ys[i]
            }
        }
        // Gauss
        for (col in 0 until 4) {
            var piv = col
            for (r in col + 1 until 4) if (abs(m[r][col]) > abs(m[piv][col])) piv = r
            val t = m[col]; m[col] = m[piv]; m[piv] = t
            val d = m[col][col]
            if (abs(d) < 1e-12) return DoubleArray(4)
            for (c in col until 5) m[col][c] /= d
            for (r in 0 until 4) if (r != col) {
                val f = m[r][col]
                for (c in col until 5) m[r][c] -= f * m[col][c]
            }
        }
        val a = DoubleArray(4) { m[it][4] }
        // đổi lại về thang x gốc
        return doubleArrayOf(a[0], a[1] / sc, a[2] / (sc * sc), a[3] / (sc * sc * sc))
    }
}
