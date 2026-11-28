package vn.khachung.giuten

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import java.io.File
import java.util.concurrent.Executors

/** Tải ảnh thu nhỏ cho ảnh/video ở luồng nền, có bộ nhớ đệm. */
object Thumbs {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val failed = HashSet<String>()

    private val imageExt = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")
    private val videoExt = setOf("mp4", "mov", "mkv", "3gp", "avi", "webm")

    fun isImage(f: File) = f.extension.lowercase() in imageExt
    fun isVideo(f: File) = f.extension.lowercase() in videoExt
    fun supports(f: File) = f.isFile && (isImage(f) || isVideo(f))

    /** Gắn ảnh thu nhỏ vào ImageView. Trả về false nếu file không có ảnh thu nhỏ. */
    fun load(f: File, iv: ImageView, sizePx: Int): Boolean {
        if (!supports(f)) return false
        val key = f.absolutePath + ":" + f.lastModified()
        if (key in failed) return false
        iv.tag = key
        val cached = cache.get(key)
        if (cached != null) {
            iv.setImageBitmap(cached)
            return true
        }
        iv.setImageDrawable(null)
        pool.execute {
            val bmp = try { decode(f, sizePx) } catch (e: Throwable) { null }
            main.post {
                if (bmp != null) cache.put(key, bmp) else failed.add(key)
                if (iv.tag == key && bmp != null) iv.setImageBitmap(bmp)
            }
        }
        return true
    }

    private fun decode(f: File, size: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val s = Size(size, size)
            return if (isVideo(f)) ThumbnailUtils.createVideoThumbnail(f, s, null)
            else ThumbnailUtils.createImageThumbnail(f, s, null)
        }
        if (isVideo(f)) {
            @Suppress("DEPRECATION")
            return ThumbnailUtils.createVideoThumbnail(f.absolutePath, MediaStore.Images.Thumbnails.MINI_KIND)
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= size && bounds.outHeight / (sample * 2) >= size) sample *= 2
        return BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
