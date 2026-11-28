package vn.hungvk.dichnhanh

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await

/** Một khối chữ trên màn hình: vị trí, nội dung, chiều cao dòng (để chọn cỡ chữ bản dịch). */
data class TextBlock(val rect: Rect, val text: String, val lineHeight: Int)

/** Nhận dạng chữ trên ảnh chụp màn hình bằng ML Kit (offline). */
object Ocr {
    private val clients = HashMap<String, TextRecognizer>()

    private fun client(script: String): TextRecognizer = synchronized(clients) {
        clients.getOrPut(script) {
            when (script) {
                "zh" -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                "ja" -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
                "ko" -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
                else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            }
        }
    }

    suspend fun recognize(bitmap: Bitmap, script: String): List<TextBlock> {
        val result = client(script).process(InputImage.fromBitmap(bitmap, 0)).await()
        // Tiếng Trung/Nhật không dùng dấu cách giữa các dòng
        val sep = if (script == "zh" || script == "ja") "" else " "
        return result.textBlocks.mapNotNull { block ->
            val rect = block.boundingBox ?: return@mapNotNull null
            val text = block.lines.joinToString(sep) { it.text }.trim()
            if (text.isEmpty() || text.none { it.isLetter() }) return@mapNotNull null
            if (script == "latin" && text.length < 2) return@mapNotNull null
            val lineH = block.lines.firstOrNull()?.boundingBox?.height() ?: rect.height()
            TextBlock(rect, text, lineH)
        }
    }
}
