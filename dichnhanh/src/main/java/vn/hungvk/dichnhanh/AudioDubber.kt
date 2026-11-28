package vn.hungvk.dichnhanh

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.util.Log
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/**
 * Thu âm thanh đang phát từ app khác (YouTube, trình duyệt, podcast…) qua AudioPlaybackCapture,
 * nhận dạng tiếng Anh bằng Vosk theo thời gian thực.
 *  - [onPartial]: câu đang nghe dở (hiện phụ đề tiếng Anh tạm thời)
 *  - [onFinal]: câu hoàn chỉnh → đem đi dịch + đọc
 * Giọng đọc của app dùng USAGE_ASSISTANT nên không bị thu ngược lại.
 */
class AudioDubber(
    private val projection: MediaProjection,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onError: (String) -> Unit,
) {
    companion object {
        private const val TAG = "AudioDubber"
        private const val RATE = 16000
        /** Câu quá dài mà chưa ngắt → ép chốt câu để thuyết minh không bị trễ. */
        private const val MAX_WORDS = 22
        private val NOISE = setOf("the", "a", "huh", "uh", "um", "hmm", "oh")
    }

    @Volatile private var running = false
    private var thread: Thread? = null

    @SuppressLint("MissingPermission")
    fun start(model: Model) {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minBuf * 4, RATE * 2))
            .setAudioPlaybackCaptureConfig(config)
            .build()
        val recognizer = Recognizer(model, RATE.toFloat())

        running = true
        thread = Thread({ loop(record, recognizer) }, "dubber").apply { start() }
    }

    private fun loop(record: AudioRecord, recognizer: Recognizer) {
        try {
            record.startRecording()
            val buf = ShortArray(RATE / 10) // 100ms
            var lastPartial = ""
            while (running) {
                val n = record.read(buf, 0, buf.size)
                if (n <= 0) {
                    Thread.sleep(20)
                    continue
                }
                if (recognizer.acceptWaveForm(buf, n)) {
                    emit(JSONObject(recognizer.result).optString("text"))
                    lastPartial = ""
                } else {
                    val p = JSONObject(recognizer.partialResult).optString("partial")
                    if (p != lastPartial) {
                        lastPartial = p
                        onPartial(p)
                    }
                    if (p.split(' ').count { it.isNotBlank() } >= MAX_WORDS) {
                        emit(JSONObject(recognizer.finalResult).optString("text"))
                        lastPartial = ""
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi thu âm", e)
            onError(e.message ?: "Lỗi thu âm")
        } finally {
            try { record.stop() } catch (_: Exception) {}
            record.release()
            recognizer.close()
        }
    }

    private fun emit(text: String) {
        val t = text.trim()
        if (t.isEmpty() || t.lowercase() in NOISE) return
        onFinal(t)
    }

    fun stop() {
        running = false
        thread?.join(800)
        thread = null
    }
}
