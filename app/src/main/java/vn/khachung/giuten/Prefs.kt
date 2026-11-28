package vn.khachung.giuten

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Bấm gửi là mở thẳng Zalo (không qua bảng chọn ứng dụng). */
    fun directZalo(c: Context) = sp(c).getBoolean("direct_zalo", true)
    fun setDirectZalo(c: Context, v: Boolean) = sp(c).edit().putBoolean("direct_zalo", v).apply()

    /** Ảnh/video/âm thanh gửi dạng FILE: giữ tên + không bị Zalo nén chất lượng. */
    fun mediaAsFile(c: Context) = sp(c).getBoolean("media_as_file", true)
    fun setMediaAsFile(c: Context, v: Boolean) = sp(c).edit().putBoolean("media_as_file", v).apply()

    /** Chế độ tương thích: trả thêm cột _data (đường dẫn thật). Chỉ bật nếu vẫn lỗi tên. */
    fun exposeData(c: Context) = sp(c).getBoolean("expose_data", false)
    fun setExposeData(c: Context, v: Boolean) = sp(c).edit().putBoolean("expose_data", v).apply()

    /** Gửi bằng đường dẫn trực tiếp (file://) để Zalo không chèn mã vào tên. Mặc định bật. */
    fun directPath(c: Context) = sp(c).getBoolean("direct_path", true)
    fun setDirectPath(c: Context, v: Boolean) = sp(c).edit().putBoolean("direct_path", v).apply()

    /** Sắp xếp: true = mới nhất trước, false = theo tên. */
    fun sortRecent(c: Context) = sp(c).getBoolean("sort_recent", false)
    fun setSortRecent(c: Context, v: Boolean) = sp(c).edit().putBoolean("sort_recent", v).apply()

    fun lastDir(c: Context): String? = sp(c).getString("last_dir", null)
    fun setLastDir(c: Context, v: String) = sp(c).edit().putString("last_dir", v).apply()

    // ── Trang chính / ẩn thư mục ──
    fun pinned(c: Context): MutableSet<String> = HashSet(sp(c).getStringSet("pinned", emptySet()) ?: emptySet())
    fun setPinned(c: Context, v: Set<String>) = sp(c).edit().putStringSet("pinned", HashSet(v)).apply()

    fun hidden(c: Context): MutableSet<String> = HashSet(sp(c).getStringSet("hidden", emptySet()) ?: emptySet())
    fun setHidden(c: Context, v: Set<String>) = sp(c).edit().putStringSet("hidden", HashSet(v)).apply()

    /** Khi duyệt thư mục chỉ hiện tài liệu (PDF, Word, Excel, file scan…), ẩn file khác. */
    fun docsOnly(c: Context) = sp(c).getBoolean("docs_only", true)
    fun setDocsOnly(c: Context, v: Boolean) = sp(c).edit().putBoolean("docs_only", v).apply()

    fun homeInitDone(c: Context) = sp(c).getBoolean("home_init", false)
    fun setHomeInitDone(c: Context) = sp(c).edit().putBoolean("home_init", true).apply()
}
