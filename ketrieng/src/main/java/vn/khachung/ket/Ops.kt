package vn.khachung.ket

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

/** Các thao tác dùng chung cho màn hình danh sách và màn hình xem. */
object Ops {
    const val RC_EXPORT_ONE = 301
    const val RC_EXPORT_TREE = 302

    /** Tệp đang chờ xuất (sau khi người dùng chọn chỗ lưu). */
    var pendingExport: List<String> = emptyList()

    fun share(a: Activity, list: List<Item>) {
        if (list.isEmpty()) return
        Work(a, "Chuẩn bị chia sẻ").run({ w ->
            list.mapIndexed { i, it ->
                w.say("${i + 1}/${list.size}: ${it.name}")
                TempProvider.uriFor(a, Vault.decryptTo(a, it, "out"))
            }
        }) { uris ->
            val mimes = list.map { it.mime }.distinct()
            val type = when {
                mimes.size == 1 -> mimes[0]
                mimes.all { it.startsWith("image/") } -> "image/*"
                mimes.all { it.startsWith("image/") || it.startsWith("video/") } -> "*/*"
                else -> "*/*"
            }
            val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            send.type = type
            val clip = ClipData.newRawUri(list[0].name, uris[0])
            uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            send.clipData = clip
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            a.startActivity(Intent.createChooser(send, "Gửi ${uris.size} tệp")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    }

    /** Xuất bản gốc (đã giải mã) ra bộ nhớ máy. 1 tệp: chọn nơi lưu; nhiều tệp: chọn thư mục. */
    fun export(a: Activity, list: List<Item>) {
        if (list.isEmpty()) return
        AlertDialog.Builder(a).setTitle("Xuất ra bộ nhớ máy?")
            .setMessage("Bản xuất ra là tệp thường, không mã hoá. Nếu lưu vào thư mục ảnh (DCIM/Pictures) thì ảnh sẽ hiện lại trong Thư viện ảnh.")
            .setPositiveButton("Tiếp tục") { _, _ ->
                pendingExport = list.map { it.id }
                Session.externalOp = true
                if (list.size == 1) {
                    a.startActivityForResult(
                        Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType(list[0].mime).putExtra(Intent.EXTRA_TITLE, list[0].name), RC_EXPORT_ONE
                    )
                } else {
                    a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), RC_EXPORT_TREE)
                }
            }
            .setNegativeButton("Huỷ", null).show()
    }

    /** Gọi trong onActivityResult. Trả về true nếu đã xử lý. */
    fun onResult(a: Activity, req: Int, ok: Boolean, data: Intent?): Boolean {
        if (req != RC_EXPORT_ONE && req != RC_EXPORT_TREE) return false
        Session.externalOp = false
        val uri = data?.data
        val list = pendingExport.mapNotNull { Vault.find(it) }
        pendingExport = emptyList()
        if (!ok || uri == null || list.isEmpty()) return true
        Work(a, "Đang xuất").run({ w ->
            if (req == RC_EXPORT_ONE) {
                val out = a.contentResolver.openOutputStream(uri, "wt") ?: error("Không ghi được")
                Vault.writeTo(a, list[0], out)
            } else {
                val parent = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                list.forEachIndexed { i, it ->
                    w.say("${i + 1}/${list.size}: ${it.name}")
                    val doc: Uri = DocumentsContract.createDocument(a.contentResolver, parent, it.mime, it.name)
                        ?: error("Không tạo được ${it.name}")
                    val out = a.contentResolver.openOutputStream(doc, "w") ?: error("Không ghi được ${it.name}")
                    Vault.writeTo(a, it, out)
                }
            }
            list.size
        }) { n -> a.toast("Đã xuất $n tệp") }
        return true
    }

    fun rename(a: Activity, it: Item, done: () -> Unit) {
        a.ask("Đổi tên", "Tên tệp", it.name) { n ->
            val name = TempProvider.safeName(n)
            if (name.isBlank()) return@ask
            it.name = name
            bg.execute { Vault.save(a); a.runOnUiThread(done) }
        }
    }

    fun delete(a: Activity, list: List<Item>, done: () -> Unit) {
        if (list.isEmpty()) return
        AlertDialog.Builder(a).setTitle("Xoá vĩnh viễn ${list.size} tệp?")
            .setMessage("Tệp bị xoá khỏi két và không khôi phục được (trừ khi anh có bản sao lưu).")
            .setPositiveButton("Xoá") { _, _ ->
                Work(a, "Đang xoá").run({ Vault.delete(a, list) }) { done() }
            }
            .setNegativeButton("Huỷ", null).show()
    }
}
