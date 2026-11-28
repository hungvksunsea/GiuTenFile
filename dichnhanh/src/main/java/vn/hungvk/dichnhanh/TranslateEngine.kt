package vn.hungvk.dichnhanh

import android.content.Context
import android.util.Log
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Bộ máy dịch sang tiếng Việt.
 *  - Online: endpoint công khai của Google Translate (chất lượng tốt, cần mạng).
 *  - Offline: ML Kit (cần tải gói ngôn ngữ ~30MB/gói, chất lượng trung bình).
 */
object TranslateEngine {
    private const val TAG = "TranslateEngine"
    private val translators = ConcurrentHashMap<String, Translator>()
    private val cache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 500
    }

    private val langId by lazy {
        LanguageIdentification.getClient(
            LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.35f).build()
        )
    }

    /** Ngôn ngữ cho phần "Tải gói dịch offline". */
    val OFFLINE_PACKS = listOf(
        TranslateLanguage.ENGLISH to "Anh",
        TranslateLanguage.CHINESE to "Trung",
        TranslateLanguage.JAPANESE to "Nhật",
        TranslateLanguage.KOREAN to "Hàn",
        TranslateLanguage.FRENCH to "Pháp",
        TranslateLanguage.GERMAN to "Đức",
        TranslateLanguage.SPANISH to "Tây Ban Nha",
        TranslateLanguage.RUSSIAN to "Nga",
        TranslateLanguage.THAI to "Thái",
    )

    /**
     * Dịch [text] sang tiếng Việt.
     * @param srcHint mã ngôn ngữ nguồn nếu đã biết ("en", "zh", "ja", "ko"); null = tự nhận diện.
     */
    suspend fun translate(context: Context, text: String, srcHint: String? = null): String {
        val t = text.trim()
        if (t.isEmpty()) return ""
        val key = (srcHint ?: "auto") + "|" + t
        synchronized(cache) { cache[key] }?.let { return it }

        val result = if (Prefs(context).online) {
            try {
                translateOnline(t, srcHint ?: "auto")
            } catch (e: Exception) {
                Log.w(TAG, "Online lỗi, chuyển offline: ${e.message}")
                translateOffline(t, srcHint)
            }
        } else {
            translateOffline(t, srcHint)
        }
        synchronized(cache) { cache[key] = result }
        return result
    }

    private suspend fun translateOnline(text: String, src: String): String = withContext(Dispatchers.IO) {
        val sl = when (src) {
            "zh" -> "zh-CN"
            else -> src
        }
        val url = URL(
            "https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sl&tl=vi&dt=t&q=" +
                URLEncoder.encode(text, "UTF-8")
        )
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 4000
            readTimeout = 7000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
        }
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val segments = JSONArray(body).getJSONArray(0)
            val sb = StringBuilder()
            for (i in 0 until segments.length()) {
                val seg = segments.optJSONArray(i) ?: continue
                if (seg.isNull(0)) continue
                sb.append(seg.getString(0))
            }
            val out = sb.toString().trim()
            if (out.isEmpty()) throw IOException("Kết quả rỗng")
            out
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun translateOffline(text: String, srcHint: String?): String {
        val src = srcHint ?: run {
            val code = langId.identifyLanguage(text).await()
            if (code == "und") "en" else code
        }
        if (src == "vi") return text
        val srcLang = TranslateLanguage.fromLanguageTag(src) ?: return text
        val translator = getTranslator(srcLang)
        translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
        return translator.translate(text).await()
    }

    private fun getTranslator(srcLang: String): Translator = translators.getOrPut(srcLang) {
        Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(srcLang)
                .setTargetLanguage(TranslateLanguage.VIETNAMESE)
                .build()
        )
    }

    /** Tải trước gói dịch offline [srcLang] → tiếng Việt. */
    suspend fun downloadOffline(srcLang: String) {
        getTranslator(srcLang).downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
    }
}
