package vn.hungvk.dichnhanh

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.view.Display
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Chụp màn hình qua MediaProjection.
 * Giữ 1 VirtualDisplay suốt phiên (Android 14+ chỉ cho tạo 1 lần / 1 lần cấp quyền),
 * luôn giữ khung hình mới nhất để chụp tức thì.
 */
class ScreenCapturer(private val context: Context, private val projection: MediaProjection) {
    private val thread = HandlerThread("screen-capture").apply { start() }
    private val handler = Handler(thread.looper)
    private val lock = Any()
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var latest: Image? = null
    private var width = 0
    private var height = 0

    fun start() {
        handler.post {
            val (w, h, dpi) = metrics()
            setup(w, h, dpi)
        }
    }

    @Suppress("DEPRECATION")
    private fun metrics(): Triple<Int, Int, Int> {
        val dm = DisplayMetrics()
        val disp = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        disp.getRealMetrics(dm)
        return Triple(dm.widthPixels, dm.heightPixels, dm.densityDpi)
    }

    /** Chạy trên luồng [handler]. */
    private fun setup(w: Int, h: Int, dpi: Int) {
        val newReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        newReader.setOnImageAvailableListener({ r ->
            val img = try {
                r.acquireLatestImage()
            } catch (e: IllegalStateException) {
                null
            } ?: return@setOnImageAvailableListener
            synchronized(lock) {
                latest?.close()
                latest = img
            }
        }, handler)

        synchronized(lock) {
            latest?.close()
            latest = null
        }
        val old = reader
        val vd = display
        if (vd == null) {
            display = projection.createVirtualDisplay(
                "DichNhanh", w, h, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                newReader.surface, null, handler
            )
        } else {
            vd.resize(w, h, dpi)
            vd.surface = newReader.surface
        }
        reader = newReader
        width = w
        height = h
        old?.close()
    }

    /** Lấy ảnh màn hình hiện tại (null nếu chưa có khung hình). */
    suspend fun capture(): Bitmap? = suspendCancellableCoroutine { cont ->
        handler.post {
            try {
                val (w, h, dpi) = metrics()
                if (w != width || h != height) {
                    // Xoay màn hình -> đổi kích thước, đợi khung hình mới
                    setup(w, h, dpi)
                    handler.postDelayed({ if (cont.isActive) cont.resume(copyLatest()) }, 500)
                } else {
                    cont.resume(copyLatest())
                }
            } catch (e: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    private fun copyLatest(): Bitmap? = synchronized(lock) {
        val img = latest ?: return null
        val plane = img.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowPadding = plane.rowStride - pixelStride * img.width
        val full = Bitmap.createBitmap(img.width + rowPadding / pixelStride, img.height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        full.copyPixelsFromBuffer(buffer)
        if (rowPadding == 0) {
            full
        } else {
            val cropped = Bitmap.createBitmap(full, 0, 0, img.width, img.height)
            full.recycle()
            cropped
        }
    }

    fun stop() {
        handler.post {
            synchronized(lock) {
                latest?.close()
                latest = null
            }
            display?.release()
            display = null
            reader?.close()
            reader = null
            thread.quitSafely()
        }
    }
}
