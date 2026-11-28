package vn.khachung.giuten

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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

    /**
     * Gửi danh sách file với tên được giữ nguyên.
     * @param toZalo true = mở thẳng Zalo; false = hiện bảng chọn ứng dụng.
     */
    fun share(activity: Activity, files: List<File>, toZalo: Boolean) {
        if (files.isEmpty()) return
        val mediaAsFile = Prefs.mediaAsFile(activity)

        val uris = ArrayList<Uri>()
        val mimes = ArrayList<String>()
        for (f in files) {
            val m = NameKeepProvider.mimeOf(f.name)
            val asDoc = mediaAsFile && NameKeepProvider.isMedia(m)
            uris.add(NameKeepProvider.uriFor(activity, f, asDoc))
            mimes.add(if (asDoc) NameKeepProvider.OCTET else m)
        }

        val intent: Intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        intent.type = commonType(mimes)

        // ClipData: nhãn = tên file; cũng là kênh cấp quyền đọc URI cho app nhận
        val clip = ClipData(files[0].name, mimes.distinct().toTypedArray(), ClipData.Item(uris[0]))
        for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
        intent.clipData = clip
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        if (toZalo && isZaloInstalled(activity)) {
            // Cấp quyền trực tiếp cho Zalo để Zalo đọc được cả khi upload chạy nền
            for (u in uris) activity.grantUriPermission(ZALO, u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.setPackage(ZALO)
            try {
                activity.startActivity(intent)
                return
            } catch (e: ActivityNotFoundException) {
                intent.setPackage(null)
            }
        } else if (toZalo) {
            Toast.makeText(activity, "Không thấy Zalo – mở bảng chọn ứng dụng", Toast.LENGTH_SHORT).show()
        }

        val title = if (files.size == 1) "Gửi \"${files[0].name}\"" else "Gửi ${files.size} file"
        activity.startActivity(Intent.createChooser(intent, title))
    }

    private fun commonType(mimes: List<String>): String {
        val distinct = mimes.distinct()
        if (distinct.size == 1) return distinct[0]
        val tops = distinct.map { it.substringBefore('/') }.distinct()
        return if (tops.size == 1) tops[0] + "/*" else "*/*"
    }
}
