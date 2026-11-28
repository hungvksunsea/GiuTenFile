package vn.hungvk.dichnhanh

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/** Quản lý mô hình nhận dạng giọng nói tiếng Anh Vosk (tải 1 lần, dùng offline). */
object SpeechModel {
    const val URL_SMALL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"   // ~40MB
    const val URL_LARGE = "https://alphacephei.com/vosk/models/vosk-model-en-us-0.22-lgraph.zip"  // ~128MB

    fun dir(c: Context) = File(c.filesDir, "vosk-en")
    fun isReady(c: Context) = File(dir(c), "READY").exists()
    fun variant(c: Context): String? = File(dir(c), "READY").takeIf { it.exists() }?.readText()

    /** Tải + giải nén. [progress] nhận 0..100 (tải) rồi -1 (đang giải nén). */
    suspend fun download(c: Context, url: String, progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val tmp = File(c.cacheDir, "vosk-model.zip")
        var conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        // Theo chuyển hướng http->https thủ công nếu có
        var redirects = 0
        while (conn.responseCode in 300..399 && redirects < 5) {
            val loc = conn.getHeaderField("Location") ?: break
            conn.disconnect()
            conn = URL(URL(url), loc).openConnection() as HttpURLConnection
            redirects++
        }
        if (conn.responseCode != 200) throw IOException("Tải lỗi HTTP ${conn.responseCode}")
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                var lastPct = -1
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (total > 0) {
                        val pct = (done * 100 / total).toInt()
                        if (pct != lastPct) { lastPct = pct; withContext(Dispatchers.Main) { progress(pct) } }
                    }
                }
            }
        }
        conn.disconnect()
        withContext(Dispatchers.Main) { progress(-1) }

        val target = dir(c)
        target.deleteRecursively()
        target.mkdirs()
        val base = target.canonicalPath + File.separator
        ZipInputStream(tmp.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                // Bỏ thư mục gốc trong zip (vd: vosk-model-small-en-us-0.15/)
                val name = entry.name.substringAfter('/', "")
                if (name.isNotEmpty()) {
                    val f = File(target, name)
                    if (!f.canonicalPath.startsWith(base)) throw IOException("Zip không hợp lệ")
                    if (entry.isDirectory) f.mkdirs() else {
                        f.parentFile?.mkdirs()
                        f.outputStream().use { zis.copyTo(it) }
                    }
                }
                entry = zis.nextEntry
            }
        }
        tmp.delete()
        File(target, "READY").writeText(if (url == URL_LARGE) "large" else "small")
    }
}
