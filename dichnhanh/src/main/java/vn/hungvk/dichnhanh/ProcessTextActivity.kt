package vn.hungvk.dichnhanh

import android.content.ClipData
import android.content.ClipboardManager
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/**
 * Bôi đen chữ ở app bất kỳ (Chrome, Facebook, Zalo, PDF…) → chọn "Dịch sang tiếng Việt" trong menu.
 * Hoặc Chia sẻ văn bản → Dịch Nhanh.
 */
class ProcessTextActivity : AppCompatActivity() {
    private var speaker: Speaker? = null
    private var result: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val source = when (intent?.action) {
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        }
        if (source.isNullOrBlank()) { finish(); return }
        speaker = Speaker(this)

        val pad = (20 * resources.displayMetrics.density).toInt()
        val tv = TextView(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            textSize = 17f
            setTextIsSelectable(true)
            text = "Đang dịch…"
        }
        val scroll = ScrollView(this).apply { addView(tv) }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Bản dịch tiếng Việt")
            .setView(scroll)
            .setPositiveButton("Sao chép", null)
            .setNeutralButton("Đọc", null)
            .setNegativeButton("Đóng") { d, _ -> d.dismiss() }
            .setOnDismissListener { finish() }
            .show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Bản dịch", result))
            Toast.makeText(this, "Đã sao chép", Toast.LENGTH_SHORT).show()
        }
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
            speaker?.speak(result)
        }

        lifecycleScope.launch {
            result = runCatching { TranslateEngine.translate(this@ProcessTextActivity, source) }
                .getOrElse { "Lỗi dịch: ${it.message}" }
            tv.text = result
        }
    }

    override fun onDestroy() {
        speaker?.shutdown()
        super.onDestroy()
    }
}
