package vn.hungvk.dichnhanh

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.vosk.Model
import kotlin.math.hypot

/**
 * Service chạy nền: giữ quyền chụp màn hình/thu âm, hiển thị bong bóng nổi "VI".
 *  - Chạm bong bóng: chụp màn hình → OCR → dịch → phủ bản dịch lên màn hình.
 *  - Nhấn giữ bong bóng: bật/tắt thuyết minh (nghe tiếng Anh từ app khác → đọc tiếng Việt).
 *  - Kéo bong bóng: di chuyển.
 */
class TranslatorService : Service() {

    companion object {
        const val ACTION_START = "start"
        const val ACTION_TRANSLATE = "translate"
        const val ACTION_TOGGLE_DUB = "toggle_dub"
        const val ACTION_STOP = "stop"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL = "translator"
        private const val NOTIF_ID = 7

        @Volatile var running = false
            private set
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs

    private var projection: MediaProjection? = null
    private var capturer: ScreenCapturer? = null
    private var speaker: Speaker? = null
    private var voskModel: Model? = null

    private var bubble: TextView? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var resultView: View? = null
    private var subtitleView: LinearLayout? = null
    private var subEn: TextView? = null
    private var subVi: TextView? = null

    private var busy = false
    private var dubber: AudioDubber? = null
    private var dubJob: Job? = null
    private var dubStarting = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
        prefs = Prefs(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                startAsForeground()
                val code = intent.getIntExtra(EXTRA_CODE, 0)
                val data = IntentCompat.getParcelableExtra(intent, EXTRA_DATA, Intent::class.java)
                if (projection == null && data != null) {
                    try {
                        initProjection(code, data)
                    } catch (e: Exception) {
                        toast("Không khởi động được: ${e.message}")
                        stopSelf()
                    }
                }
            }
            ACTION_TRANSLATE -> if (projection != null) translateScreen()
            ACTION_TOGGLE_DUB -> if (projection != null) toggleDubbing()
            ACTION_STOP -> stopSelf()
        }
        if (projection == null && intent?.action != ACTION_START) stopSelf()
        return START_NOT_STICKY
    }

    // ---------------- Khởi động ----------------

    private fun hasMic() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    private fun startAsForeground() {
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (hasMic() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type)
        running = true
    }

    private fun initProjection(code: Int, data: Intent) {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val p = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("Không có quyền chụp màn hình")
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                main.post { stopSelf() }
            }
        }, main)
        projection = p
        capturer = ScreenCapturer(this, p).also { it.start() }
        speaker = Speaker(this)
        showBubble()
    }

    // ---------------- Bong bóng nổi ----------------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun overlayParams(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flags,
        PixelFormat.TRANSLUCENT
    )

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        val size = dp(54)
        val tv = TextView(this).apply {
            text = "VI"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        setBubbleColor(tv, false)
        val lp = overlayParams(
            size, size,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = resources.displayMetrics.widthPixels - size - dp(6)
            y = dp(220)
        }

        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean { translateScreen(); return true }
            override fun onLongPress(e: MotionEvent) { toggleDubbing() }
        })
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var dragging = false
        tv.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!dragging && hypot(dx, dy) > dp(10)) dragging = true
                    if (dragging) {
                        lp.x = startX + dx.toInt(); lp.y = startY + dy.toInt()
                        wm.updateViewLayout(v, lp)
                    }
                }
            }
            detector.onTouchEvent(e)
            true
        }
        wm.addView(tv, lp)
        bubble = tv
        bubbleLp = lp
    }

    private fun setBubbleColor(tv: TextView, dubbing: Boolean) {
        tv.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (dubbing) 0xE62E7D32.toInt() else 0xE61565C0.toInt())
            setStroke(dp(2), Color.WHITE)
        }
    }

    // ---------------- Dịch màn hình ----------------

    private fun translateScreen() {
        if (busy) return
        val cap = capturer ?: return
        busy = true
        scope.launch {
            try {
                removeResult()
                bubble?.visibility = View.INVISIBLE
                subtitleView?.visibility = View.INVISIBLE
                delay(350) // đợi màn hình vẽ lại không còn bong bóng
                val bmp = cap.capture()
                bubble?.visibility = View.VISIBLE
                subtitleView?.visibility = View.VISIBLE
                bubble?.text = "…"
                if (bmp == null) { toast("Chưa chụp được màn hình, thử lại"); return@launch }

                val script = prefs.ocrScript
                val blocks = try {
                    withContext(Dispatchers.Default) { Ocr.recognize(bmp, script) }
                } finally {
                    bmp.recycle()
                }
                if (blocks.isEmpty()) { toast("Không thấy chữ trên màn hình"); return@launch }

                val src = when (script) { "zh", "ja", "ko" -> script; else -> null }
                val sem = Semaphore(6)
                val translated = coroutineScope {
                    blocks.map { b ->
                        async(Dispatchers.IO) {
                            sem.withPermit {
                                val vi = runCatching { TranslateEngine.translate(this@TranslatorService, b.text, src) }
                                    .getOrDefault(b.text)
                                b.copy(text = vi)
                            }
                        }
                    }.awaitAll()
                }
                showResult(translated)
            } catch (e: Exception) {
                toast("Lỗi dịch: ${e.message}")
            } finally {
                bubble?.visibility = View.VISIBLE
                subtitleView?.visibility = View.VISIBLE
                bubble?.text = "VI"
                busy = false
            }
        }
    }

    private fun showResult(blocks: List<TextBlock>) {
        removeResult()
        val view = TranslationOverlayView(this, blocks) { removeResult() }
        val lp = overlayParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        wm.addView(view, lp)
        resultView = view
        // Đưa bong bóng lên trên lớp phủ
        bubble?.let { b -> bubbleLp?.let { wm.removeView(b); wm.addView(b, it) } }
    }

    private fun removeResult() {
        resultView?.let { runCatching { wm.removeView(it) } }
        resultView = null
    }

    // ---------------- Thuyết minh ----------------

    private fun toggleDubbing() {
        if (dubber != null) { stopDubbing(); toast("Đã tắt thuyết minh"); return }
        if (dubStarting) return
        val p = projection ?: return
        if (!hasMic()) { toast("Cần cấp quyền ghi âm trong app Dịch Nhanh"); return }
        if (!SpeechModel.isReady(this)) { toast("Chưa tải mô hình giọng nói. Mở app Dịch Nhanh để tải."); return }
        val sp = speaker
        if (prefs.tts && sp != null && sp.missingVietnamese) {
            toast("Máy chưa có giọng đọc tiếng Việt – xem hướng dẫn trong app")
        }

        dubStarting = true
        toast("Đang bật thuyết minh…")
        scope.launch {
            try {
                val model = voskModel ?: withContext(Dispatchers.IO) {
                    Model(SpeechModel.dir(applicationContext).absolutePath)
                }.also { voskModel = it }

                val finals = Channel<String>(capacity = 6, onBufferOverflow = BufferOverflow.DROP_OLDEST)
                val d = AudioDubber(
                    p,
                    onPartial = { text -> main.post { subEn?.text = text } },
                    onFinal = { text -> finals.trySend(text) },
                    onError = { msg -> main.post { toast("Thuyết minh lỗi: $msg"); stopDubbing() } },
                )
                d.start(model)
                dubber = d
                if (prefs.subtitle) showSubtitle()
                bubble?.let { setBubbleColor(it, true) }
                updateNotification()

                dubJob = launch {
                    for (en in finals) {
                        subEn?.text = en
                        val vi = runCatching { TranslateEngine.translate(this@TranslatorService, en, "en") }
                            .getOrNull() ?: continue
                        subVi?.text = vi
                        if (prefs.tts) speaker?.speak(vi)
                    }
                }
                toast("Thuyết minh: BẬT. Nhấn giữ bong bóng để tắt")
            } catch (e: Exception) {
                toast("Không bật được thuyết minh: ${e.message}")
                stopDubbing()
            } finally {
                dubStarting = false
            }
        }
    }

    private fun stopDubbing() {
        dubber?.stop()
        dubber = null
        dubJob?.cancel()
        dubJob = null
        speaker?.stop()
        hideSubtitle()
        bubble?.let { setBubbleColor(it, false) }
        updateNotification()
    }

    private fun showSubtitle() {
        if (subtitleView != null) return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(0xE6000000.toInt())
            }
        }
        val en = TextView(this).apply {
            setTextColor(0xFFBDBDBD.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            maxLines = 2
            text = "Đang nghe…"
        }
        val vi = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 3
        }
        box.addView(en)
        box.addView(vi)
        val lp = overlayParams(
            resources.displayMetrics.widthPixels - dp(24),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(96)
            // Android 12+: cửa sổ xuyên chạm phải có độ mờ <= 0.8 để không chặn thao tác app bên dưới
            alpha = 0.8f
        }
        wm.addView(box, lp)
        subtitleView = box; subEn = en; subVi = vi
    }

    private fun hideSubtitle() {
        subtitleView?.let { runCatching { wm.removeView(it) } }
        subtitleView = null; subEn = null; subVi = null
    }

    // ---------------- Thông báo ----------------

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Dịch Nhanh đang chạy", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun pi(action: String, req: Int) = PendingIntent.getService(
        this, req, Intent(this, TranslatorService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val dubOn = dubber != null
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_translate)
            .setContentTitle(if (dubOn) "Dịch Nhanh • Đang thuyết minh" else "Dịch Nhanh đang chạy")
            .setContentText("Chạm bong bóng VI: dịch màn hình • Giữ: thuyết minh")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Dịch màn hình", pi(ACTION_TRANSLATE, 1))
            .addAction(0, if (dubOn) "Tắt thuyết minh" else "Thuyết minh", pi(ACTION_TOGGLE_DUB, 2))
            .addAction(0, "Dừng", pi(ACTION_STOP, 3))
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun updateNotification() {
        if (!running) return
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }

    private fun toast(msg: String) {
        main.post { Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroy() {
        running = false
        stopDubbing()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        removeResult()
        bubble?.let { runCatching { wm.removeView(it) } }
        bubble = null
        capturer?.stop()
        capturer = null
        projection?.let { p -> projection = null; runCatching { p.stop() } }
        speaker?.shutdown()
        speaker = null
        voskModel?.close()
        voskModel = null
        scope.cancel()
        super.onDestroy()
    }
}
