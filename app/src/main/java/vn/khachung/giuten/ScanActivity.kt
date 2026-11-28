package vn.khachung.giuten

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * App "Scan Giữ Màu":
 *  - Google ML Kit: chụp, tự nhận mép giấy, tự căn phẳng trang (không dùng bộ lọc màu của nó).
 *  - Bộ lọc riêng [Enhance]: nền trắng, chữ nét, GIỮ màu chữ ký xanh / dấu đỏ.
 *  - Xuất PDF đặt tên theo ý, lưu Documents/Scans, gửi Zalo giữ nguyên tên.
 */
class ScanActivity : Activity() {

    private val accent = Color.parseColor("#0F766E")
    private val pages = ArrayList<Uri>()
    private var mode = Enhance.Mode.COLOR
    private var gen = 0
    private val pool = Executors.newSingleThreadExecutor()

    private lateinit var nameBox: EditText
    private lateinit var pageList: LinearLayout
    private lateinit var countText: TextView
    private val modeButtons = LinkedHashMap<Enhance.Mode, Button>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Scan Giữ Màu"
        setContentView(buildUi())
        val saved = savedInstanceState?.getStringArrayList("pages")
        if (saved != null) {
            pages.addAll(saved.map { Uri.parse(it) })
            savedInstanceState.getString("mode")?.let { m -> mode = Enhance.Mode.valueOf(m) }
            refreshModeButtons()
            renderPages()
        } else {
            startScan()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList("pages", ArrayList(pages.map { it.toString() }))
        outState.putString("mode", mode.name)
    }

    // ───────────────────────────── Giao diện ─────────────────────────────

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(Color.parseColor("#F3F4F6"))
        }

        // Tên file
        val nameRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), 0)
        }
        nameRow.addView(TextView(this).apply { text = "Tên file:"; textSize = 14f })
        nameBox = EditText(this).apply {
            setText("Scan_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date()))
            isSingleLine = true
            textSize = 15f
            setSelectAllOnFocus(true)
        }
        nameRow.addView(nameBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        nameRow.addView(TextView(this).apply { text = ".pdf"; textSize = 14f })
        root.addView(nameRow)

        // Chế độ màu
        val modes = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(4), dp(8), 0)
        }
        for (m in Enhance.Mode.values()) {
            val b = button(m.label) {
                if (mode != m) {
                    mode = m
                    refreshModeButtons()
                    renderPages()
                }
            }
            modeButtons[m] = b
            modes.addView(b)
        }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(modes)
        })
        refreshModeButtons()

        countText = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.GRAY)
            setPadding(dp(14), dp(2), dp(14), dp(4))
        }
        root.addView(countText)

        // Danh sách trang
        pageList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(12), dp(12))
        }
        root.addView(ScrollView(this).apply { addView(pageList) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Thanh thao tác
        val bar1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), dp(4), dp(6), 0)
        }
        bar1.addView(button("＋ Scan thêm trang") { startScan() }, weight())
        bar1.addView(button("💾 Chỉ lưu PDF") { export(Action.SAVE) }, weight())
        root.addView(bar1)

        val bar2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), 0, dp(6), dp(6))
        }
        bar2.addView(button("📤 Lưu & gửi Zalo") { export(Action.ZALO) }.apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(accent)
            setTypeface(null, Typeface.BOLD)
        }, weight())
        bar2.addView(button("📲 Gửi app khác") { export(Action.OTHER) }, weight())
        root.addView(bar2)
        return root
    }

    private fun weight() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
        setMargins(dp(3), 0, dp(3), 0)
    }

    private fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        setOnClickListener { onClick() }
    }

    private fun refreshModeButtons() {
        for ((m, b) in modeButtons) {
            b.setTypeface(null, if (m == mode) Typeface.BOLD else Typeface.NORMAL)
            b.setTextColor(if (m == mode) accent else Color.DKGRAY)
        }
    }

    /** Vẽ lại ảnh xem trước của mọi trang theo chế độ hiện tại. */
    private fun renderPages() {
        val myGen = ++gen
        pageList.removeAllViews()
        countText.text = "${pages.size} trang • giữ lâu vào trang để xóa"
        val maxW = resources.displayMetrics.widthPixels
        for ((idx, uri) in pages.withIndex()) {
            pageList.addView(TextView(this).apply {
                text = "Trang ${idx + 1}"
                textSize = 12f
                setTextColor(Color.GRAY)
                setPadding(0, dp(10), 0, dp(4))
            })
            val iv = ImageView(this).apply {
                adjustViewBounds = true
                setBackgroundColor(Color.WHITE)
                minimumHeight = dp(200)
                setOnLongClickListener {
                    confirmDelete(idx)
                    true
                }
            }
            pageList.addView(iv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
            val m = mode
            pool.execute {
                val bmp: Bitmap? = try {
                    Enhance.load(this, uri, maxOf(900, maxW))?.let { Enhance.process(it, m) }
                } catch (e: Throwable) {
                    null
                }
                runOnUiThread {
                    if (myGen == gen && bmp != null) {
                        iv.minimumHeight = 0
                        iv.setImageBitmap(bmp)
                    }
                }
            }
        }
    }

    private fun confirmDelete(idx: Int) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setMessage("Xóa trang ${idx + 1}?")
            .setPositiveButton("Xóa") { _, _ ->
                if (idx < pages.size) pages.removeAt(idx)
                renderPages()
            }
            .setNegativeButton("Không", null)
            .show()
    }

    // ───────────────────────────── Scan ─────────────────────────────

    private fun startScan() {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(50)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            // BASE: tự nhận mép + căn phẳng + xoay/cắt, KHÔNG áp bộ lọc làm đen chữ ký
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_BASE)
            .build()
        GmsDocumentScanning.getClient(options)
            .getStartScanIntent(this)
            .addOnSuccessListener { sender ->
                try {
                    startIntentSenderForResult(sender, REQ_SCAN, null, 0, 0, 0)
                } catch (e: Exception) {
                    scanUnavailable(e.message)
                }
            }
            .addOnFailureListener { e -> scanUnavailable(e.message) }
    }

    private fun scanUnavailable(msg: String?) {
        Toast.makeText(
            this,
            "Không mở được trình scan (cần Google Play Services & mạng lần đầu): ${msg ?: ""}",
            Toast.LENGTH_LONG
        ).show()
        if (pages.isEmpty()) finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_SCAN) return
        if (resultCode == RESULT_OK) {
            val result = GmsDocumentScanningResult.fromActivityResultIntent(data)
            result?.pages?.forEach { pages.add(it.imageUri) }
            renderPages()
        }
        if (pages.isEmpty()) finish()
    }

    // ───────────────────────────── Xuất PDF ─────────────────────────────

    private enum class Action { SAVE, ZALO, OTHER }

    private fun outputDir(): File {
        val dir = if (ShareHelper.hasAllFiles(this)) {
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Scans")
        } else {
            File(externalCacheDir ?: cacheDir, "Scans")
        }
        dir.mkdirs()
        return dir
    }

    private fun export(action: Action) {
        if (pages.isEmpty()) {
            Toast.makeText(this, "Chưa có trang nào", Toast.LENGTH_SHORT).show()
            return
        }
        val base = Incoming.sanitize(nameBox.text.toString().trim().removeSuffix(".pdf").ifEmpty { "Scan" })
        val dir = outputDir()
        var file = File(dir, "$base.pdf")
        var k = 2
        while (file.exists()) { file = File(dir, "$base ($k).pdf"); k++ }
        val target = file
        val list = ArrayList(pages)
        val m = mode

        @Suppress("DEPRECATION")
        val progress = android.app.ProgressDialog(this, android.R.style.Theme_Material_Light_Dialog_Alert).apply {
            setMessage("Đang xử lý trang 1/${list.size}…")
            setCancelable(false)
            show()
        }
        Thread {
            val err: Throwable? = try {
                val out = ArrayList<PdfWriter.Page>()
                for ((i, uri) in list.withIndex()) {
                    runOnUiThread { progress.setMessage("Đang xử lý trang ${i + 1}/${list.size}…") }
                    val src = Enhance.load(this, uri, 2400) ?: throw IllegalStateException("Không đọc được trang ${i + 1}")
                    val res = Enhance.process(src, m)
                    val bos = ByteArrayOutputStream()
                    res.compress(Bitmap.CompressFormat.JPEG, 88, bos)
                    out.add(PdfWriter.Page(bos.toByteArray(), res.width, res.height))
                    if (res !== src) res.recycle()
                    src.recycle()
                }
                PdfWriter.write(target, out)
                null
            } catch (e: Throwable) {
                e
            }
            runOnUiThread {
                try { progress.dismiss() } catch (_: Exception) {}
                if (err != null) {
                    Toast.makeText(this, "Lỗi tạo PDF: ${err.message}", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                MediaScannerConnection.scanFile(this, arrayOf(target.absolutePath), arrayOf("application/pdf"), null)
                val shown = target.absolutePath.replace(Environment.getExternalStorageDirectory().absolutePath, "Bộ nhớ trong")
                Toast.makeText(this, "Đã lưu: $shown", Toast.LENGTH_LONG).show()
                when (action) {
                    Action.SAVE -> {}
                    Action.ZALO -> ShareHelper.share(this, listOf(target), toZalo = true)
                    Action.OTHER -> ShareHelper.share(this, listOf(target), toZalo = false)
                }
            }
        }.start()
    }

    companion object {
        private const val REQ_SCAN = 77
    }
}
