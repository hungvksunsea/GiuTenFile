package vn.khachung.scan

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.os.StrictMode
import android.provider.MediaStore
import java.io.File
import java.io.OutputStream

/**
 * Lưu PDF vào Documents/Scans bằng MediaStore (không cần quyền truy cập tệp)
 * và chia sẻ giữ nguyên tên file.
 */
object Store {
    const val ZALO = "com.zing.zalo"
    private const val FOLDER = "Documents/Scans"

    class Saved(val uri: Uri, val name: String, val path: String)

    fun sanitize(n: String): String {
        val cleaned = n.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").trim().trimEnd('.')
        return cleaned.ifEmpty { "Scan" }
    }

    /** Tạo file PDF trong Documents/Scans, ghi nội dung qua [writer]. */
    fun savePdf(ctx: Context, baseName: String, writer: (OutputStream) -> Unit): Saved {
        val cr = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$baseName.pdf")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$FOLDER/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = cr.insert(collection, values) ?: throw IllegalStateException("Không tạo được file trong $FOLDER")
        try {
            val os = cr.openOutputStream(uri) ?: throw IllegalStateException("Không ghi được file")
            writer(os) // writer tự đóng stream
            cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            try { cr.delete(uri, null, null) } catch (_: Exception) {}
            throw e
        }

        // Tên thật (MediaStore có thể tự thêm " (1)" nếu trùng)
        var name = "$baseName.pdf"
        var path: String? = null
        cr.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATA), null, null, null)
            ?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    path = c.getString(1)
                }
            }
        val finalPath = path ?: File(Environment.getExternalStorageDirectory(), "$FOLDER/$name").absolutePath
        return Saved(uri, name, finalPath)
    }

    fun isZaloInstalled(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(ZALO, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /**
     * Zalo: gửi bằng đường dẫn trực tiếp → Zalo đọc file gốc, không chèn mã vào tên.
     * App khác (Viber, Gmail…): gửi content:// chuẩn của Android.
     */
    fun share(act: Activity, saved: Saved, toZalo: Boolean) {
        if (toZalo && isZaloInstalled(act)) {
            StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
            val i = Intent(Intent.ACTION_SEND)
                .setType("application/pdf")
                .putExtra(Intent.EXTRA_STREAM, Uri.fromFile(File(saved.path)))
                .setPackage(ZALO)
            try {
                act.startActivity(i)
                return
            } catch (_: ActivityNotFoundException) {
            }
        }
        val i = Intent(Intent.ACTION_SEND)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, saved.uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData(saved.name, arrayOf("application/pdf"), ClipData.Item(saved.uri))
        act.startActivity(Intent.createChooser(i, "Gửi \"${saved.name}\""))
    }
}
