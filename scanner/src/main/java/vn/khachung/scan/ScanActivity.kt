package vn.khachung.scan

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * App "Scan Giữ Màu".
 *  Danh sách trang → chạm 1 trang để Sửa (xoay, cắt/làm thẳng, chụp lại, trích xuất văn bản,
 *  bộ lọc Gốc / Màu nét / Độ xám / Đen trắng, thanh trượt Xóa bóng / Làm rõ / Khử chói).
 */
class ScanActivity : Activity() {

    /** Trạng thái 1 trang. */
    class PageState(
        var uri: Uri,
        var params: Enhance.Params = Enhance.Params(),
        var rotation: Int = 0,
        var quad: FloatArray? = null
    ) {
        fun serialize(): String = listOf(
            uri.toString(), params.mode.name, params.shadow, params.sharpen, params.glare, rotation,
            quad?.joinToString(",") ?: "-", params.flatten
        ).joinToString(SEP)

        companion object {
            const val SEP = "\u0001"
            fun parse(s: String): PageState? = try {
                val a = s.split(SEP)
                PageState(
                    Uri.parse(a[0]),
                    Enhance.Params(Enhance.Mode.valueOf(a[1]), a[2].toInt(), a[3].toInt(), a[4].toInt(),
                        a.getOrNull(7)?.toBoolean() ?: true),
                    a[5].toInt(),
                    if (a[6] == "-") null else a[6].split(",").map { it.toFloat() }.toFloatArray()
                )
            } catch (e: Exception) {
                null
            }
        }
    }

    private val accent = Color.parseColor("#1E3A8A")
    private val pages = ArrayList<PageState>()
    private val pool = Executors.newFixedThreadPool(2)
    private var gen = 0
    private var docName = "Scan_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
    private var replaceIndex = -1
    private var editing = -1      // đang sửa trang nào (-1 = danh sách)
    private var cropping = false

    // cache ảnh nguồn của trang đang sửa
    private var editSrcIdx = -1
    private var editSrc: Bitmap? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ───────────────────────────── Vòng đời ─────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Scan Giữ Màu"
        val saved = savedInstanceState?.getStringArrayList("pages")
        if (saved != null) {
            saved.mapNotNull { PageState.parse(it) }.forEach { pages.add(it) }
            savedInstanceState.getString("name")?.let { docName = it }
        }
        if (pages.isEmpty()) {
            showList()
            startScan(50)
        } else {
            showList()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList("pages", ArrayList(pages.map { it.serialize() }))
        outState.putString("name", docName)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            cropping -> showEditor(editing)
            editing >= 0 -> showList()
            pages.isNotEmpty() -> AlertDialog.Builder(this, DLG)
                .setMessage("Thoát? Các trang chưa lưu PDF sẽ mất.")
                .setPositiveButton("Thoát") { _, _ -> finish() }
                .setNegativeButton("Ở lại", null)
                .show()
            else -> super.onBackPressed()
        }
    }

    // ───────────────────────────── Tiện ích UI ─────────────────────────────

    private fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(10), 0, dp(10), 0)
        setOnClickListener { onClick() }
    }

    private fun primary(b: Button) = b.apply {
        setTextColor(Color.WHITE)
        setBackgroundColor(accent)
        setTypeface(null, Typeface.BOLD)
    }

    private fun weight() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
        setMargins(dp(3), 0, dp(3), 0)
    }

    private fun row(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun scrollRow(child: View) = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(child)
    }

    /** Ảnh đã xoay/cắt/lọc của 1 trang, kích thước tối đa [maxSide]. Chạy ở luồng nền. */
    private fun render(p: PageState, maxSide: Int): Bitmap? {
        val src = Enhance.load(this, p.uri, maxSide) ?: return null
        val prepared = geometry(src, p.rotation, p.quad, p.params.flatten)
        if (prepared !== src) src.recycle()
        val out = Enhance.process(prepared, p.params)
        if (out !== prepared) prepared.recycle()
        return out
    }

    /** Xoay → cắt/làm thẳng → làm phẳng trang cong. Không đụng tới [src]. */
    private fun geometry(src: Bitmap, rotation: Int, quad: FloatArray?, flatten: Boolean): Bitmap {
        val prepared = Enhance.prepare(src, rotation, quad)
        if (!flatten) return prepared
        val flat = try { Dewarp.apply(prepared) } catch (e: Throwable) { prepared }
        if (flat !== prepared && prepared !== src) prepared.recycle()
        return flat
    }

    // ───────────────────────────── Màn hình danh sách ─────────────────────────────

    private lateinit var nameBox: EditText

    private fun showList() {
        editing = -1
        cropping = false
        editSrc = null
        editSrcIdx = -1
        val myGen = ++gen

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(Color.parseColor("#F3F4F6"))
        }

        val nameRow = row().apply { setPadding(dp(12), dp(8), dp(12), 0) }
        nameRow.addView(TextView(this).apply { text = "Tên file:"; textSize = 14f })
        nameBox = EditText(this).apply {
            setText(docName)
            isSingleLine = true
            textSize = 15f
            setSelectAllOnFocus(true)
        }
        nameRow.addView(nameBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        nameRow.addView(TextView(this).apply { text = ".pdf"; textSize = 14f })
        root.addView(nameRow)

        root.addView(TextView(this).apply {
            text = "${pages.size} trang • chạm vào trang để Sửa (xoay, cắt, bộ lọc, chữ…)"
            textSize = 12f
            setTextColor(Color.GRAY)
            setPadding(dp(14), dp(2), dp(14), dp(4))
        })

        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(10), dp(10))
        }
        root.addView(ScrollView(this).apply { addView(list) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        for ((idx, p) in pages.withIndex()) {
            val card = row().apply {
                setBackgroundColor(Color.WHITE)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener { saveName(); showEditor(idx) }
            }
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(Color.parseColor("#E5E7EB"))
            }
            card.addView(iv, LinearLayout.LayoutParams(dp(96), dp(128)))
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(TextView(this).apply {
                text = "Trang ${idx + 1}"
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
            })
            info.addView(TextView(this).apply {
                text = "Bộ lọc: ${p.params.mode.label}" +
                        (if (p.rotation != 0) " • xoay ${p.rotation}°" else "") +
                        (if (!Enhance.isFullQuad(p.quad)) " • đã cắt" else "") +
                        (if (p.params.flatten) " • làm phẳng" else "")
                textSize = 12f
                setTextColor(Color.GRAY)
            })
            val btns = row()
            btns.addView(button("▲") { move(idx, -1) })
            btns.addView(button("▼") { move(idx, 1) })
            btns.addView(button("✏️ Sửa") { saveName(); showEditor(idx) })
            btns.addView(button("🗑") { confirmDelete(idx) })
            info.addView(btns)
            card.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(10)
            })
            list.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

            pool.execute {
                val bmp = try { render(p, 500) } catch (e: Throwable) { null }
                runOnUiThread { if (myGen == gen && bmp != null) iv.setImageBitmap(bmp) }
            }
        }

        val bar1 = row().apply { setPadding(dp(6), dp(4), dp(6), 0) }
        bar1.addView(button("＋ Scan thêm trang") { saveName(); replaceIndex = -1; startScan(50) }, weight())
        bar1.addView(button("💾 Chỉ lưu PDF") { export(Action.SAVE) }, weight())
        root.addView(bar1)
        val bar2 = row().apply { setPadding(dp(6), 0, dp(6), dp(6)) }
        bar2.addView(primary(button("📤 Lưu & gửi Zalo") { export(Action.ZALO) }), weight())
        bar2.addView(button("📲 Gửi app khác") { export(Action.OTHER) }, weight())
        root.addView(bar2)

        setContentView(root)
    }

    private fun saveName() {
        if (::nameBox.isInitialized) docName = nameBox.text.toString()
    }

    private fun move(idx: Int, d: Int) {
        val j = idx + d
        if (j < 0 || j >= pages.size) return
        saveName()
        val t = pages[idx]; pages[idx] = pages[j]; pages[j] = t
        showList()
    }

    private fun confirmDelete(idx: Int, after: () -> Unit = { showList() }) {
        AlertDialog.Builder(this, DLG)
            .setMessage("Xóa trang ${idx + 1}?")
            .setPositiveButton("Xóa") { _, _ ->
                saveName()
                if (idx < pages.size) pages.removeAt(idx)
                after()
            }
            .setNegativeButton("Không", null)
            .show()
    }

    // ───────────────────────────── Màn hình Sửa ─────────────────────────────

    private lateinit var preview: ImageView
    private lateinit var waitText: TextView
    private val modeBtns = LinkedHashMap<Enhance.Mode, Button>()
    private val sliders = ArrayList<SeekBar>()

    private fun showEditor(idx: Int) {
        if (idx < 0 || idx >= pages.size) { showList(); return }
        editing = idx
        cropping = false
        val p = pages[idx]

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(Color.parseColor("#111827"))
        }

        // Thanh trên
        val top = row().apply { setPadding(dp(6), dp(4), dp(6), dp(4)) }
        top.addView(button("← Danh sách") { showList() })
        top.addView(TextView(this).apply {
            text = "Trang ${idx + 1}/${pages.size}"
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(button("‹") { if (idx > 0) showEditor(idx - 1) })
        top.addView(button("›") { if (idx < pages.size - 1) showEditor(idx + 1) })
        root.addView(top)

        // Ảnh xem trước
        val frame = FrameLayout(this)
        preview = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        waitText = TextView(this).apply {
            text = "Đang xử lý…"
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
        }
        frame.addView(preview, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(waitText, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1F2937"))
            setPadding(dp(6), dp(4), dp(6), dp(6))
        }

        // Công cụ
        val tools = row()
        tools.addView(button("🔄 Xoay") {
            p.rotation = (p.rotation + 90) % 360
            p.quad?.let { p.quad = Enhance.rotateQuadCw(it) }
            refreshPreview()
        })
        tools.addView(button("✂️ Cắt / Làm thẳng") { showCrop(idx) })
        lateinit var flatBtn: Button
        flatBtn = button(flatLabel(p)) {
            p.params.flatten = !p.params.flatten
            flatBtn.text = flatLabel(p)
            refreshPreview()
        }
        tools.addView(flatBtn)
        tools.addView(button("📷 Chụp lại") { replaceIndex = idx; startScan(1) })
        tools.addView(button("🔤 Trích xuất văn bản") { runOcr(p) })
        tools.addView(button("🗑 Xóa trang") {
            confirmDelete(idx) { if (pages.isEmpty()) showList() else showEditor(minOf(idx, pages.size - 1)) }
        })
        panel.addView(scrollRow(tools))

        // Thanh trượt
        sliders.clear()
        panel.addView(slider("Xóa bóng", p.params.shadow) { p.params.shadow = it })
        panel.addView(slider("Làm rõ", p.params.sharpen) { p.params.sharpen = it })
        panel.addView(slider("Khử chói", p.params.glare) { p.params.glare = it })

        // Bộ lọc
        val modes = row()
        modeBtns.clear()
        for (m in Enhance.Mode.values()) {
            val b = button(m.label) {
                p.params.mode = m
                refreshModeBtns(p)
                refreshPreview()
            }
            modeBtns[m] = b
            modes.addView(b)
        }
        panel.addView(scrollRow(modes))
        refreshModeBtns(p)

        val bottom = row()
        bottom.addView(button("Áp dụng bộ lọc cho mọi trang") {
            for (q in pages) q.params = p.params.copy()
            Toast.makeText(this, "Đã áp dụng cho ${pages.size} trang", Toast.LENGTH_SHORT).show()
        }, weight())
        bottom.addView(primary(button("✓ Xong") { showList() }), weight())
        panel.addView(bottom)

        root.addView(panel)
        setContentView(root)
        refreshPreview()
    }

    private fun flatLabel(p: PageState) =
        if (p.params.flatten) "〰 Làm phẳng trang cong: BẬT" else "〰 Làm phẳng trang cong: TẮT"

    private fun slider(label: String, value: Int, onSet: (Int) -> Unit): View {
        val r = row().apply { setPadding(dp(8), 0, dp(4), 0) }
        val valueText = TextView(this).apply {
            setTextColor(Color.LTGRAY)
            textSize = 12f
            minWidth = dp(30)
            text = value.toString()
        }
        r.addView(TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 13f
            minWidth = dp(72)
        })
        val sb = SeekBar(this).apply {
            max = 100
            progress = value
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) {
                    valueText.text = v.toString()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {
                    onSet(progress)
                    refreshPreview()
                }
            })
        }
        sliders.add(sb)
        r.addView(sb, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(valueText)
        return r
    }

    private fun refreshModeBtns(p: PageState) {
        for ((m, b) in modeBtns) {
            val on = m == p.params.mode
            b.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
            b.setTextColor(if (on) Color.WHITE else Color.DKGRAY)
            b.setBackgroundColor(if (on) accent else Color.parseColor("#E5E7EB"))
        }
        val enabled = p.params.mode != Enhance.Mode.ORIGINAL
        for (s in sliders) { s.isEnabled = enabled; s.alpha = if (enabled) 1f else 0.4f }
    }

    private fun refreshPreview() {
        val idx = editing
        if (idx < 0 || idx >= pages.size) return
        val p = pages[idx]
        val myGen = ++gen
        waitText.visibility = View.VISIBLE
        val maxSide = maxOf(1200, resources.displayMetrics.heightPixels)
        val params = p.params.copy()
        val rot = p.rotation
        val quad = p.quad?.copyOf()
        pool.execute {
            val bmp = try {
                val src = synchronized(this) {
                    if (editSrcIdx != idx || editSrc == null || editSrcUri != p.uri) {
                        editSrc = Enhance.load(this, p.uri, maxSide)
                        editSrcIdx = idx
                        editSrcUri = p.uri
                    }
                    editSrc
                }
                if (src == null) null else {
                    val prepared = geometry(src, rot, quad, params.flatten)
                    val out = Enhance.process(prepared, params)
                    if (prepared !== src && out !== prepared) prepared.recycle()
                    out
                }
            } catch (e: Throwable) {
                null
            }
            runOnUiThread {
                if (myGen == gen && editing == idx && !cropping) {
                    waitText.visibility = View.GONE
                    if (bmp != null) preview.setImageBitmap(bmp)
                    else waitText.apply { text = "Không đọc được ảnh"; visibility = View.VISIBLE }
                }
            }
        }
    }

    private var editSrcUri: Uri? = null

    // ───────────────────────────── Màn hình Cắt ─────────────────────────────

    private fun showCrop(idx: Int) {
        val p = pages[idx]
        cropping = true
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(Color.parseColor("#111827"))
        }
        root.addView(TextView(this).apply {
            text = "Kéo 4 góc vàng tới đúng 4 góc tờ giấy"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(8))
        })
        val cv = CropView(this)
        cv.setQuad(p.quad)
        root.addView(cv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val bar = row().apply { setPadding(dp(6), dp(4), dp(6), dp(6)) }
        bar.addView(button("Toàn trang") { cv.reset() }, weight())
        bar.addView(button("Hủy") { showEditor(idx) }, weight())
        bar.addView(primary(button("✓ Áp dụng") {
            p.quad = if (Enhance.isFullQuad(cv.quad)) null else cv.quad.copyOf()
            showEditor(idx)
        }), weight())
        root.addView(bar)
        setContentView(root)

        val rot = p.rotation
        pool.execute {
            val bmp = try {
                Enhance.load(this, p.uri, 1600)?.let { Enhance.rotate(it, rot) }
            } catch (e: Throwable) { null }
            runOnUiThread { if (cropping && bmp != null) cv.bitmap = bmp }
        }
    }

    // ───────────────────────────── Trích xuất văn bản ─────────────────────────────

    private fun runOcr(p: PageState) {
        Toast.makeText(this, "Đang nhận dạng chữ…", Toast.LENGTH_SHORT).show()
        val flat = p.params.flatten
        val rot = p.rotation
        val quad = p.quad?.copyOf()
        pool.execute {
            val bmp = try {
                Enhance.load(this, p.uri, 2400)?.let { Enhance.forOcr(geometry(it, rot, quad, flat)) }
            } catch (e: Throwable) { null }
            runOnUiThread {
                if (bmp == null) {
                    Toast.makeText(this, "Không đọc được ảnh", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                    .process(InputImage.fromBitmap(bmp, 0))
                    .addOnSuccessListener { r -> showText(r.text) }
                    .addOnFailureListener { e ->
                        Toast.makeText(this, "Lỗi nhận dạng: ${e.message}", Toast.LENGTH_LONG).show()
                    }
            }
        }
    }

    private fun showText(text: String) {
        if (text.isBlank()) {
            Toast.makeText(this, "Không tìm thấy chữ trên trang này", Toast.LENGTH_LONG).show()
            return
        }
        val box = EditText(this).apply {
            setText(text)
            textSize = 14f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            isSingleLine = false
            setTextIsSelectable(true)
            gravity = Gravity.TOP
        }
        val sv = ScrollView(this).apply {
            setPadding(dp(16), dp(8), dp(16), 0)
            addView(box)
        }
        AlertDialog.Builder(this, DLG)
            .setTitle("Văn bản trích xuất (có thể sửa)")
            .setView(sv)
            .setPositiveButton("📋 Sao chép") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("scan", box.text.toString()))
                Toast.makeText(this, "Đã sao chép", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("📤 Chia sẻ") { _, _ ->
                val i = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, box.text.toString())
                startActivity(Intent.createChooser(i, "Chia sẻ văn bản"))
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    // ───────────────────────────── Scan (Google ML Kit) ─────────────────────────────

    private fun startScan(limit: Int) {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(limit)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            // BASE: tự nhận mép + căn phẳng, KHÔNG dùng bộ lọc màu của Google (làm đen chữ ký)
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
        val ri = replaceIndex
        replaceIndex = -1
        if (resultCode == RESULT_OK) {
            val result = GmsDocumentScanningResult.fromActivityResultIntent(data)
            val uris = result?.pages?.map { it.imageUri } ?: emptyList()
            if (ri >= 0 && ri < pages.size && uris.isNotEmpty()) {
                val old = pages[ri]
                pages[ri] = PageState(uris[0], old.params.copy())
                editSrcIdx = -1
                showEditor(ri)
                return
            }
            // trang mới dùng bộ lọc của trang cuối (nếu có)
            val base = pages.lastOrNull()?.params
            uris.forEach { pages.add(PageState(it, base?.copy() ?: Enhance.Params())) }
        }
        if (pages.isEmpty()) { finish(); return }
        if (ri >= 0 && editing >= 0) showEditor(editing) else showList()
    }

    // ───────────────────────────── Xuất PDF ─────────────────────────────

    private enum class Action { SAVE, ZALO, OTHER }

    private fun export(action: Action) {
        saveName()
        if (pages.isEmpty()) {
            Toast.makeText(this, "Chưa có trang nào", Toast.LENGTH_SHORT).show()
            return
        }
        val base = Store.sanitize(docName.trim().removeSuffix(".pdf").ifEmpty { "Scan" })
        val list = pages.map { PageState(it.uri, it.params.copy(), it.rotation, it.quad?.copyOf()) }

        @Suppress("DEPRECATION")
        val progress = android.app.ProgressDialog(this, DLG).apply {
            setMessage("Đang xử lý trang 1/${list.size}…")
            setCancelable(false)
            show()
        }
        Thread {
            var saved: Store.Saved? = null
            val err: Throwable? = try {
                val out = ArrayList<PdfWriter.Page>()
                for ((i, p) in list.withIndex()) {
                    runOnUiThread { progress.setMessage("Đang xử lý trang ${i + 1}/${list.size}…") }
                    val res = render(p, 2400) ?: throw IllegalStateException("Không đọc được trang ${i + 1}")
                    val bos = ByteArrayOutputStream()
                    res.compress(Bitmap.CompressFormat.JPEG, 88, bos)
                    out.add(PdfWriter.Page(bos.toByteArray(), res.width, res.height))
                    res.recycle()
                }
                saved = Store.savePdf(this, base) { os -> PdfWriter.write(os, out) }
                null
            } catch (e: Throwable) {
                e
            }
            runOnUiThread {
                try { progress.dismiss() } catch (_: Exception) {}
                val s = saved
                if (err != null || s == null) {
                    Toast.makeText(this, "Lỗi tạo PDF: ${err?.message}", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                Toast.makeText(this, "Đã lưu: Documents/Scans/${s.name}", Toast.LENGTH_LONG).show()
                when (action) {
                    Action.SAVE -> {}
                    Action.ZALO -> Store.share(this, s, toZalo = true)
                    Action.OTHER -> Store.share(this, s, toZalo = false)
                }
            }
        }.start()
    }

    companion object {
        private const val REQ_SCAN = 77
        private val DLG = android.R.style.Theme_Material_Light_Dialog_Alert
    }
}
