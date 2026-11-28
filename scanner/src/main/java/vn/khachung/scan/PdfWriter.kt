package vn.khachung.scan

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Locale

/**
 * Ghi PDF nhúng trực tiếp ảnh JPEG (DCTDecode) → file nhỏ gọn, giữ đúng màu.
 * Mỗi trang rộng bằng khổ A4 (595pt dọc / 842pt ngang), chiều cao theo tỉ lệ ảnh.
 */
object PdfWriter {

    class Page(val jpeg: ByteArray, val width: Int, val height: Int)

    private class CountingStream(val out: OutputStream) : OutputStream() {
        var count = 0L
        override fun write(b: Int) { out.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
        override fun flush() = out.flush()
        override fun close() = out.close()
    }

    fun write(file: File, pages: List<Page>) = write(FileOutputStream(file), pages)

    fun write(output: OutputStream, pages: List<Page>) {
        val n = pages.size
        val totalObjs = 2 + n * 3           // 1 catalog, 2 pages, mỗi trang 3 obj
        val offsets = LongArray(totalObjs + 1)
        CountingStream(BufferedOutputStream(output)).use { s ->
            fun w(str: String) = s.write(str.toByteArray(Charsets.ISO_8859_1))
            s.write("%PDF-1.4\n%".toByteArray(Charsets.ISO_8859_1))
            s.write(byteArrayOf(0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))

            offsets[1] = s.count
            w("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")

            offsets[2] = s.count
            val kids = (0 until n).joinToString(" ") { "${3 + it * 3} 0 R" }
            w("2 0 obj\n<< /Type /Pages /Kids [$kids] /Count $n >>\nendobj\n")

            for ((i, p) in pages.withIndex()) {
                val pageObj = 3 + i * 3
                val contObj = pageObj + 1
                val imgObj = pageObj + 2
                val pw = if (p.width > p.height) 842.0 else 595.0
                val ph = pw * p.height / p.width
                val wS = String.format(Locale.US, "%.2f", pw)
                val hS = String.format(Locale.US, "%.2f", ph)

                offsets[pageObj] = s.count
                w("$pageObj 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $wS $hS] " +
                        "/Resources << /XObject << /Im0 $imgObj 0 R >> >> /Contents $contObj 0 R >>\nendobj\n")

                val content = "q $wS 0 0 $hS 0 0 cm /Im0 Do Q"
                offsets[contObj] = s.count
                w("$contObj 0 obj\n<< /Length ${content.length} >>\nstream\n$content\nendstream\nendobj\n")

                offsets[imgObj] = s.count
                w("$imgObj 0 obj\n<< /Type /XObject /Subtype /Image /Width ${p.width} /Height ${p.height} " +
                        "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${p.jpeg.size} >>\nstream\n")
                s.write(p.jpeg)
                w("\nendstream\nendobj\n")
            }

            val xref = s.count
            val sb = StringBuilder()
            sb.append("xref\n0 ${totalObjs + 1}\n")
            sb.append("0000000000 65535 f \n")
            for (k in 1..totalObjs) sb.append(String.format(Locale.US, "%010d 00000 n \n", offsets[k]))
            sb.append("trailer\n<< /Size ${totalObjs + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
            w(sb.toString())
        }
    }
}
