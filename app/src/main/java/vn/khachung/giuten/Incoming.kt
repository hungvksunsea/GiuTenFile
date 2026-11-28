package vn.khachung.giuten

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File

/** Xử lý file nhận từ app khác / từ bộ chọn file hệ thống: tìm TÊN THẬT rồi chép ra cache. */
object Incoming {

    class Item(val uri: Uri?, val source: File?, var name: String, val size: Long)

    fun fromFile(f: File) = Item(null, f, f.name, f.length())

    fun fromUri(ctx: Context, uri: Uri): Item {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val f = File(uri.path ?: "")
            return Item(uri, null, f.name.ifBlank { "file" }, f.length())
        }

        var display: String? = null
        var dataPath: String? = null
        var size = -1L

        fun readCursor(projection: Array<String>?) {
            ctx.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val iName = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (iName >= 0 && !c.isNull(iName)) display = c.getString(iName)
                    val iData = c.getColumnIndex(MediaStore.MediaColumns.DATA)
                    if (iData >= 0 && !c.isNull(iData)) dataPath = c.getString(iData)
                    val iSize = c.getColumnIndex(OpenableColumns.SIZE)
                    if (iSize >= 0 && !c.isNull(iSize)) size = c.getLong(iSize)
                }
            }
        }

        try {
            readCursor(null)
        } catch (e: Exception) {
            try {
                readCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
            } catch (_: Exception) {
            }
        }

        // Ưu tiên tên trên đĩa (_data) vì đó là tên gốc tuyệt đối; sau đó DISPLAY_NAME; cuối cùng đoạn cuối URI
        val candidates = listOfNotNull(
            dataPath?.substringAfterLast('/')?.takeIf { it.isNotBlank() },
            display?.takeIf { it.isNotBlank() },
            uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.takeIf { it.isNotBlank() }
        )
        var name = candidates.firstOrNull { it.contains('.') } ?: candidates.firstOrNull() ?: "file"

        if (!name.contains('.')) {
            val mime = try { ctx.contentResolver.getType(uri) } catch (e: Exception) { null }
            val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
            if (ext != null) name = "$name.$ext"
        }
        return Item(uri, null, name, size)
    }

    /** Bỏ ký tự cấm (Android + Windows, để người nhận dùng Zalo PC mở được). Giữ nguyên tiếng Việt. */
    fun sanitize(n: String): String {
        val cleaned = n.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").trim().trimEnd('.')
        return cleaned.ifEmpty { "file" }
    }

    private fun unique(name: String, used: MutableSet<String>): String {
        if (used.add(name.lowercase())) return name
        val base = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        var i = 2
        while (true) {
            val candidate = "$base ($i)$ext"
            if (used.add(candidate.lowercase())) return candidate
            i++
        }
    }

    /**
     * Trả về danh sách File sẵn sàng gửi.
     * File cục bộ không đổi tên → gửi trực tiếp (không tốn bộ nhớ).
     * Còn lại → chép vào cache với đúng tên đã chọn.
     */
    fun prepare(ctx: Context, items: List<Item>): List<File> {
        val dir = File(tempRoot(ctx), System.currentTimeMillis().toString())
        val used = HashSet<String>()
        val result = ArrayList<File>()
        for (it in items) {
            val target = unique(sanitize(it.name), used)
            val src = it.source
            if (src != null && src.name == target && src.canRead()) {
                result.add(src)
                continue
            }
            dir.mkdirs()
            val out = File(dir, target)
            if (src != null) {
                src.inputStream().use { input -> out.outputStream().use { o -> input.copyTo(o) } }
            } else {
                val uri = it.uri ?: continue
                val input = ctx.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Không đọc được: ${it.name}")
                input.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            }
            result.add(out)
        }
        return result
    }

    /**
     * Nơi chứa bản sao tạm (file đổi tên / file nhận từ app khác).
     * Chế độ đường dẫn trực tiếp: đặt ở bộ nhớ chung để Zalo đọc thẳng được.
     */
    fun tempRoot(ctx: Context): File =
        if (Prefs.directPath(ctx) && ShareHelper.hasAllFiles(ctx)) publicTemp()
        else File(ctx.cacheDir, "out")

    private fun publicTemp() = File(
        android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
        "GiuTenFile_tam"
    )

    /** Xóa bản sao tạm cũ hơn 24 giờ. */
    fun cleanOld(ctx: Context) {
        val now = System.currentTimeMillis()
        val dirs = mutableListOf(File(ctx.cacheDir, "out"))
        if (ShareHelper.hasAllFiles(ctx)) dirs.add(publicTemp())
        for (d in dirs) {
            d.listFiles()?.forEach {
                if (now - it.lastModified() > 24L * 3600 * 1000) it.deleteRecursively()
            }
        }
    }

    fun humanSize(bytes: Long): String {
        if (bytes < 0) return ""
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var v = bytes / 1024.0
        var i = 0
        while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
        return String.format("%.1f %s", v, units[i])
    }
}
