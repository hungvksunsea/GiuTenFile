package vn.hungvk.dichnhanh

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/** Giọng đọc tiếng Việt (TextToSpeech của máy) + giảm âm lượng tiếng gốc khi đọc. */
class Speaker(context: Context) : TextToSpeech.OnInitListener {
    private val app = context.applicationContext
    private val prefs = Prefs(app)
    private val am = app.getSystemService(AudioManager::class.java)
    private val tts = TextToSpeech(app, this)
    private val pending = AtomicInteger(0)
    private var counter = 0
    private var hasFocus = false

    @Volatile var ready = false
        private set
    /** true nếu máy chưa có dữ liệu giọng tiếng Việt. */
    @Volatile var missingVietnamese = false
        private set

    // USAGE_ASSISTANT: không bị AudioPlaybackCapture (chỉ bắt MEDIA/GAME/UNKNOWN) thu ngược lại
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attrs)
        .build()

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val r = tts.setLanguage(Locale("vi", "VN"))
        missingVietnamese = r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED
        tts.setAudioAttributes(attrs)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = finished()
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finished()
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finished()
        })
        ready = !missingVietnamese
    }

    private fun finished() {
        if (pending.decrementAndGet() <= 0) {
            pending.set(0)
            abandonFocus()
        }
    }

    fun speak(text: String) {
        if (!ready || text.isBlank()) return
        if (prefs.duck && !hasFocus) {
            hasFocus = am.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        // Nếu tồn đọng >= 2 câu thì bỏ câu cũ để thuyết minh bám sát thời gian thực
        val mode = if (pending.get() >= 2) {
            pending.set(0)
            TextToSpeech.QUEUE_FLUSH
        } else TextToSpeech.QUEUE_ADD
        pending.incrementAndGet()
        tts.setSpeechRate(prefs.speechRate10 / 10f)
        tts.speak(text, mode, null, "u${counter++}")
    }

    fun stop() {
        tts.stop()
        pending.set(0)
        abandonFocus()
    }

    private fun abandonFocus() {
        if (hasFocus) {
            am.abandonAudioFocusRequest(focusRequest)
            hasFocus = false
        }
    }

    fun shutdown() {
        stop()
        tts.shutdown()
    }
}
