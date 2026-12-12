package vn.khachung.ket

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/**
 * Cấp tệp tạm cho app khác:
 *  - cam/  : camera ghi ảnh/video vừa chụp thẳng vào đây (không vào Thư viện ảnh), app mã hoá rồi xoá ngay.
 *  - out/  : bản giải mã để chia sẻ (Zalo...), tự xoá sau 15 phút.
 *  - view/ : bản giải mã để xem video/PDF/mở bằng app khác, xoá khi khoá két.
 * Địa chỉ giữ đúng tên tệp gốc: content://vn.khachung.ket.tmp/out/<mã>/<tên tệp>
 */
class TempProvider : ContentProvider() {

    companion object {
        const val AUTH = "vn.khachung.ket.tmp"

        fun root(c: Context) = File(c.cacheDir, "tmp")

        fun newFile(c: Context, kind: String, name: String): File {
            val dir = File(File(root(c), kind), Crypto.hex(Crypto.random(8)))
            dir.mkdirs()
            return File(dir, safeName(name))
        }

        fun safeName(n: String): String {
            val s = n.replace('/', '_').replace('\\', '_').replace("\u0000", "").trim()
            return if (s.isEmpty() || s == "." || s == "..") "tep" else s
        }

        fun uriFor(c: Context, f: File): Uri {
            val rel = f.canonicalPath.removePrefix(root(c).canonicalPath + "/")
            val b = Uri.Builder().scheme("content").authority(AUTH)
            rel.split('/').forEach { b.appendPath(it) }
            return b.build()
        }

        fun wipe(c: Context, kind: String) {
            File(root(c), kind).deleteRecursively()
        }

        /** Xoá tệp tạm cũ (chia sẻ quá 15 phút, tệp xem/camera bỏ dở). */
        fun wipeOld(c: Context) {
            val now = System.currentTimeMillis()
            File(root(c), "view").deleteRecursively()
            File(root(c), "out").listFiles()?.forEach {
                if (now - it.lastModified() > 15 * 60_000L) it.deleteRecursively()
            }
            File(root(c), "cam").listFiles()?.forEach {
                if (now - it.lastModified() > 24 * 3600_000L) it.deleteRecursively()
            }
        }
    }

    private fun fileOf(uri: Uri): File {
        val ctx = context ?: throw FileNotFoundException()
        val segs = uri.pathSegments
        if (segs.size != 3 || segs[0] !in setOf("cam", "out", "view")) throw FileNotFoundException(uri.toString())
        val f = File(File(File(root(ctx), segs[0]), segs[1]), segs[2])
        if (!f.canonicalPath.startsWith(root(ctx).canonicalPath + "/")) throw FileNotFoundException()
        return f
    }

    override fun onCreate() = true

    override fun getType(uri: Uri): String {
        val name = uri.lastPathSegment ?: return "application/octet-stream"
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val f = fileOf(uri)
        val writable = mode.contains('w')
        if (writable && uri.pathSegments[0] != "cam") throw SecurityException("Chỉ đọc")
        if (writable) {
            f.parentFile?.mkdirs()
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode))
        }
        if (!f.exists()) throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor {
        val f = fileOf(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val c = MatrixCursor(cols)
        c.addRow(cols.map {
            when (it) {
                OpenableColumns.DISPLAY_NAME -> f.name
                OpenableColumns.SIZE -> f.length()
                else -> null
            }
        }.toTypedArray())
        return c
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
