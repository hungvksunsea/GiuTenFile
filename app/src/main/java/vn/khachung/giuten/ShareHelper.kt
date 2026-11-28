package vn.khachung.giuten

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StrictMode
import android.widget.Toast
import java.io.File

object ShareHelper {
    const val ZALO = "com.zing.zalo"

    fun isZaloInstalled(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(ZALO, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun hasAllFiles(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else ctx.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED

    /** File nằm ở bộ nhớ dùng chung (app khác như Zalo có thể đọc trực tiếp theo đường dẫn). */
    fun isPublic(f: File): Boolean {
        val p = f.absolutePath
        return p.startsWith("/storage/") && !p.contains("/Android/data/") && !p.contains("/Android/obb/")
    }

    /**
     * @param toZalo true = mở thẳng Zalo; false = bảng chọn ứng dụng.
     * @param direct true = gửi bằng đường dẫn trực tiếp (file://) – Zalo đọc thẳng file gốc,
     *               không tạo bản sao nên không chèn mã vào tên.
     *               false = gửi qua content:// (cách chuẩn của Android).
     */
    fun share(activity: Activity, files: List<File>, toZalo: Boolean, direct: Boolean = Prefs.directPath(activity)) {
        if (files.isEmpty()) return
        // Đường dẫn trực tiếp CHỈ dùng cho Zalo (Viber và app khác không đọc được file:// → treo)
        val zaloTarget = toZalo && isZaloInstalled(activity)
        val useDirect = direct && zaloTarget && files.all { isPublic(it) }
        if (direct && zaloTarget && !useDirect) {
            Toast.makeText(activity, "File không nằm ở bộ nhớ chung – dùng cách gửi chuẩn", Toast.LENGTH_SHORT).show()
        }
        val mediaAsFile = Prefs.mediaAsFile(activity)

        val uris = ArrayList<Uri>()
        val mimes = ArrayList<String>()
        for (f in files) {
            val m = NameKeepProvider.mimeOf(f.name)
            val asDoc = mediaAsFile && NameKeepProvider.isMedia(m)
            uris.add(if (useDirect) Uri.fromFile(f) else NameKeepProvider.uriFor(activity, f, asDoc))
            mimes.add(if (asDoc) NameKeepProvider.OCTET else m)
        }

        if (useDirect) {
            // Cho phép truyền file:// (Android chặn mặc định từ bản 7.0)
            StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
        }

        val intent: Intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        intent.type = commonType(mimes)

        if (!useDirect) {
            val clip = ClipData(files[0].name, mimes.distinct().toTypedArray(), ClipData.Item(uris[0]))
            for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
            intent.clipData = clip
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        if (zaloTarget) {
            if (!useDirect) {
                for (u in uris) activity.grantUriPermission(ZALO, u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            intent.setPackage(ZALO)
            try {
                activity.startActivity(intent)
                return
            } catch (e: ActivityNotFoundException) {
                if (useDirect) {
                    share(activity, files, toZalo = false, direct = false)
                    return
                }
                intent.setPackage(null)
            }
        } else if (toZalo) {
            Toast.makeText(activity, "Không thấy Zalo – mở bảng chọn ứng dụng", Toast.LENGTH_SHORT).show()
        }

        val title = if (files.size == 1) "Gửi \"${files[0].name}\"" else "Gửi ${files.size} file"
        activity.startActivity(Intent.createChooser(intent, title))
    }

    /** Mở xem file bằng app xem mặc định. */
    fun view(activity: Activity, f: File) {
        val uri = NameKeepProvider.uriFor(activity, f, false)
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, NameKeepProvider.mimeOf(f.name))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            activity.startActivity(Intent.createChooser(i, f.name))
        } catch (e: Exception) {
            Toast.makeText(activity, "Không có app mở được file này", Toast.LENGTH_SHORT).show()
        }
    }

    private fun commonType(mimes: List<String>): String {
        val distinct = mimes.distinct()
        if (distinct.size == 1) return distinct[0]
        val tops = distinct.map { it.substringBefore('/') }.distinct()
        return if (tops.size == 1) tops[0] + "/*" else "*/*"
    }
}
