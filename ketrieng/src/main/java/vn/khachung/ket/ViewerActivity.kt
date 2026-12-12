package vn.khachung.ket

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.MediaController
import android.widget.ScrollView
import android.widget.TextView
import android.widget.VideoView
import java.io.ByteArrayInputStream
import java.io.File

/** Xem ảnh / video / PDF / văn bản ngay trong app, không giải mã ra ngoài lâu dài. */
class ViewerActivity : Activity() {

    private var ids = arrayListOf<String>()
    private var pos = 0
    private lateinit var content: FrameLayout
    private lateinit var title: TextView
    private lateinit var counter: TextView
    private lateinit var topBar: LinearLayout
    private lateinit var bottomBar: LinearLayout

    private var tempFile: File? = null
    private var pdf: PdfRenderer? = null
    private var pdfFd: ParcelFileDescriptor? = null
    private var video: VideoView? = null
    private var token = 0

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        window.statusBarColor = Color.BLACK
        ids = intent.getStringArrayListExtra("ids") ?: arrayListOf()
        pos = b?.getInt("pos") ?: intent.getIntExtra("pos", 0)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        content = FrameLayout(this)
        root.addView(content, FrameLayout.LayoutParams(-1, -1))

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xCC000000.toInt()); setPadding(dp(4), dp(6), dp(8), dp(6))
        }
        topBar.addView(tb("←") { finish() })
        title = label("", 15f, Color.WHITE).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE }
        topBar.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        counter = label("", 13f, 0xFFBBBBBB.toInt()).apply { setPadding(dp(8), 0, dp(4), 0) }
        topBar.addView(counter)
        topBar.addView(tb("‹") { go(-1) })
        topBar.addView(tb("›") { go(1) })
        root.addView(topBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xCC000000.toInt()); setPadding(dp(4), dp(6), dp(4), dp(6))
        }
        root.addView(bottomBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out); out.putInt("pos", pos)
    }

    private var started = false

    override fun onResume() {
        super.onResume()
        if (!Session.unlocked) { finish(); return }
        ids.retainAll { Vault.find(it) != null }
        if (ids.isEmpty()) { finish(); return }
        if (!started) { started = true; show() }
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun tb(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t; setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        setPadding(dp(12), 0, dp(12), dp(2)); setOnClickListener { onClick() }
    }

    private fun bb(icon: String, text: String, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        addView(label(icon, 18f, Color.WHITE).apply { gravity = Gravity.CENTER })
        addView(label(text, 11f, Color.WHITE).apply { gravity = Gravity.CENTER; maxLines = 1 })
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    }

    private fun go(d: Int) {
        val n = pos + d
        if (n < 0 || n >= ids.size) return
        pos = n; show()
    }

    private fun cleanup() {
        token++
        video?.stopPlayback(); video = null
        try { pdf?.close() } catch (_: Exception) {}
        try { pdfFd?.close() } catch (_: Exception) {}
        pdf = null; pdfFd = null
        tempFile?.parentFile?.deleteRecursively(); tempFile = null
        content.removeAllViews()
    }

    private fun toggleBars() {
        val v = if (topBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        topBar.visibility = v; bottomBar.visibility = v
    }

    private fun show() {
        cleanup()
        val it = Vault.find(ids[pos]) ?: run { finish(); return }
        title.text = it.name
        counter.text = "${pos + 1}/${ids.size}"
        topBar.visibility = View.VISIBLE; bottomBar.visibility = View.VISIBLE

        bottomBar.removeAllViews()
        bottomBar.addView(bb("↗", "Chia sẻ") { Ops.share(this, listOf(it)) })
        bottomBar.addView(bb("⬇", "Xuất ra") { Ops.export(this, listOf(it)) })
        if (it.kind != "img") bottomBar.addView(bb("⧉", "Mở bằng app") { openExternal(it) })
        bottomBar.addView(bb("✎", "Đổi tên") { Ops.rename(this, it) { title.text = it.name } })
        bottomBar.addView(bb("ⓘ", "Thông tin") { info(it) })
        bottomBar.addView(bb("🗑", "Xoá") {
            Ops.delete(this, listOf(it)) {
                ids.removeAt(pos)
                if (ids.isEmpty()) finish() else { if (pos >= ids.size) pos = ids.size - 1; show() }
            }
        })

        val loading = label("Đang giải mã…", 14f, 0xFFBBBBBB.toInt()).apply { gravity = Gravity.CENTER }
        content.addView(loading, FrameLayout.LayoutParams(-1, -1))
        val my = ++token
        when {
            it.kind == "img" -> showImage(it, my)
            it.kind == "vid" -> showVideo(it, my)
            it.kind == "pdf" -> showPdf(it, my)
            (it.mime.startsWith("text/") || it.ext in setOf("txt", "csv", "json", "xml", "md", "log")) && it.size < 2_000_000 -> showText(it, my)
            else -> showInfoCard(it)
        }
    }

    private fun fail(my: Int, e: Throwable) = runOnUiThread {
        if (my != token) return@runOnUiThread
        content.removeAllViews()
        content.addView(label("Không mở được: ${e.message}", 14f, Color.WHITE).apply {
            gravity = Gravity.CENTER; setPadding(dp(24), 0, dp(24), 0)
        }, FrameLayout.LayoutParams(-1, -1))
    }

    private fun showImage(it: Item, my: Int) {
        val dm = resources.displayMetrics
        val maxSide = (maxOf(dm.widthPixels, dm.heightPixels) * 2).coerceIn(2048, 4096)
        bg.execute {
            try {
                val bytes = Vault.openData(this, it).use { s -> s.readBytes() }
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                var s = 1
                while (maxOf(o.outWidth, o.outHeight) / s > maxSide) s *= 2
                var bmp: Bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = s }) ?: error("Định dạng ảnh không hỗ trợ")
                val rot = try { Vault.exifRotation(ByteArrayInputStream(bytes)) } catch (_: Exception) { 0 }
                bmp = Vault.rotate(bmp, rot)
                runOnUiThread {
                    if (my != token) return@runOnUiThread
                    content.removeAllViews()
                    val z = ZoomImageView(this)
                    z.onSwipe = { d -> go(d) }
                    z.onTap = { toggleBars() }
                    content.addView(z, FrameLayout.LayoutParams(-1, -1))
                    z.setImageBitmap(bmp)
                }
            } catch (e: Throwable) { fail(my, e) }
        }
    }

    private fun decryptThen(it: Item, my: Int, then: (File) -> Unit) {
        bg.execute {
            try {
                val f = Vault.decryptTo(this, it, "view")
                runOnUiThread {
                    if (my != token) { f.parentFile?.deleteRecursively(); return@runOnUiThread }
                    tempFile = f
                    content.removeAllViews()
                    then(f)
                }
            } catch (e: Throwable) { fail(my, e) }
        }
    }

    private fun showVideo(it: Item, my: Int) = decryptThen(it, my) { f ->
        val v = VideoView(this)
        video = v
        val mc = MediaController(this)
        mc.setAnchorView(v)
        v.setMediaController(mc)
        v.setVideoPath(f.absolutePath)
        v.setOnPreparedListener { v.start() }
        v.setOnErrorListener { _, _, _ -> fail(my, Exception("Máy không phát được định dạng video này – thử \"Mở bằng app\"")); true }
        content.addView(v, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
    }

    private fun showPdf(it: Item, my: Int) = decryptThen(it, my) { f ->
        try {
            val fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
            val r = PdfRenderer(fd)
            pdfFd = fd; pdf = r
            val w = resources.displayMetrics.widthPixels
            val list = ListView(this).apply {
                setBackgroundColor(0xFF3A3A3A.toInt())
                dividerHeight = dp(8)
                setPadding(0, dp(56), 0, dp(64)); clipToPadding = false
            }
            list.adapter = object : BaseAdapter() {
                override fun getCount() = r.pageCount
                override fun getItem(p: Int) = p
                override fun getItemId(p: Int) = p.toLong()
                override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
                    val iv = (convert as? ImageView) ?: ImageView(this@ViewerActivity).apply {
                        adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER
                    }
                    iv.setImageBitmap(renderPage(r, p, w))
                    return iv
                }
            }
            list.setOnItemClickListener { _, _, p, _ -> zoomPage(r, p) }
            content.addView(list, FrameLayout.LayoutParams(-1, -1))
            counter.text = "${pos + 1}/${ids.size} · ${r.pageCount} trang"
        } catch (e: Throwable) { fail(my, e) }
    }

    @Synchronized
    private fun renderPage(r: PdfRenderer, p: Int, width: Int): Bitmap {
        r.openPage(p).use { page ->
            val h = (width.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bmp
        }
    }

    private fun zoomPage(r: PdfRenderer, p: Int) {
        val w = (resources.displayMetrics.widthPixels * 2.5f).toInt().coerceAtMost(3000)
        val bmp = try { renderPage(r, p, w) } catch (e: Throwable) { return }
        val z = ZoomImageView(this)
        val close = TextView(this).apply {
            text = "✕  Trang ${p + 1}"; setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = round(0xAA000000.toInt(), dp(18).toFloat()); setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        val holder = FrameLayout(this)
        holder.addView(z, FrameLayout.LayoutParams(-1, -1))
        holder.addView(close, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            setMargins(0, dp(64), dp(12), 0)
        })
        close.setOnClickListener { content.removeView(holder) }
        content.addView(holder, FrameLayout.LayoutParams(-1, -1))
        z.setImageBitmap(bmp)
    }

    private fun showText(it: Item, my: Int) {
        bg.execute {
            try {
                val txt = Vault.openData(this, it).use { s -> s.readBytes() }.toString(Charsets.UTF_8)
                runOnUiThread {
                    if (my != token) return@runOnUiThread
                    content.removeAllViews()
                    val tv = label(txt, 14f, C.TEXT).apply {
                        setTextIsSelectable(true); setPadding(dp(16), dp(64), dp(16), dp(72))
                    }
                    content.addView(ScrollView(this).apply { setBackgroundColor(Color.WHITE); addView(tv) },
                        FrameLayout.LayoutParams(-1, -1))
                }
            } catch (e: Throwable) { fail(my, e) }
        }
    }

    private fun showInfoCard(it: Item) {
        content.removeAllViews()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(32), 0, dp(32), 0)
        }
        box.addView(label(it.ext.uppercase().ifEmpty { "TỆP" }, 26f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; background = round(extColor(it.ext), dp(16).toFloat())
        }, LinearLayout.LayoutParams(dp(120), dp(120)))
        box.addView(label(it.name, 16f, Color.WHITE, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(4)) })
        box.addView(label("${fmtSize(it.size)} · cất ngày ${fmtDate(it.added)}", 13f, 0xFFBBBBBB.toInt()).apply { gravity = Gravity.CENTER })
        box.addView(btn("Mở bằng ứng dụng khác", filled = true) { openExternal(it) }.apply {
            setTextColor(C.PRIMARY); background = round(C.ACCENT, dp(10).toFloat())
        }, LinearLayout.LayoutParams(-2, dp(48)).apply { topMargin = dp(24) })
        box.addView(label("App khác chỉ nhận một bản tạm, bản này tự xoá sau 15 phút.", 12f, 0xFF999999.toInt()).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0)
        })
        content.addView(box, FrameLayout.LayoutParams(-1, -1))
    }

    private fun openExternal(it: Item) {
        val item = it
        Work(this, "Đang mở").run({ _ -> Vault.decryptTo(this, item, "out") }) { f ->
            val uri = TempProvider.uriFor(this, f)
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, it.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            i.clipData = ClipData.newRawUri(it.name, uri)
            try {
                startActivity(Intent.createChooser(i, "Mở ${it.name}").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (e: ActivityNotFoundException) {
                toast("Không có app nào mở được loại tệp này")
            }
        }
    }

    private fun info(it: Item) {
        android.app.AlertDialog.Builder(this).setTitle("Thông tin")
            .setMessage("Tên: ${it.name}\nLoại: ${it.mime}\nDung lượng: ${fmtSize(it.size)}\nCất vào két: ${fmtDate(it.added)}\nThư mục: ${it.folder.ifEmpty { "(không)" }}\n\nĐã mã hoá AES-256, chỉ mở được trong app này.")
            .setPositiveButton("OK", null).show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(req, res, data)
        Ops.onResult(this, req, res == RESULT_OK, data)
    }
}
