package vn.khachung.ket

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.LruCache
import android.webkit.MimeTypeMap
import android.widget.ImageView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors

class Item(
    val id: String,
    var name: String,
    var mime: String,
    var size: Long,
    var added: Long,
    var folder: String,
    var hasThumb: Boolean
) {
    val kind: String
        get() = when {
            mime.startsWith("image/") -> "img"
            mime.startsWith("video/") -> "vid"
            mime == "application/pdf" -> "pdf"
            else -> "file"
        }
    val ext: String get() = name.substringAfterLast('.', "").lowercase()

    fun toJson() = JSONObject()
        .put("id", id).put("name", name).put("mime", mime).put("size", size)
        .put("added", added).put("folder", folder).put("thumb", hasThumb)

    companion object {
        fun fromJson(o: JSONObject) = Item(
            o.getString("id"), o.getString("name"), o.optString("mime", "application/octet-stream"),
            o.optLong("size"), o.optLong("added"), o.optString("folder", ""), o.optBoolean("thumb")
        )
    }
}

/** Kho dữ liệu: mọi tệp + danh mục đều mã hoá, nằm trong vùng nhớ riêng của app. */
object Vault {
    val items = mutableListOf<Item>()
    val folders = mutableListOf<String>()
    @Volatile private var loaded = false

    fun dir(c: Context) = File(c.filesDir, "vault").also { it.mkdirs() }
    private fun dataFile(c: Context, id: String) = File(dir(c), "$id.bin")
    private fun thumbFile(c: Context, id: String) = File(dir(c), "$id.t")
    private fun indexFile(c: Context) = File(dir(c), "index.ket")

    fun find(id: String) = synchronized(this) { items.firstOrNull { it.id == id } }

    @Synchronized
    fun load(c: Context) {
        if (loaded) return
        items.clear(); folders.clear()
        val f = indexFile(c)
        if (f.exists()) {
            val txt = Crypto.DecIn(FileInputStream(f), Crypto.masterKey(c)).use { it.readBytes() }
                .toString(Charsets.UTF_8)
            val o = JSONObject(txt)
            val fa = o.optJSONArray("folders") ?: JSONArray()
            for (i in 0 until fa.length()) folders.add(fa.getString(i))
            val ia = o.optJSONArray("items") ?: JSONArray()
            for (i in 0 until ia.length()) {
                val it = Item.fromJson(ia.getJSONObject(i))
                if (dataFile(c, it.id).exists()) items.add(it)
            }
        }
        loaded = true
    }

    @Synchronized
    fun save(c: Context) {
        val o = JSONObject()
        o.put("folders", JSONArray(folders))
        o.put("items", JSONArray().also { a -> items.forEach { a.put(it.toJson()) } })
        val tmp = File(dir(c), "index.tmp")
        Crypto.EncOut(FileOutputStream(tmp), Crypto.masterKey(c)).use {
            it.write(o.toString().toByteArray(Charsets.UTF_8))
        }
        if (!tmp.renameTo(indexFile(c))) {
            indexFile(c).delete(); tmp.renameTo(indexFile(c))
        }
    }

    fun openData(c: Context, it: Item): InputStream =
        Crypto.DecIn(FileInputStream(dataFile(c, it.id)).buffered(65536), Crypto.masterKey(c))

    fun readThumb(c: Context, id: String): Bitmap? {
        val f = thumbFile(c, id)
        if (!f.exists()) return null
        return try {
            val b = Crypto.DecIn(FileInputStream(f), Crypto.masterKey(c)).use { it.readBytes() }
            BitmapFactory.decodeByteArray(b, 0, b.size)
        } catch (e: Exception) { null }
    }

    /** Giải mã ra tệp tạm (để xem video/PDF, chia sẻ, mở bằng app khác). */
    fun decryptTo(c: Context, it: Item, kind: String): File {
        val f = TempProvider.newFile(c, kind, it.name)
        openData(c, it).use { inp -> FileOutputStream(f).use { inp.copyTo(it, 65536) } }
        return f
    }

    fun writeTo(c: Context, it: Item, out: OutputStream) {
        openData(c, it).use { inp -> out.use { inp.copyTo(it, 65536) } }
    }

    // ---------------- Nhập tệp ----------------

    fun nameOf(c: Context, uri: Uri): String {
        var n: String? = null
        if (uri.scheme == "file") n = uri.lastPathSegment
        else try {
            c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) n = it.getString(0)
            }
        } catch (_: Exception) {}
        return n?.takeIf { it.isNotBlank() } ?: (uri.lastPathSegment ?: "tep").substringAfterLast('/')
    }

    fun mimeOf(c: Context, uri: Uri, name: String): String {
        val t = if (uri.scheme == "content") c.contentResolver.getType(uri) else null
        if (t != null && t != "application/octet-stream" && t != "*/*") return t
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    /** Sao chép + mã hoá 1 tệp vào két. */
    fun import(c: Context, uri: Uri, folder: String, forcedName: String? = null): Item {
        load(c)
        val name = forcedName ?: nameOf(c, uri)
        val mime = mimeOf(c, uri, name)
        val id = Crypto.hex(Crypto.random(12))
        val out = dataFile(c, id)
        var size = 0L
        try {
            val inp = c.contentResolver.openInputStream(uri) ?: throw IOException("Không đọc được $name")
            inp.use { i ->
                Crypto.EncOut(FileOutputStream(out).buffered(65536), Crypto.masterKey(c)).use { o ->
                    val b = ByteArray(65536)
                    while (true) {
                        val k = i.read(b); if (k < 0) break
                        o.write(b, 0, k); size += k
                    }
                }
            }
        } catch (e: Exception) {
            out.delete(); throw e
        }
        val item = Item(id, name, mime, size, System.currentTimeMillis(), folder, false)
        try {
            val bmp = makeThumb(c, uri, item.kind)
            if (bmp != null) {
                val bos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, bos)
                Crypto.EncOut(FileOutputStream(thumbFile(c, id)), Crypto.masterKey(c)).use { it.write(bos.toByteArray()) }
                item.hasThumb = true
            }
        } catch (_: Throwable) {}
        synchronized(this) { items.add(item) }
        return item
    }

    private const val TH = 320

    private fun makeThumb(c: Context, uri: Uri, kind: String): Bitmap? = when (kind) {
        "img" -> {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            var s = 1
            while (o.outWidth / (s * 2) >= TH && o.outHeight / (s * 2) >= TH) s *= 2
            val b = c.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s })
            }
            val rot = try {
                c.contentResolver.openInputStream(uri)?.use { exifRotation(it) } ?: 0
            } catch (_: Exception) { 0 }
            b?.let { crop(rotate(it, rot)) }
        }
        "vid" -> {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(c, uri)
                r.getFrameAtTime(1_000_000)?.let { crop(it) }
            } finally { r.release() }
        }
        "pdf" -> {
            c.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                PdfRenderer(pfd).use { pr ->
                    pr.openPage(0).use { p ->
                        val w = TH * 2
                        val h = (w.toFloat() * p.height / p.width).toInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        crop(bmp, top = true)
                    }
                }
            }
        }
        else -> null
    }

    fun exifRotation(inp: InputStream): Int =
        when (ExifInterface(inp).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }

    fun rotate(b: Bitmap, deg: Int): Bitmap {
        if (deg == 0) return b
        val m = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    private fun crop(b: Bitmap, top: Boolean = false): Bitmap {
        val s = minOf(b.width, b.height)
        val x = (b.width - s) / 2
        val y = if (top) 0 else (b.height - s) / 2
        val sq = Bitmap.createBitmap(b, x, y, s, s)
        return if (s > TH) Bitmap.createScaledBitmap(sq, TH, TH, true) else sq
    }

    // ---------------- Sửa / xoá ----------------

    fun delete(c: Context, list: Collection<Item>) {
        synchronized(this) {
            list.forEach {
                dataFile(c, it.id).delete(); thumbFile(c, it.id).delete()
                Thumbs.forget(it.id)
            }
            items.removeAll(list.toSet())
        }
        save(c)
    }

    fun uniqueFolderName(n: String) = n.trim().take(40)

    // ---------------- Sao lưu / khôi phục (mật khẩu riêng, mở được trên máy khác) ----------------

    private val BAK_MAGIC = "KETBAK1".toByteArray()
    private const val BAK_ITER = 150000

    fun backup(c: Context, out: OutputStream, password: String, progress: (Int, Int) -> Unit) {
        load(c)
        val list = synchronized(this) { items.toList() }
        val salt = Crypto.random(16)
        val key = javax.crypto.spec.SecretKeySpec(Crypto.pbkdf2(password.toCharArray(), salt, BAK_ITER), "AES")
        out.write(BAK_MAGIC); out.write(salt)
        val d = DataOutputStream(Crypto.EncOut(out.buffered(65536), key))
        d.writeUTF(JSONObject().put("folders", JSONArray(folders)).toString())
        list.forEachIndexed { i, it ->
            progress(i, list.size)
            d.writeBoolean(true)
            d.writeUTF(it.toJson().toString())
            val tf = thumbFile(c, it.id)
            val th = if (tf.exists()) Crypto.DecIn(FileInputStream(tf), Crypto.masterKey(c)).use { s -> s.readBytes() } else ByteArray(0)
            d.writeInt(th.size); d.write(th)
            d.writeLong(it.size)
            var copied = 0L
            openData(c, it).use { inp ->
                val b = ByteArray(65536)
                while (true) {
                    val k = inp.read(b); if (k < 0) break
                    d.write(b, 0, k); copied += k
                }
            }
            if (copied != it.size) throw IOException("Kích thước tệp ${it.name} không khớp")
        }
        d.writeBoolean(false)
        d.close()
        progress(list.size, list.size)
    }

    /** Trả về số tệp đã khôi phục. Tệp trùng (cùng tên + kích thước + ngày thêm) được bỏ qua. */
    fun restore(c: Context, input: InputStream, password: String, progress: (Int) -> Unit): Int {
        load(c)
        val raw = input.buffered(65536)
        val m = ByteArray(BAK_MAGIC.size); DataInputStream(raw).readFully(m)
        if (!m.contentEquals(BAK_MAGIC)) throw IOException("Không phải tệp sao lưu của Két Riêng")
        val salt = ByteArray(16); DataInputStream(raw).readFully(salt)
        val key = javax.crypto.spec.SecretKeySpec(Crypto.pbkdf2(password.toCharArray(), salt, BAK_ITER), "AES")
        val d = DataInputStream(Crypto.DecIn(raw, key))
        val head = try { JSONObject(d.readUTF()) } catch (e: IOException) {
            throw IOException("Sai mật khẩu sao lưu hoặc tệp bị hỏng")
        }
        head.optJSONArray("folders")?.let { fa ->
            for (i in 0 until fa.length()) {
                val f = fa.getString(i); if (f !in folders) folders.add(f)
            }
        }
        var n = 0
        val existing = synchronized(this) { items.map { "${it.name}|${it.size}|${it.added}" }.toHashSet() }
        while (d.readBoolean()) {
            val src = Item.fromJson(JSONObject(d.readUTF()))
            val th = ByteArray(d.readInt()); d.readFully(th)
            val len = d.readLong()
            val dup = "${src.name}|${src.size}|${src.added}" in existing
            val id = Crypto.hex(Crypto.random(12))
            val out: OutputStream = if (dup) object : OutputStream() { override fun write(b: Int) {} }
                else Crypto.EncOut(FileOutputStream(dataFile(c, id)).buffered(65536), Crypto.masterKey(c))
            out.use { o ->
                val b = ByteArray(65536)
                var left = len
                while (left > 0) {
                    val k = d.read(b, 0, minOf(b.size.toLong(), left).toInt())
                    if (k < 0) throw IOException("Tệp sao lưu bị cắt cụt")
                    o.write(b, 0, k); left -= k
                }
            }
            if (dup) continue
            if (th.isNotEmpty()) {
                Crypto.EncOut(FileOutputStream(thumbFile(c, id)), Crypto.masterKey(c)).use { it.write(th) }
            }
            val it = Item(id, src.name, src.mime, len, src.added, src.folder, th.isNotEmpty())
            if (it.folder.isNotEmpty() && it.folder !in folders) folders.add(it.folder)
            synchronized(this) { items.add(it) }
            n++
            progress(n)
        }
        d.close()
        save(c)
        return n
    }
}

/** Ảnh thu nhỏ: giải mã nền + bộ nhớ đệm, xoá sạch khi khoá két. */
object Thumbs {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    fun clear() = cache.evictAll()
    fun forget(id: String) { cache.remove(id) }

    fun load(c: Context, id: String, iv: ImageView) {
        iv.tag = id
        val hit = cache.get(id)
        if (hit != null) { iv.setImageBitmap(hit); return }
        iv.setImageDrawable(null)
        val app = c.applicationContext
        pool.execute {
            if (!Session.unlocked) return@execute
            val b = Vault.readThumb(app, id) ?: return@execute
            cache.put(id, b)
            main.post { if (iv.tag == id) iv.setImageBitmap(b) }
        }
    }
}
