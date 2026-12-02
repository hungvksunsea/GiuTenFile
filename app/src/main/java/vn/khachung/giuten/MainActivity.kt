package vn.khachung.giuten

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private val accent = Color.parseColor("#0F766E")
    private val dateFmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("vi", "VN"))

    private lateinit var listView: ListView
    private lateinit var pathView: TextView
    private lateinit var permBar: LinearLayout
    private lateinit var selBar: LinearLayout
    private lateinit var selText: TextView
    private lateinit var searchBox: EditText
    private lateinit var sortBtn: Button
    private lateinit var emptyView: TextView

    private val adapter = FileAdapter()
    private val root: File = Environment.getExternalStorageDirectory()
    private var cwd: File = root
    private var homeMode = true
    private var homeGen = 0
    private val pinnedSet = HashSet<String>()
    private var allEntries: List<File> = emptyList()
    private val selected = LinkedHashSet<File>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ───────────────────────────── Vòng đời ─────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Giữ Tên File"
        Incoming.cleanOld(this)

        val saved = savedInstanceState?.getString("cwd") ?: Prefs.lastDir(this)
        if (saved != null) {
            val f = File(saved)
            if (f.isDirectory) cwd = f
        }
        homeMode = savedInstanceState?.getBoolean("home", true) ?: true
        setContentView(buildUi())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("cwd", cwd.absolutePath)
        outState.putBoolean("home", homeMode)
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionBar()
        load()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            selected.isNotEmpty() -> clearSelection()
            searchBox.text.isNotEmpty() -> searchBox.setText("")
            homeMode -> super.onBackPressed()
            else -> goUp()
        }
    }

    // ───────────────────────────── Giao diện ─────────────────────────────

    private fun buildUi(): View {
        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(Color.WHITE)
        }

        // Thanh cảnh báo quyền
        permBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#FEF3C7"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(TextView(context).apply {
                text = "App cần quyền \"Truy cập tất cả tệp\" để duyệt thư mục như trình quản lý file.\n" +
                        "Nếu không muốn cấp, vẫn dùng được nút \"Chọn file…\" hoặc chia sẻ từ app Tệp."
                setTextColor(Color.parseColor("#78350F"))
                textSize = 13f
            })
            addView(button("Cấp quyền truy cập tệp") { requestAccess() })
        }
        rootLayout.addView(permBar)

        // Lối tắt
        val shortcuts = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), dp(6), dp(6), 0)
        }
        shortcuts.addView(button("🏠 Trang chính") { goHome() })
        shortcuts.addView(button("📷 Scan") {
            val i = packageManager.getLaunchIntentForPackage("vn.khachung.scan")
            if (i != null) startActivity(i)
            else Toast.makeText(this, "Chưa cài app \"Scan Giữ Màu\" – tải ở trang Releases", Toast.LENGTH_LONG).show()
        })
        shortcuts.addView(button("📸 Ảnh gốc") {
            val cam = File(root, "DCIM/Camera")
            open(if (cam.isDirectory) cam else File(root, Environment.DIRECTORY_DCIM))
            Prefs.setSortRecent(this, true)
            sortBtn.text = sortLabel()
            load()
        })
        shortcuts.addView(button("📂 Chọn file…") { pickWithSystem() })
        shortcuts.addView(button("Bộ nhớ") { open(root) })
        for ((label, dir) in listOf(
            "Download" to Environment.DIRECTORY_DOWNLOADS,
            "Documents" to Environment.DIRECTORY_DOCUMENTS,
            "DCIM" to Environment.DIRECTORY_DCIM,
            "Pictures" to Environment.DIRECTORY_PICTURES
        )) {
            shortcuts.addView(button(label) { open(File(root, dir)) })
        }
        // Thẻ nhớ (nếu có)
        getExternalFilesDirs(null).drop(1).filterNotNull().forEach { d ->
            val sd = File(d.absolutePath.substringBefore("/Android/"))
            if (sd.isDirectory) shortcuts.addView(button("Thẻ nhớ") { open(sd) })
        }
        shortcuts.addView(button("⚙ Cài đặt") { showSettings() })
        rootLayout.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(shortcuts)
        })

        // Đường dẫn + lên thư mục cha + sắp xếp
        val pathRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
        }
        pathRow.addView(button("⬆") { if (!homeMode) goUp() })
        pathView = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.DKGRAY)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.START
        }
        pathRow.addView(pathView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sortBtn = button(sortLabel()) {
            Prefs.setSortRecent(this, !Prefs.sortRecent(this))
            sortBtn.text = sortLabel()
            load()
        }
        pathRow.addView(sortBtn)
        rootLayout.addView(pathRow)

        // Ô tìm kiếm
        searchBox = EditText(this).apply {
            hint = "🔍 Lọc theo tên trong thư mục này"
            isSingleLine = true
            textSize = 14f
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = applyFilter()
            })
        }
        rootLayout.addView(searchBox, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(10), 0, dp(10), 0) })

        // Danh sách
        emptyView = TextView(this).apply {
            text = "Thư mục trống"
            gravity = Gravity.CENTER
            setTextColor(Color.GRAY)
            visibility = View.GONE
        }
        listView = ListView(this).apply {
            adapter = this@MainActivity.adapter
            setOnItemClickListener { _, _, pos, _ -> onTap(this@MainActivity.adapter.items[pos]) }
            setOnItemLongClickListener { _, _, pos, _ ->
                val f = this@MainActivity.adapter.items[pos]
                if (f.isFile) toggle(f) else folderMenu(f)
                true
            }
        }
        rootLayout.addView(emptyView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)))
        rootLayout.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Thanh chọn nhiều
        selBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#CCFBF1"))
            setPadding(dp(12), dp(6), dp(6), dp(6))
            visibility = View.GONE
        }
        selText = TextView(this).apply { textSize = 15f; setTypeface(null, Typeface.BOLD) }
        selBar.addView(selText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        selBar.addView(button("Gửi Zalo") { sendSelected(true) })
        selBar.addView(button("App khác") { sendSelected(false) })
        selBar.addView(button("✕") { clearSelection() })
        rootLayout.addView(selBar)

        // Hướng dẫn ngắn dưới cùng
        rootLayout.addView(TextView(this).apply {
            text = "Chạm: gửi file • Giữ lâu file: chọn nhiều • Giữ lâu thư mục: ghim / ẩn"
            textSize = 11f
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(6))
        })
        return rootLayout
    }

    private fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(10), 0, dp(10), 0)
        setOnClickListener { onClick() }
    }

    private fun sortLabel() = if (Prefs.sortRecent(this)) "⇅ Mới nhất" else "⇅ Tên A-Z"

    // ───────────────────────────── Quyền ─────────────────────────────

    private fun hasAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun refreshPermissionBar() {
        permBar.visibility = if (hasAccess()) View.GONE else View.VISIBLE
    }

    private fun requestAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                startActivity(Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                ))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            requestPermissions(arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ), 1)
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        refreshPermissionBar()
        load()
    }

    // ───────────────────────────── Duyệt thư mục ─────────────────────────────

    private fun isUnderRoot(f: File?): Boolean {
        if (f == null) return false
        val p = f.absolutePath
        if (p.startsWith(root.absolutePath)) return true
        // thẻ nhớ: /storage/XXXX-XXXX
        return p.startsWith("/storage/") && !p.startsWith("/storage/emulated") &&
            !p.startsWith("/storage/self") && p.count { it == '/' } >= 2
    }

    private fun open(dir: File) {
        if (!dir.isDirectory) {
            Toast.makeText(this, "Không mở được thư mục", Toast.LENGTH_SHORT).show()
            return
        }
        cwd = dir
        homeMode = false
        Prefs.setLastDir(this, dir.absolutePath)
        searchBox.setText("")
        load()
        listView.setSelection(0)
    }

    private fun goHome() {
        homeMode = true
        searchBox.setText("")
        load()
        listView.setSelection(0)
    }

    private fun goUp() {
        val p = cwd.parentFile
        if (cwd.absolutePath != root.absolutePath && isUnderRoot(p)) open(p!!) else goHome()
    }

    private fun loadHome() {
        pathView.text = "🏠 Thư mục đã ghim + tài liệu mới nhất"
        if (!Prefs.homeInitDone(this)) {
            Prefs.setPinned(this, Docs.defaultPins(root))
            Prefs.setHomeInitDone(this)
        }
        pinnedSet.clear()
        pinnedSet.addAll(Prefs.pinned(this))
        val pins = pinnedSet.map { File(it) }.filter { it.isDirectory }.sortedBy { it.name.lowercase(Locale.ROOT) }
        allEntries = pins
        emptyView.text = "Đang tìm tài liệu…"
        applyFilter()
        emptyView.visibility = View.VISIBLE

        val gen = ++homeGen
        val hidden = Prefs.hidden(this)
        val roots = mutableListOf(root)
        getExternalFilesDirs(null).drop(1).filterNotNull().forEach { d ->
            val sd = File(d.absolutePath.substringBefore("/Android/"))
            if (sd.isDirectory) roots.add(sd)
        }
        Thread {
            val docs = try { Docs.recent(roots, hidden) } catch (e: Exception) { emptyList() }
            runOnUiThread {
                if (gen != homeGen || !homeMode) return@runOnUiThread
                allEntries = pins + docs
                emptyView.text = "Chưa có tài liệu nào"
                applyFilter()
            }
        }.start()
    }

    private fun load() {
        if (homeMode && hasAccess()) {
            loadHome()
            return
        }
        pathView.text = cwd.absolutePath.replace(root.absolutePath, "Bộ nhớ trong")
        if (!hasAccess()) {
            allEntries = emptyList()
            applyFilter()
            emptyView.text = "Chưa có quyền truy cập tệp"
            return
        }
        val hidden = Prefs.hidden(this)
        val docsOnly = Prefs.docsOnly(this)
        // Thư mục ảnh (DCIM, Pictures, Zalo…): luôn hiện ảnh/video để gửi bản gốc
        val photoDir = cwd.absolutePath.let {
            it.contains("/DCIM") || it.contains("/Pictures") || it.contains("/Screenshots") ||
                it.contains("/Camera", ignoreCase = true)
        }
        pinnedSet.clear()
        pinnedSet.addAll(Prefs.pinned(this))
        val raw = cwd.listFiles()?.filter {
            !it.name.startsWith(".") && !Docs.isHidden(it, hidden) &&
                (it.isDirectory || !docsOnly || Docs.isDoc(it) || (photoDir && Thumbs.supports(it)))
        } ?: emptyList()
        val recent = Prefs.sortRecent(this)
        allEntries = raw.sortedWith(
            compareBy<File> { !it.isDirectory }.then(
                if (recent) compareByDescending<File> { it.lastModified() }
                else compareBy<File> { it.name.lowercase(Locale.ROOT) }
            )
        )
        emptyView.text = "Thư mục trống"
        applyFilter()
    }

    private fun applyFilter() {
        val q = searchBox.text.toString().trim().lowercase(Locale.ROOT)
        adapter.items = if (q.isEmpty()) allEntries
        else allEntries.filter { it.name.lowercase(Locale.ROOT).contains(q) }
        adapter.notifyDataSetChanged()
        emptyView.visibility = if (adapter.items.isEmpty()) View.VISIBLE else View.GONE
    }

    // ───────────────────────────── Thao tác ─────────────────────────────

    private fun onTap(f: File) {
        when {
            f.isDirectory -> open(f)
            selected.isNotEmpty() -> toggle(f)
            else -> fileMenu(f)
        }
    }

    private fun fileMenu(f: File) {
        val zalo = ShareHelper.isZaloInstalled(this)
        val direct = Prefs.directPath(this)
        val options = arrayOf(
            if (zalo) "📤 Gửi qua Zalo (giữ nguyên tên)" else "📤 Gửi (giữ nguyên tên)",
            "🔁 Gửi Zalo – cách dự phòng (" + (if (direct) "content://" else "đường dẫn trực tiếp") + ")",
            "📲 Gửi qua ứng dụng khác",
            "✏️ Đổi tên rồi gửi (file gốc không đổi)",
            "👁 Xem file",
            "☑️ Chọn nhiều file"
        )
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(f.name + "\n" + Incoming.humanSize(f.length()))
            .setItems(options) { _, which ->
                when (which) {
                    0 -> ShareHelper.share(this, listOf(f), toZalo = true)
                    1 -> ShareHelper.share(this, listOf(f), toZalo = true, direct = !direct)
                    2 -> ShareHelper.share(this, listOf(f), toZalo = false)
                    3 -> Flow.renameDialog(this, f.name) { newName ->
                        if (newName != null) {
                            val item = Incoming.fromFile(f).also { it.name = newName }
                            Flow.send(this, listOf(item), Prefs.directZalo(this)) {}
                        }
                    }
                    4 -> ShareHelper.view(this, f)
                    5 -> toggle(f)
                }
            }
            .show()
    }

    private fun folderMenu(f: File) {
        val isPinned = f.absolutePath in Prefs.pinned(this)
        val options = arrayOf(
            if (isPinned) "📌 Bỏ ghim khỏi Trang chính" else "📌 Ghim lên Trang chính",
            "🙈 Ẩn thư mục này",
            "📂 Mở thư mục"
        )
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(f.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val set = Prefs.pinned(this)
                        if (isPinned) set.remove(f.absolutePath) else set.add(f.absolutePath)
                        Prefs.setPinned(this, set)
                        Toast.makeText(this, if (isPinned) "Đã bỏ ghim" else "Đã ghim lên Trang chính",
                            Toast.LENGTH_SHORT).show()
                        load()
                    }
                    1 -> {
                        val set = Prefs.hidden(this)
                        set.add(f.absolutePath)
                        Prefs.setHidden(this, set)
                        val pins = Prefs.pinned(this)
                        if (pins.remove(f.absolutePath)) Prefs.setPinned(this, pins)
                        Toast.makeText(this, "Đã ẩn. Hiện lại trong ⚙ Cài đặt", Toast.LENGTH_SHORT).show()
                        load()
                    }
                    2 -> open(f)
                }
            }
            .show()
    }

    private fun showHiddenManager() {
        val list = Prefs.hidden(this).sorted()
        if (list.isEmpty()) {
            Toast.makeText(this, "Chưa ẩn thư mục nào", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = list.map { it.replace(root.absolutePath, "Bộ nhớ trong") }.toTypedArray()
        val keep = BooleanArray(list.size) { true }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("Thư mục đã ẩn – bỏ tích để hiện lại")
            .setMultiChoiceItems(labels, keep) { _, w, c -> keep[w] = c }
            .setPositiveButton("Lưu") { _, _ ->
                Prefs.setHidden(this, list.filterIndexed { i, _ -> keep[i] }.toSet())
                load()
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun toggle(f: File) {
        if (!selected.remove(f)) selected.add(f)
        updateSelBar()
        adapter.notifyDataSetChanged()
    }

    private fun clearSelection() {
        selected.clear()
        updateSelBar()
        adapter.notifyDataSetChanged()
    }

    private fun updateSelBar() {
        selBar.visibility = if (selected.isEmpty()) View.GONE else View.VISIBLE
        val total = selected.sumOf { it.length() }
        selText.text = "Đã chọn ${selected.size} file • ${Incoming.humanSize(total)}"
    }

    private fun sendSelected(toZalo: Boolean) {
        val files = selected.filter { it.isFile }
        if (files.isEmpty()) return
        ShareHelper.share(this, files, toZalo)
        clearSelection()
    }

    // Bộ chọn file hệ thống (không cần quyền "tất cả tệp")
    private fun pickWithSystem() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        try {
            startActivityForResult(i, REQ_PICK)
        } catch (e: Exception) {
            Toast.makeText(this, "Không mở được bộ chọn file", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        val clip = data.clipData
        if (clip != null) {
            for (k in 0 until clip.itemCount) clip.getItemAt(k).uri?.let { uris.add(it) }
        } else {
            data.data?.let { uris.add(it) }
        }
        val items = uris.map { Incoming.fromUri(this, it) }.toMutableList()
        Flow.confirmAndSend(this, items) {}
    }

    private fun showSettings() {
        val labels = arrayOf(
            "Bấm gửi là mở thẳng Zalo",
            "Ảnh/video gửi dạng FILE (giữ tên, không bị nén)",
            "Chế độ tương thích (trả thêm đường dẫn thật – chỉ bật nếu vẫn sai tên)",
            "Gửi bằng đường dẫn trực tiếp (chống Zalo chèn mã vào tên) – khuyên dùng",
            "Chỉ hiện tài liệu & file scan (ẩn ảnh, nhạc, file khác cho gọn)"
        )
        val checked = booleanArrayOf(
            Prefs.directZalo(this), Prefs.mediaAsFile(this), Prefs.exposeData(this), Prefs.directPath(this), Prefs.docsOnly(this)
        )
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("Cài đặt")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("Lưu") { _, _ ->
                Prefs.setDirectZalo(this, checked[0])
                Prefs.setMediaAsFile(this, checked[1])
                Prefs.setExposeData(this, checked[2])
                Prefs.setDirectPath(this, checked[3])
                Prefs.setDocsOnly(this, checked[4])
                load()
            }
            .setNeutralButton("Thư mục đã ẩn…") { _, _ -> showHiddenManager() }
            .setNegativeButton("Hủy", null)
            .show()
    }

    // ───────────────────────────── Adapter ─────────────────────────────

    private class Holder(
        val icon: TextView,
        val thumb: android.widget.ImageView,
        val check: TextView,
        val name: TextView,
        val info: TextView
    )

    private inner class FileAdapter : BaseAdapter() {
        var items: List<File> = emptyList()

        override fun getCount() = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row: LinearLayout
            val h: Holder
            if (convertView == null) {
                row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(6), dp(12), dp(6))
                }
                val box = android.widget.FrameLayout(this@MainActivity)
                val icon = TextView(this@MainActivity).apply { textSize = 28f; gravity = Gravity.CENTER }
                val thumb = android.widget.ImageView(this@MainActivity).apply {
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(Color.parseColor("#EEEEEE"))
                    clipToOutline = true
                }
                val check = TextView(this@MainActivity).apply {
                    text = "✅"
                    textSize = 18f
                    gravity = Gravity.END or Gravity.TOP
                }
                val full = android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                )
                box.addView(icon, full)
                box.addView(thumb, android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                box.addView(check, android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

                val texts = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
                val name = TextView(this@MainActivity).apply {
                    textSize = 15f
                    setTextColor(Color.BLACK)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                }
                val info = TextView(this@MainActivity).apply { textSize = 12f; setTextColor(Color.GRAY) }
                texts.addView(name)
                texts.addView(info)
                row.addView(box, LinearLayout.LayoutParams(dp(THUMB_DP), dp(THUMB_DP)))
                row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = dp(12)
                })
                h = Holder(icon, thumb, check, name, info)
                row.tag = h
            } else {
                row = convertView as LinearLayout
                h = row.tag as Holder
            }

            val f = items[position]
            val isSel = selected.contains(f)

            if (Thumbs.load(f, h.thumb, dp(THUMB_DP))) {
                h.thumb.visibility = View.VISIBLE
                h.icon.text = if (Thumbs.isVideo(f)) "🎬" else ""
            } else {
                h.thumb.tag = null
                h.thumb.setImageDrawable(null)
                h.thumb.visibility = View.GONE
                h.icon.text = if (f.isDirectory) "📁" else iconFor(f.name)
            }
            h.check.visibility = if (isSel) View.VISIBLE else View.GONE

            h.name.text = f.name
            h.info.text = if (f.isDirectory) {
                val n = f.list()?.size ?: 0
                (if (f.absolutePath in pinnedSet) "📌 " else "") +
                    "$n mục • ${dateFmt.format(Date(f.lastModified()))}"
            } else {
                (if (homeMode) "📁 ${f.parentFile?.name ?: ""} • " else "") +
                    (if (Thumbs.isVideo(f)) "🎬 " else "") +
                    "${Incoming.humanSize(f.length())} • ${dateFmt.format(Date(f.lastModified()))}"
            }
            row.setBackgroundColor(if (isSel) Color.parseColor("#CCFBF1") else Color.TRANSPARENT)
            h.name.setTextColor(if (isSel) accent else Color.BLACK)
            return row
        }
    }

    private fun iconFor(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "pdf" -> "📕"
            "doc", "docx", "odt", "rtf", "txt" -> "📝"
            "xls", "xlsx", "csv", "ods" -> "📊"
            "ppt", "pptx" -> "📽️"
            "jpg", "jpeg", "png", "heic", "webp", "gif", "bmp" -> "🖼️"
            "mp4", "mov", "mkv", "avi", "3gp" -> "🎬"
            "mp3", "m4a", "wav", "aac", "ogg", "flac" -> "🎵"
            "zip", "rar", "7z", "tar", "gz" -> "🗜️"
            "dwg", "dxf", "skp" -> "📐"
            "apk" -> "📦"
            else -> "📄"
        }
    }

    companion object {
        private const val REQ_PICK = 42
        private const val THUMB_DP = 64
    }
}
