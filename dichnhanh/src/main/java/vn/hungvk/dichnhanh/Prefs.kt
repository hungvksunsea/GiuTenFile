package vn.hungvk.dichnhanh

import android.content.Context

/** Cài đặt người dùng (SharedPreferences). */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Dịch online (Google Translate, chất lượng cao) – lỗi mạng sẽ tự chuyển sang dịch offline ML Kit. */
    var online: Boolean
        get() = sp.getBoolean("online", true)
        set(v) = sp.edit().putBoolean("online", v).apply()

    /** Đọc to bản dịch (thuyết minh). */
    var tts: Boolean
        get() = sp.getBoolean("tts", true)
        set(v) = sp.edit().putBoolean("tts", v).apply()

    /** Hiện phụ đề khi thuyết minh. */
    var subtitle: Boolean
        get() = sp.getBoolean("subtitle", true)
        set(v) = sp.edit().putBoolean("subtitle", v).apply()

    /** Giảm âm lượng tiếng gốc khi đang đọc tiếng Việt. */
    var duck: Boolean
        get() = sp.getBoolean("duck", true)
        set(v) = sp.edit().putBoolean("duck", v).apply()

    /** Hệ chữ cần nhận dạng trên màn hình: latin | zh | ja | ko */
    var ocrScript: String
        get() = sp.getString("ocr", "latin") ?: "latin"
        set(v) = sp.edit().putString("ocr", v).apply()

    /** Tốc độ đọc tiếng Việt (x10): 10 = bình thường. */
    var speechRate10: Int
        get() = sp.getInt("rate", 12)
        set(v) = sp.edit().putInt("rate", v).apply()
}
