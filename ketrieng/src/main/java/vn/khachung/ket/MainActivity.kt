package vn.khachung.ket

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

class MainActivity : Activity() {

    companion object {
        const val RC_PICK_MEDIA = 101
        const val RC_PICK_FILE = 102
        const val RC_CAMERA = 103
        const val RC_VIDEO = 104
        const val RC_DELETE_MEDIA = 105
        const val RC_BACKUP = 106
        const val RC_RESTORE = 107

        const val ALL = "\u0000all"
        const val MEDIA = "\u0000media"
        const val DOCS = "\u0000docs"
    }

    private val main = Handler(Looper.getMainLooper())
    private var showing = "" // "lock" | "vault"

    /** Tệp nhận được khi két còn khoá (chia sẻ từ app khác / camera) → nhập sau khi mở khoá. */
    private val pendingUris = mutableListOf<Uri>()
    private var pendingText: String? = null
    private var pendingDeleteAsk = false

    // trạng thái danh sách
    private var folder = ALL
    private var query = ""
    private val selected = linkedSetOf<String>()
    private var shown: List<Item> = emptyList()

    private lateinit var grid: GridView
    private lateinit var chips: LinearLayout
    private lateinit var bottom: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var empty: TextView
    private val adapter = GridAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        window.statusBarColor = C.PRIMARY
        savedInstanceState?.getString("folder")?.let { folder = it }
        collectShare(intent)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("folder", folder)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        collectShare(intent)
        if (Session.unlocked && showing == "vault") processPending()
    }

    override fun onResume() {
        super.onResume()
        if (!Session.unlocked) {
            if (showing != "lock") showLock()
        } else if (showing != "vault") {
            openVault()
        } else {
            refresh()
        }
    }

    @Suppress("DEPRECATION")
    private fun collectShare(i: Intent?) {
        i ?: return
        when (i.action) {
            Intent.ACTION_SEND -> {
                val u = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (u != null) pendingUris.add(u)
                else i.getStringExtra(Intent.EXTRA_TEXT)?.let { pendingText = it }
            }
            Intent.ACTION_SEND_MULTIPLE ->
                i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { pendingUris.addAll(it) }
            else -> return
        }
        pendingDeleteAsk = true
        // tránh nhập lại khi xoay màn hình
        i.action = Intent.ACTION_MAIN
    }

    // =====================================================================
    //  MÀN HÌNH KHOÁ
    // =====================================================================

    private var entered = StringBuilder()
    private var firstPin: String? = null
    private lateinit var dots: TextView
    private lateinit var lockMsg: TextView

    private fun showLock() {
        showing = "lock"
        entered.clear(); firstPin = null
        val setup = !Prefs.hasPin(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(C.PRIMARY)
            setPadding(dp(24), dp(56), dp(24), dp(24))
        }
        root.addView(label("Két Riêng", 26f, C.ACCENT, true).apply { gravity = Gravity.CENTER })
        lockMsg = label(if (setup) "Tạo mã PIN mới (4–8 số)" else "Nhập mã PIN", 16f, Color.WHITE).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(18), 0, dp(10))
        }
        root.addView(lockMsg)
        dots = label("", 30f, C.ACCENT, true).apply {
            gravity = Gravity.CENTER; letterSpacing = 0.3f; minHeight = dp(48)
        }
        root.addView(dots)

        val pad = GridLayout(this).apply { columnCount = 3; rowCount = 4 }
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9",
            if (!setup && Prefs.biometric(this)) "☝" else "", "0", "⌫")
        keys.forEach { k ->
            val t = TextView(this).apply {
                text = k; gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (k == "☝") 26f else 28f)
                setTextColor(Color.WHITE)
                if (k.isNotEmpty()) {
                    background = round(0x22FFFFFF, dp(36).toFloat())
                    setOnClickListener { key(k, setup) }
                }
            }
            pad.addView(t, GridLayout.LayoutParams().apply {
                width = dp(72); height = dp(72); setMargins(dp(12), dp(8), dp(12), dp(8))
            })
        }
        root.addView(pad, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(16)
        })
        root.addView(btn("Mở", filled = false) { submit(setup) }.apply {
            setTextColor(C.ACCENT); background = round(Color.TRANSPARENT, dp(10).toFloat(), dp(1), C.ACCENT)
        }, LinearLayout.LayoutParams(dp(160), dp(48)).apply { topMargin = dp(16) })
        if (setup) root.addView(label(
            "Ảnh và tệp cất trong két được mã hoá, nằm trong vùng nhớ riêng của app: Thư viện ảnh, app Tệp và các app khác không thấy được.\n\nHãy nhớ kỹ mã PIN – quên PIN thì không mở được két.",
            13f, 0xCCFFFFFF.toInt()
        ).apply { gravity = Gravity.CENTER; setPadding(0, dp(24), 0, 0) })

        setContentView(root)
        if (!setup && Prefs.biometric(this)) main.postDelayed({ if (showing == "lock") biometric() }, 300)
    }

    private fun key(k: String, setup: Boolean) {
        when (k) {
            "⌫" -> if (entered.isNotEmpty()) entered.setLength(entered.length - 1)
            "☝" -> { biometric(); return }
            else -> if (entered.length < 8) entered.append(k)
        }
        dots.text = "●".repeat(entered.length)
        if (!setup && entered.length == Prefs.pinLength(this)) submit(false)
    }

    private fun submit(setup: Boolean) {
        val pin = entered.toString()
        if (setup) {
            if (pin.length < 4) { lockMsg.text = "Mã PIN cần ít nhất 4 số"; return }
            if (firstPin == null) {
                firstPin = pin; entered.clear(); dots.text = ""
                lockMsg.text = "Nhập lại mã PIN để xác nhận"
            } else if (firstPin == pin) {
                lockMsg.text = "Đang tạo két…"
                bg.execute {
                    Prefs.setPin(this, pin)
                    runOnUiThread { unlocked() }
                }
            } else {
                firstPin = null; entered.clear(); dots.text = ""
                lockMsg.text = "Hai lần nhập không khớp. Tạo lại mã PIN mới"
            }
            return
        }
        val wait = Prefs.waitSeconds(this)
        if (wait > 0) {
            entered.clear(); dots.text = ""
            lockMsg.text = "Nhập sai nhiều lần. Thử lại sau $wait giây"
            return
        }
        if (pin.isEmpty()) return
        lockMsg.text = "Đang kiểm tra…"
        bg.execute {
            val ok = Prefs.checkPin(this, pin)
            runOnUiThread {
                if (ok) { Prefs.setFails(this, 0); unlocked() }
                else {
                    val f = Prefs.fails(this) + 1
                    Prefs.setFails(this, f)
                    entered.clear(); dots.text = ""
                    lockMsg.text = if (f >= 5) "Sai mã PIN. Thử lại sau ${Prefs.waitSeconds(this)} giây"
                    else "Sai mã PIN (còn ${5 - f} lần trước khi bị chờ)"
                }
            }
        }
    }

    private fun biometric(onOk: () -> Unit = { Prefs.setFails(this, 0); unlocked() }) {
        try {
            val p = BiometricPrompt.Builder(this)
                .setTitle("Mở Két Riêng")
                .setSubtitle("Dùng vân tay hoặc khuôn mặt")
                .setNegativeButton("Dùng mã PIN", mainExecutor) { _, _ -> }
                .build()
            p.authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { onOk() }
            })
        } catch (e: Exception) {
            toast("Máy chưa cài vân tay/khuôn mặt")
        }
    }

    private fun unlocked() {
        Session.unlocked = true
        openVault()
    }

    // =====================================================================
    //  MÀN HÌNH KÉT
    // =====================================================================

    private fun openVault() {
        showing = "vault"
        val w = Work(this, "Đang mở két")
        w.run({ Vault.load(this) }) {
            buildVault()
            refresh()
            processPending()
        }
    }

    private fun buildVault() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.BG) }

        // Thanh trên
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(C.PRIMARY); setPadding(dp(16), dp(10), dp(6), dp(10))
        }
        titleView = label("Két Riêng", 20f, C.ACCENT, true)
        top.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(iconBtn("🔒") { lockNow() })
        top.addView(iconBtn("⋮") { menu() })
        root.addView(top)

        // Tìm kiếm
        val search = EditText(this).apply {
            hint = "Tìm theo tên tệp…"; setSingleLine(); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = round(Color.WHITE, dp(10).toFloat(), dp(1), 0xFFE5E7EB.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(8)); setText(query)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { query = s?.toString() ?: ""; refresh() }
            })
        }
        root.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(12), dp(10), dp(12), dp(4))
        })

        // Thư mục
        chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(4), dp(8), dp(4)) }
        root.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) })

        // Lưới
        val frame = FrameLayout(this)
        grid = GridView(this).apply {
            numColumns = GridView.AUTO_FIT
            columnWidth = dp(108)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            horizontalSpacing = dp(4); verticalSpacing = dp(4)
            setPadding(dp(6), dp(6), dp(6), dp(6)); clipToPadding = false
            adapter = this@MainActivity.adapter
            setOnItemClickListener { _, _, pos, _ -> tapItem(pos) }
            setOnItemLongClickListener { _, _, pos, _ -> toggle(shown[pos].id); true }
        }
        empty = label("", 15f, C.MUTED).apply { gravity = Gravity.CENTER; setPadding(dp(32), 0, dp(32), 0) }
        frame.addView(grid)
        frame.addView(empty, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Thanh dưới
        bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.WHITE)
            setPadding(dp(4), dp(6), dp(4), dp(6)); elevation = dp(8).toFloat()
        }
        root.addView(bottom)
        setContentView(root)
    }

    private fun iconBtn(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t; setTextColor(C.ACCENT); setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        gravity = Gravity.CENTER; setPadding(dp(12), dp(4), dp(12), dp(4))
        setOnClickListener { onClick() }
    }

    private fun barBtn(icon: String, text: String, color: Int = C.PRIMARY, onClick: () -> Unit) =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(4))
            addView(label(icon, 20f, color).apply { gravity = Gravity.CENTER })
            addView(label(text, 11f, color).apply { gravity = Gravity.CENTER; maxLines = 1 })
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

    private fun refresh() {
        if (showing != "vault" || !::grid.isInitialized) return
        val all = synchronized(Vault) { Vault.items.toList() }
        selected.retainAll(all.map { it.id }.toSet())
        if (folder !in listOf(ALL, MEDIA, DOCS) && folder !in Vault.folders) folder = ALL
        val q = query.trim().lowercase()
        shown = all.filter {
            when (folder) {
                ALL -> true
                MEDIA -> it.kind == "img" || it.kind == "vid"
                DOCS -> it.kind == "pdf" || it.kind == "file"
                else -> it.folder == folder
            } && (q.isEmpty() || it.name.lowercase().contains(q))
        }.sortedByDescending { it.added }
        adapter.notifyDataSetChanged()

        val total = all.sumOf { it.size }
        titleView.text = if (selected.isEmpty()) "Két Riêng" else "Đã chọn ${selected.size}"
        empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        empty.text = if (all.isEmpty())
            "Két đang trống.\n\nBấm Chụp ảnh / Ảnh, video / Tệp ở dưới để cất vào két.\nHoặc ở Thư viện ảnh, app Tệp, Zalo… chọn Chia sẻ → \"Két Riêng\"."
        else "Không có tệp nào ở đây."
        buildChips(all.size, total)
        buildBottom()
    }

    private fun buildChips(count: Int, total: Long) {
        chips.removeAllViews()
        fun chip(text: String, key: String?, onLong: (() -> Unit)? = null) {
            val on = key != null && key == folder
            chips.addView(TextView(this).apply {
                this.text = text; setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(if (on) Color.WHITE else C.PRIMARY)
                background = round(if (on) C.PRIMARY else Color.WHITE, dp(16).toFloat(), dp(1), C.PRIMARY)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                setOnClickListener {
                    if (key == null) newFolder(null) else { folder = key; selected.clear(); refresh() }
                }
                onLong?.let { l -> setOnLongClickListener { l(); true } }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(4), 0, dp(4), 0)
            })
        }
        chip("Tất cả · $count · ${fmtSize(total)}", ALL)
        chip("Ảnh & video", MEDIA)
        chip("Tài liệu", DOCS)
        Vault.folders.forEach { f -> chip("📁 $f", f) { folderMenu(f) } }
        chip("＋ Thư mục", null)
    }

    private fun buildBottom() {
        bottom.removeAllViews()
        if (selected.isEmpty()) {
            bottom.addView(barBtn("📷", "Chụp ảnh") { camera(false) })
            bottom.addView(barBtn("🎥", "Quay video") { camera(true) })
            bottom.addView(barBtn("🖼", "Ảnh, video") { pick(true) })
            bottom.addView(barBtn("📄", "Tệp") { pick(false) })
        } else {
            val list = selectedItems()
            bottom.addView(barBtn("↗", "Chia sẻ") { Ops.share(this, list) })
            bottom.addView(barBtn("⬇", "Xuất ra") { Ops.export(this, list) })
            bottom.addView(barBtn("📁", "Thư mục") { moveTo(list) })
            if (list.size == 1) bottom.addView(barBtn("✎", "Đổi tên") { Ops.rename(this, list[0]) { selected.clear(); refresh() } })
            bottom.addView(barBtn("🗑", "Xoá", C.DANGER) { Ops.delete(this, list) { selected.clear(); refresh() } })
            bottom.addView(barBtn(if (selected.size == shown.size) "☐" else "☑", if (selected.size == shown.size) "Bỏ chọn" else "Chọn hết") {
                if (selected.size == shown.size) selected.clear() else selected.addAll(shown.map { it.id })
                refresh()
            })
        }
    }

    private fun selectedItems() = selected.mapNotNull { Vault.find(it) }

    private fun toggle(id: String) {
        if (!selected.remove(id)) selected.add(id)
        refresh()
    }

    private fun tapItem(pos: Int) {
        val it = shown.getOrNull(pos) ?: return
        if (selected.isNotEmpty()) { toggle(it.id); return }
        startActivity(Intent(this, ViewerActivity::class.java)
            .putStringArrayListExtra("ids", ArrayList(shown.map { s -> s.id }))
            .putExtra("pos", pos))
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (showing == "vault" && selected.isNotEmpty()) { selected.clear(); refresh(); return }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    private fun lockNow() {
        Session.lock(this)
        showLock()
    }

    // ------------------------- Thư mục -------------------------

    private fun newFolder(moveList: List<Item>?) {
        ask("Thư mục mới", "Tên thư mục (VD: Giấy tờ, Hợp đồng)") { n ->
            val name = Vault.uniqueFolderName(n)
            if (name.isEmpty()) return@ask
            if (name !in Vault.folders) Vault.folders.add(name)
            moveList?.forEach { it.folder = name }
            folder = name; selected.clear()
            bg.execute { Vault.save(this); runOnUiThread { refresh() } }
        }
    }

    private fun moveTo(list: List<Item>) {
        val names = listOf("(Không thuộc thư mục nào)") + Vault.folders + listOf("＋ Thư mục mới…")
        AlertDialog.Builder(this).setTitle("Chuyển ${list.size} tệp vào")
            .setItems(names.toTypedArray()) { _, i ->
                when (i) {
                    names.size - 1 -> newFolder(list)
                    else -> {
                        val f = if (i == 0) "" else Vault.folders[i - 1]
                        list.forEach { it.folder = f }
                        selected.clear()
                        bg.execute { Vault.save(this); runOnUiThread { refresh() } }
                    }
                }
            }.show()
    }

    private fun folderMenu(f: String) {
        AlertDialog.Builder(this).setTitle("📁 $f")
            .setItems(arrayOf("Đổi tên thư mục", "Xoá thư mục (giữ lại tệp)")) { _, i ->
                if (i == 0) ask("Đổi tên thư mục", "Tên mới", f) { n ->
                    val name = Vault.uniqueFolderName(n)
                    if (name.isEmpty() || name in Vault.folders) return@ask
                    Vault.folders[Vault.folders.indexOf(f)] = name
                    Vault.items.filter { it.folder == f }.forEach { it.folder = name }
                    if (folder == f) folder = name
                    bg.execute { Vault.save(this); runOnUiThread { refresh() } }
                } else {
                    Vault.folders.remove(f)
                    Vault.items.filter { it.folder == f }.forEach { it.folder = "" }
                    if (folder == f) folder = ALL
                    bg.execute { Vault.save(this); runOnUiThread { refresh() } }
                }
            }.show()
    }

    private fun targetFolder() = if (folder in listOf(ALL, MEDIA, DOCS)) "" else folder

    // ------------------------- Nhập tệp -------------------------

    private fun pick(media: Boolean) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (media) {
            i.type = "*/*"
            i.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
        } else i.type = "*/*"
        Session.externalOp = true
        try { startActivityForResult(i, if (media) RC_PICK_MEDIA else RC_PICK_FILE) }
        catch (e: Exception) { Session.externalOp = false; toast("Không mở được bộ chọn tệp") }
    }

    private fun camera(video: Boolean) {
        val name = if (video) "VID_${stamp()}.mp4" else "IMG_${stamp()}.jpg"
        val f = TempProvider.newFile(this, "cam", name)
        val uri = TempProvider.uriFor(this, f)
        Prefs.setPendingCamera(this, f.absolutePath)
        val i = Intent(if (video) MediaStore.ACTION_VIDEO_CAPTURE else MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri(name, uri)
        Session.externalOp = true
        try { startActivityForResult(i, if (video) RC_VIDEO else RC_CAMERA) }
        catch (e: Exception) { Session.externalOp = false; toast("Không tìm thấy app Camera") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(req, res, data)
        if (Ops.onResult(this, req, res == RESULT_OK, data)) return
        Session.externalOp = false
        val ok = res == RESULT_OK
        when (req) {
            RC_PICK_MEDIA, RC_PICK_FILE -> if (ok && data != null) {
                val uris = mutableListOf<Uri>()
                data.clipData?.let { c -> for (k in 0 until c.itemCount) uris.add(c.getItemAt(k).uri) }
                if (uris.isEmpty()) data.data?.let { uris.add(it) }
                pendingUris.addAll(uris); pendingDeleteAsk = true
                if (Session.unlocked) processPending()
            }
            RC_CAMERA, RC_VIDEO -> {
                val path = Prefs.pendingCamera(this)
                Prefs.setPendingCamera(this, null)
                val f = path?.let { File(it) }
                if (ok && f != null && f.exists() && f.length() > 0) {
                    pendingUris.add(Uri.fromFile(f))
                } else {
                    f?.parentFile?.deleteRecursively()
                    // Một số app camera bỏ qua chỗ lưu được chỉ định và tự lưu vào Thư viện
                    if (ok) data?.data?.let { pendingUris.add(it); pendingDeleteAsk = true }
                }
                if (Session.unlocked) processPending()
            }
            RC_DELETE_MEDIA -> toast(if (ok) "Đã xoá bản gốc khỏi Thư viện ảnh" else "Bản gốc vẫn còn trong máy")
            RC_BACKUP -> if (ok && data?.data != null) doBackup(data.data!!)
            RC_RESTORE -> if (ok && data?.data != null) doRestore(data.data!!)
        }
    }

    private fun processPending() {
        if (!Session.unlocked || showing != "vault" || !::grid.isInitialized) return
        val text = pendingText
        if (pendingUris.isEmpty() && text == null) return
        val uris = pendingUris.toList()
        pendingUris.clear(); pendingText = null
        val askDelete = pendingDeleteAsk
        pendingDeleteAsk = false
        val target = targetFolder()
        Work(this, "Đang cất vào két").run({ w ->
            val okUris = mutableListOf<Uri>()
            val errors = mutableListOf<String>()
            if (text != null) {
                val f = TempProvider.newFile(this, "cam", "Ghi chú ${stamp()}.txt")
                f.writeText(text)
                Vault.import(this, Uri.fromFile(f), target)
                f.parentFile?.deleteRecursively()
            }
            uris.forEachIndexed { i, u ->
                w.say("${i + 1}/${uris.size}")
                try {
                    Vault.import(this, u, target)
                    if (u.scheme == "file") File(u.path!!).parentFile?.deleteRecursively() else okUris.add(u)
                } catch (e: Exception) {
                    errors.add(Vault.nameOf(this, u) + ": " + (e.message ?: "lỗi"))
                }
            }
            Vault.save(this)
            Pair(okUris, errors)
        }) { (okUris, errors) ->
            refresh()
            val n = uris.size - errors.size + (if (text != null) 1 else 0)
            toast("Đã cất $n tệp vào két (đã mã hoá)")
            if (errors.isNotEmpty()) {
                AlertDialog.Builder(this).setTitle("Không cất được ${errors.size} tệp")
                    .setMessage(errors.joinToString("\n")).setPositiveButton("OK", null).show()
            }
            if (askDelete && okUris.isNotEmpty()) askDeleteOriginals(okUris)
        }
    }

    private fun askDeleteOriginals(uris: List<Uri>) {
        AlertDialog.Builder(this).setTitle("Xoá bản gốc ngoài máy?")
            .setMessage("Két đã giữ bản mã hoá của ${uris.size} tệp. Xoá bản gốc để chúng không còn trong Thư viện ảnh / app Tệp?\n\n(Bản gốc có thể nằm trong Thùng rác của Thư viện ảnh thêm 30 ngày – nên dọn cả Thùng rác.)")
            .setPositiveButton("Xoá bản gốc") { _, _ -> deleteOriginals(uris) }
            .setNegativeButton("Giữ lại", null).show()
    }

    private fun deleteOriginals(uris: List<Uri>) {
        val media = uris.filter { it.authority == MediaStore.AUTHORITY }
        val docs = uris - media.toSet()
        var failed = 0
        docs.forEach { u ->
            val okDel = try { DocumentsContract.deleteDocument(contentResolver, u) } catch (e: Exception) {
                try { contentResolver.delete(u, null, null) > 0 } catch (e2: Exception) { false }
            }
            if (!okDel) failed++
        }
        if (media.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    val pi = MediaStore.createDeleteRequest(contentResolver, media)
                    Session.externalOp = true
                    startIntentSenderForResult(pi.intentSender, RC_DELETE_MEDIA, null, 0, 0, 0)
                } catch (e: Exception) { Session.externalOp = false; failed += media.size }
            } else {
                media.forEach { u -> try { if (contentResolver.delete(u, null, null) == 0) failed++ } catch (e: Exception) { failed++ } }
            }
        }
        if (failed > 0) AlertDialog.Builder(this).setTitle("Chưa xoá được $failed bản gốc")
            .setMessage("App nguồn không cho xoá từ bên ngoài. Anh xoá thủ công trong Thư viện ảnh / app Tệp nhé – bản trong két vẫn an toàn.")
            .setPositiveButton("OK", null).show()
        else if (media.isEmpty()) toast("Đã xoá bản gốc")
    }

    // ------------------------- Menu -------------------------

    private fun menu() {
        val bio = Prefs.biometric(this)
        val graceTxt = when (Prefs.graceMs(this)) { 0L -> "ngay"; 60_000L -> "sau 1 phút"; else -> "sau 5 phút" }
        val items = arrayOf(
            "Đổi mã PIN",
            if (bio) "Tắt mở khoá bằng vân tay/khuôn mặt" else "Bật mở khoá bằng vân tay/khuôn mặt",
            "Tự khoá khi rời app: $graceTxt",
            "Sao lưu toàn bộ ra 1 tệp…",
            "Khôi phục từ tệp sao lưu…",
            "Giới thiệu & lưu ý"
        )
        AlertDialog.Builder(this).setTitle("Két Riêng").setItems(items) { _, i ->
            when (i) {
                0 -> changePin()
                1 -> if (bio) { Prefs.setBiometric(this, false); toast("Đã tắt") }
                     else biometric { Prefs.setBiometric(this, true); toast("Đã bật mở khoá bằng sinh trắc học") }
                2 -> AlertDialog.Builder(this).setTitle("Tự khoá khi rời app")
                    .setItems(arrayOf("Ngay lập tức (an toàn nhất)", "Sau 1 phút", "Sau 5 phút")) { _, k ->
                        Prefs.setGraceMs(this, listOf(0L, 60_000L, 300_000L)[k])
                    }.show()
                3 -> backup()
                4 -> restore()
                5 -> about()
            }
        }.show()
    }

    private fun changePin() {
        ask("Đổi mã PIN", "Mã PIN hiện tại", password = true, numeric = true) { old ->
            bg.execute {
                val ok = Prefs.checkPin(this, old)
                runOnUiThread {
                    if (!ok) { toast("Sai mã PIN hiện tại"); return@runOnUiThread }
                    ask("Mã PIN mới", "4–8 số", password = true, numeric = true) { p1 ->
                        if (p1.length !in 4..8 || !p1.all { it.isDigit() }) { toast("Mã PIN phải gồm 4–8 chữ số"); return@ask }
                        ask("Nhập lại mã PIN mới", "", password = true, numeric = true) { p2 ->
                            if (p1 != p2) { toast("Hai lần nhập không khớp"); return@ask }
                            bg.execute { Prefs.setPin(this, p1); runOnUiThread { toast("Đã đổi mã PIN") } }
                        }
                    }
                }
            }
        }
    }

    private var backupPass: String? = null

    private fun backup() {
        AlertDialog.Builder(this).setTitle("Sao lưu toàn bộ két")
            .setMessage("Tạo 1 tệp .ketbak chứa toàn bộ ảnh, tệp và thư mục, mã hoá bằng MẬT KHẨU SAO LƯU anh đặt riêng.\n\nNên lưu tệp này lên Google Drive/máy tính. Khi đổi điện thoại hoặc cài lại app: cài Két Riêng → Khôi phục → nhập đúng mật khẩu.\n\nQuên mật khẩu sao lưu = không mở được tệp sao lưu.")
            .setPositiveButton("Tiếp tục") { _, _ ->
                ask("Mật khẩu sao lưu", "Ít nhất 8 ký tự", password = true) { p1 ->
                    if (p1.length < 8) { toast("Mật khẩu cần ít nhất 8 ký tự"); return@ask }
                    ask("Nhập lại mật khẩu sao lưu", "", password = true) { p2 ->
                        if (p1 != p2) { toast("Hai lần nhập không khớp"); return@ask }
                        backupPass = p1
                        Session.externalOp = true
                        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/octet-stream")
                            .putExtra(Intent.EXTRA_TITLE, "KetRieng_${stamp()}.ketbak"), RC_BACKUP)
                    }
                }
            }.setNegativeButton("Huỷ", null).show()
    }

    private fun doBackup(uri: Uri) {
        val pass = backupPass ?: return
        backupPass = null
        Work(this, "Đang sao lưu").run({ w ->
            val out = contentResolver.openOutputStream(uri, "wt") ?: error("Không ghi được tệp sao lưu")
            Vault.backup(this, out, pass) { i, n -> w.say("$i/$n tệp") }
            Vault.items.size
        }) { n -> toast("Đã sao lưu $n tệp") }
    }

    private fun restore() {
        Session.externalOp = true
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*"), RC_RESTORE)
    }

    private fun doRestore(uri: Uri) {
        ask("Mật khẩu sao lưu", "Mật khẩu đã đặt khi sao lưu", password = true) { pass ->
            Work(this, "Đang khôi phục").run({ w ->
                val inp = contentResolver.openInputStream(uri) ?: error("Không đọc được tệp")
                inp.use { Vault.restore(this, it, pass) { n -> w.say("Đã khôi phục $n tệp…") } }
            }) { n -> refresh(); toast("Đã khôi phục $n tệp") }
        }
    }

    private fun about() {
        AlertDialog.Builder(this).setTitle("Két Riêng 1.0")
            .setMessage(
                "• Ảnh, video, tệp được chép vào vùng nhớ riêng của app và mã hoá AES-256 bằng khoá nằm trong chip bảo mật của máy. Thư viện ảnh, app Tệp, máy tính cắm cáp đều không thấy.\n\n" +
                "• Chụp ảnh/quay video từ trong app: ảnh đi thẳng vào két, không qua Thư viện ảnh.\n\n" +
                "• Màn hình app bị chặn chụp/ghi màn hình và ẩn nội dung trong danh sách app gần đây.\n\n" +
                "• Sai PIN 5 lần sẽ phải chờ, thời gian chờ tăng dần.\n\n" +
                "• LƯU Ý: Gỡ app hoặc \"Xoá dữ liệu\" app = mất toàn bộ két. Hãy Sao lưu định kỳ (menu ⋮)."
            ).setPositiveButton("OK", null).show()
    }

    // ------------------------- Lưới -------------------------

    private inner class GridAdapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(p: Int) = shown[p]
        override fun getItemId(p: Int) = p.toLong()

        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val cell = (convert as? SquareFrame) ?: makeCell()
            val it = shown[p]
            val img = cell.getChildAt(0) as ImageView
            val ext = cell.getChildAt(1) as TextView
            val name = cell.getChildAt(2) as TextView
            val play = cell.getChildAt(3) as TextView
            val check = cell.getChildAt(4) as TextView

            if (it.hasThumb) {
                Thumbs.load(this@MainActivity, it.id, img); img.visibility = View.VISIBLE; ext.visibility = View.GONE
            } else {
                img.tag = null; img.setImageDrawable(null); img.visibility = View.GONE
                ext.visibility = View.VISIBLE
                ext.text = it.ext.uppercase().ifEmpty { "TỆP" }.take(5)
                ext.background = round(extColor(it.ext), 0f)
            }
            val showName = it.kind != "img"
            name.visibility = if (showName) View.VISIBLE else View.GONE
            name.text = it.name
            play.visibility = if (it.kind == "vid") View.VISIBLE else View.GONE
            val sel = it.id in selected
            check.visibility = if (selected.isNotEmpty()) View.VISIBLE else View.GONE
            check.text = if (sel) "✓" else ""
            check.background = round(if (sel) C.PRIMARY else 0x66000000, dp(12).toFloat(), dp(2), Color.WHITE)
            cell.foreground = if (sel) round(0x330F3D3E, 0f, dp(3), C.PRIMARY) else null
            return cell
        }

        private fun makeCell(): SquareFrame {
            val f = SquareFrame(this@MainActivity)
            f.setBackgroundColor(0xFFE7E5E0.toInt())
            f.addView(ImageView(this@MainActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP },
                FrameLayout.LayoutParams(-1, -1))
            f.addView(TextView(this@MainActivity).apply {
                gravity = Gravity.CENTER; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); setPadding(0, 0, 0, dp(20))
            }, FrameLayout.LayoutParams(-1, -1))
            f.addView(TextView(this@MainActivity).apply {
                setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                maxLines = 2; ellipsize = TextUtils.TruncateAt.MIDDLE
                setBackgroundColor(0x99000000.toInt()); setPadding(dp(5), dp(3), dp(5), dp(3))
            }, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            f.addView(TextView(this@MainActivity).apply {
                text = "▶"; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                background = round(0x88000000.toInt(), dp(16).toFloat())
            }, FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER))
            f.addView(TextView(this@MainActivity).apply {
                gravity = Gravity.CENTER; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
            }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(6), dp(6), 0) })
            return f
        }
    }
}

fun extColor(ext: String): Int = when (ext) {
    "pdf" -> 0xFFB42318.toInt()
    "doc", "docx" -> 0xFF1D4ED8.toInt()
    "xls", "xlsx", "csv" -> 0xFF15803D.toInt()
    "ppt", "pptx" -> 0xFFC2410C.toInt()
    "dwg", "dxf" -> 0xFF7C3AED.toInt()
    "zip", "rar", "7z" -> 0xFF92400E.toInt()
    "txt" -> 0xFF475569.toInt()
    else -> 0xFF0F3D3E.toInt()
}
