package vn.khachung.giuten

import java.io.File
import java.util.Locale

/** Nhận diện tài liệu / file scan và tìm tài liệu mới nhất trong máy. */
object Docs {
    private val docExt = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "xlsm", "ppt", "pptx", "txt", "rtf",
        "odt", "ods", "odp", "csv", "dwg", "dxf", "zip", "rar", "7z"
    )
    private val scanWords = listOf("scan", "quét", "camscanner", "docscan", "drive", "document")

    fun isDocExt(f: File) = f.extension.lowercase(Locale.ROOT) in docExt

    /** Ảnh nằm trong thư mục scan (hoặc tên file có chữ scan) → coi là file scan. */
    fun isScanImage(f: File): Boolean {
        if (!Thumbs.isImage(f)) return false
        val p = f.absolutePath.lowercase(Locale.ROOT)
        return scanWords.any { p.contains(it) }
    }

    fun isDoc(f: File) = f.isFile && (isDocExt(f) || isScanImage(f))

    fun looksLikeScanFolder(f: File): Boolean {
        val n = f.name.lowercase(Locale.ROOT)
        return f.isDirectory && (n.contains("scan") || n.contains("quét") || n.contains("drive"))
    }

    /** Thư mục bị ẩn (chính nó hoặc nằm trong thư mục đã ẩn). */
    fun isHidden(f: File, hidden: Set<String>): Boolean {
        val p = f.absolutePath
        return hidden.any { p == it || p.startsWith("$it/") }
    }

    /**
     * Quét bộ nhớ tìm tài liệu mới nhất (bỏ qua Android/, thư mục ẩn và thư mục người dùng đã ẩn).
     */
    fun recent(roots: List<File>, hidden: Set<String>, limit: Int = 150, maxDepth: Int = 6): List<File> {
        val found = ArrayList<File>()
        fun walk(dir: File, depth: Int) {
            if (depth > maxDepth || found.size > 5000) return
            val list = dir.listFiles() ?: return
            for (f in list) {
                if (f.name.startsWith(".")) continue
                if (isHidden(f, hidden)) continue
                if (f.isDirectory) {
                    if (depth == 0 && f.name == "Android") continue
                    walk(f, depth + 1)
                } else if (isDoc(f)) {
                    found.add(f)
                }
            }
        }
        for (r in roots) walk(r, 0)
        return found.sortedByDescending { it.lastModified() }.take(limit)
    }

    /** Lần đầu: tự ghim Download, Documents và các thư mục có tên "scan"/"drive". */
    fun defaultPins(root: File): Set<String> {
        val out = LinkedHashSet<String>()
        for (n in listOf("Download", "Documents")) {
            val d = File(root, n)
            if (d.isDirectory) out.add(d.absolutePath)
        }
        val candidates = ArrayList<File>()
        root.listFiles()?.let { candidates.addAll(it) }
        for (n in listOf("Documents", "Download", "DCIM", "Pictures")) {
            File(root, n).listFiles()?.let { candidates.addAll(it) }
        }
        candidates.filter { looksLikeScanFolder(it) }.forEach { out.add(it.absolutePath) }
        return out
    }
}
