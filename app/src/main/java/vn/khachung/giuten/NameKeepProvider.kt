package vn.khachung.giuten

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/**
 * ContentProvider "giữ tên".
 *
 * Nguyên nhân Zalo hiển thị sai tên: app nhận file chỉ có một content:// URI,
 * nó phải tự đoán tên từ (1) cột DISPLAY_NAME, (2) cột _data, hoặc (3) đoạn cuối URI.
 * Nhiều trình quản lý file (và cả MediaStore) trả URI dạng .../file/1000012345 nên
 * Zalo lấy số ID làm tên. Provider này bảo đảm CẢ BA nguồn đều trả đúng tên thật:
 *
 *   content://vn.khachung.giuten.namekeep/f/storage/emulated/0/Download/Hợp đồng thuê.pdf
 *                                                                     └── đoạn cuối = tên thật
 */
class NameKeepProvider : ContentProvider() {

    companion object {
        private const val MODE_NORMAL = "f"   // giữ MIME gốc
        private const val MODE_DOCUMENT = "d" // ép dạng tài liệu (ảnh/video không bị Zalo nén)
        const val OCTET = "application/octet-stream"

        fun authority(ctx: Context): String = ctx.packageName + ".namekeep"

        fun uriFor(ctx: Context, file: File, asDocument: Boolean): Uri {
            val b = Uri.Builder()
                .scheme("content")
                .authority(authority(ctx))
                .appendPath(if (asDocument) MODE_DOCUMENT else MODE_NORMAL)
            file.absolutePath.split('/').filter { it.isNotEmpty() }.forEach { b.appendPath(it) }
            return b.build()
        }

        fun mimeOf(name: String): String {
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext.isEmpty()) return OCTET
            return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: OCTET
        }

        fun isMedia(mime: String): Boolean =
            mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("audio/")
    }

    override fun onCreate(): Boolean = true

    private fun resolve(uri: Uri): Pair<File, Boolean> {
        val segs = uri.pathSegments
        if (segs.size < 2) throw FileNotFoundException("URI không hợp lệ")
        val asDoc = when (segs[0]) {
            MODE_DOCUMENT -> true
            MODE_NORMAL -> false
            else -> throw FileNotFoundException("URI không hợp lệ")
        }
        val file = File("/" + segs.drop(1).joinToString("/")).canonicalFile
        if (!isAllowed(file)) throw SecurityException("Không được phép truy cập")
        if (!file.isFile) throw FileNotFoundException("Không tìm thấy file")
        return Pair(file, asDoc)
    }

    /** Chỉ phục vụ file trong bộ nhớ dùng chung / thẻ nhớ và thư mục cache của app. */
    private fun isAllowed(f: File): Boolean {
        val ctx = context ?: return false
        val p = f.path
        val roots = mutableListOf("/storage/", ctx.cacheDir.canonicalPath + "/")
        ctx.externalCacheDir?.let { roots.add(it.canonicalPath + "/") }
        if (p.contains("/Android/data/") && !p.startsWith(ctx.cacheDir.canonicalPath)) {
            val own = ctx.externalCacheDir?.canonicalPath
            if (own == null || !p.startsWith(own)) return false
        }
        return roots.any { p.startsWith(it) }
    }

    private fun mimeFor(file: File, asDoc: Boolean): String =
        if (asDoc) OCTET else mimeOf(file.name)

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val (file, asDoc) = resolve(uri)
        val ctx = context!!
        val exposeData = Prefs.exposeData(ctx)

        val requested: Array<out String> = projection ?: buildList {
            add(OpenableColumns.DISPLAY_NAME)
            add(OpenableColumns.SIZE)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            if (exposeData) add(MediaStore.MediaColumns.DATA)
        }.toTypedArray()

        val cols = ArrayList<String>()
        val values = ArrayList<Any?>()
        for (c in requested) {
            val v: Any? = when (c) {
                OpenableColumns.DISPLAY_NAME -> file.name
                MediaStore.MediaColumns.TITLE -> file.name
                OpenableColumns.SIZE -> file.length()
                MediaStore.MediaColumns.MIME_TYPE -> mimeFor(file, asDoc)
                MediaStore.MediaColumns.DATE_MODIFIED -> file.lastModified() / 1000
                MediaStore.MediaColumns.DATA -> {
                    if (!exposeData) continue
                    file.absolutePath
                }
                else -> continue
            }
            cols.add(c)
            values.add(v)
        }
        val cursor = MatrixCursor(cols.toTypedArray(), 1)
        cursor.addRow(values.toTypedArray())
        return cursor
    }

    override fun getType(uri: Uri): String? = try {
        val (file, asDoc) = resolve(uri)
        mimeFor(file, asDoc)
    } catch (e: Exception) {
        null
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode.contains('w') || mode.contains('a') || mode.contains('t')) {
            throw SecurityException("Chỉ cho phép đọc")
        }
        val (file, _) = resolve(uri)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException()

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = throw UnsupportedOperationException()
}
