package vn.khachung.giuten

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast

/**
 * Xuất hiện trong bảng "Chia sẻ" của mọi app với tên "Giữ tên → Gửi Zalo".
 * Anh vẫn dùng app Tệp của ColorOS: chọn file → Chia sẻ → "Giữ tên → Gửi Zalo".
 */
class ShareActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Incoming.cleanOld(this)

        val uris = collectUris(intent)
        if (uris.isEmpty()) {
            Toast.makeText(this, "Không nhận được file nào", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val items = uris.map { Incoming.fromUri(this, it) }.toMutableList()
        Flow.confirmAndSend(this, items) { finish() }
    }

    @Suppress("DEPRECATION")
    private fun collectUris(i: Intent): List<Uri> {
        val out = LinkedHashSet<Uri>()
        when (i.action) {
            Intent.ACTION_SEND -> i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { out.add(it) }
            Intent.ACTION_SEND_MULTIPLE ->
                i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { out.addAll(it) }
        }
        val clip = i.clipData
        if (out.isEmpty() && clip != null) {
            for (k in 0 until clip.itemCount) clip.getItemAt(k).uri?.let { out.add(it) }
        }
        return out.toList()
    }
}
