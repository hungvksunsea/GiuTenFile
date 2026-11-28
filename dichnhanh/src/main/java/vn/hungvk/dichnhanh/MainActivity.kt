package vn.hungvk.dichnhanh

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var btnToggle: Button
    private lateinit var txtStatus: TextView
    private lateinit var txtModel: TextView
    private lateinit var progress: ProgressBar
    private var downloading = false

    private val scripts = listOf(
        "latin" to "Tự động – chữ Latin (Anh, Pháp, Đức, Tây Ban Nha, Indonesia…)",
        "zh" to "Tiếng Trung",
        "ja" to "Tiếng Nhật",
        "ko" to "Tiếng Hàn",
    )

    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == RESULT_OK && data != null) {
            val i = Intent(this, TranslatorService::class.java)
                .setAction(TranslatorService.ACTION_START)
                .putExtra(TranslatorService.EXTRA_CODE, r.resultCode)
                .putExtra(TranslatorService.EXTRA_DATA, data)
            ContextCompat.startForegroundService(this, i)
            toast("Đã bật! Bong bóng VI đang nổi trên màn hình")
            lifecycleScope.launch { delay(700); refresh() }
        } else {
            toast("Cần cho phép ghi màn hình (chọn Toàn bộ màn hình)")
        }
    }

    private val micLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)

        btnToggle = findViewById(R.id.btnToggle)
        txtStatus = findViewById(R.id.txtStatus)
        txtModel = findViewById(R.id.txtModel)
        progress = findViewById(R.id.progress)

        btnToggle.setOnClickListener { toggleService() }
        findViewById<Button>(R.id.btnOverlay).setOnClickListener {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        findViewById<Button>(R.id.btnMic).setOnClickListener { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
        findViewById<Button>(R.id.btnBattery).setOnClickListener { requestBattery() }
        findViewById<Button>(R.id.btnTtsVi).setOnClickListener { installVietnameseVoice() }
        findViewById<Button>(R.id.btnModelSmall).setOnClickListener { downloadSpeech(SpeechModel.URL_SMALL) }
        findViewById<Button>(R.id.btnModelLarge).setOnClickListener { downloadSpeech(SpeechModel.URL_LARGE) }
        findViewById<Button>(R.id.btnOffline).setOnClickListener { downloadOfflinePacks() }

        setupSettings()

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun setupSettings() {
        val sp = findViewById<Spinner>(R.id.spScript)
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, scripts.map { it.second })
        sp.setSelection(scripts.indexOfFirst { it.first == prefs.ocrScript }.coerceAtLeast(0))
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { prefs.ocrScript = scripts[pos].first }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        fun bind(id: Int, get: () -> Boolean, set: (Boolean) -> Unit) {
            val s = findViewById<SwitchCompat>(id)
            s.isChecked = get()
            s.setOnCheckedChangeListener { _, c -> set(c) }
        }
        bind(R.id.swOnline, { prefs.online }) { prefs.online = it }
        bind(R.id.swTts, { prefs.tts }) { prefs.tts = it }
        bind(R.id.swSub, { prefs.subtitle }) { prefs.subtitle = it }
        bind(R.id.swDuck, { prefs.duck }) { prefs.duck = it }

        val txtRate = findViewById<TextView>(R.id.txtRate)
        val seek = findViewById<SeekBar>(R.id.seekRate)
        fun showRate() { txtRate.text = "Tốc độ đọc: %.1fx".format(prefs.speechRate10 / 10f) }
        seek.progress = (prefs.speechRate10 - 6).coerceIn(0, 12)
        showRate()
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { prefs.speechRate10 = 6 + p; showRate() }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }

    private fun hasOverlay() = Settings.canDrawOverlays(this)
    private fun hasMic() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    private fun refresh() {
        btnToggle.text = if (TranslatorService.running) "TẮT DỊCH NHANH" else "BẬT DỊCH NHANH"
        val ok = "✅"; val no = "❌"
        txtStatus.text = buildString {
            append(if (hasOverlay()) ok else no).append(" Hiển thị trên app khác\n")
            append(if (hasMic()) ok else no).append(" Quyền ghi âm (thuyết minh)\n")
            append(if (SpeechModel.isReady(this@MainActivity)) ok else no).append(" Mô hình giọng nói tiếng Anh")
        }
        if (!downloading) {
            txtModel.text = when (SpeechModel.variant(this)) {
                "large" -> "Đang dùng mô hình giọng nói: bản chính xác cao"
                "small" -> "Đang dùng mô hình giọng nói: bản nhẹ"
                else -> "Chưa có mô hình giọng nói – cần tải để dùng thuyết minh"
            }
        }
    }

    private fun toggleService() {
        if (TranslatorService.running) {
            startService(Intent(this, TranslatorService::class.java).setAction(TranslatorService.ACTION_STOP))
            lifecycleScope.launch { delay(500); refresh() }
            return
        }
        if (!hasOverlay()) {
            toast("Hãy bật quyền 'Hiển thị trên ứng dụng khác' cho Dịch Nhanh")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            // Ép chọn toàn bộ màn hình (không phải 1 app) để dịch được mọi app
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        projectionLauncher.launch(intent)
    }

    @SuppressLint("BatteryLife")
    private fun requestBattery() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            toast("Đã tắt tối ưu pin. Trên OPPO nên bật thêm 'Cho phép chạy nền' trong Cài đặt pin của app")
            openAppSettings()
            return
        }
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: ActivityNotFoundException) {
            openAppSettings()
        }
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun installVietnameseVoice() {
        try {
            startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
            toast("Chọn tải giọng 'Tiếng Việt' trong Dịch vụ giọng nói của Google")
        } catch (e: ActivityNotFoundException) {
            toast("Hãy cài 'Dịch vụ giọng nói của Google' từ CH Play")
        }
    }

    private fun downloadSpeech(url: String) {
        if (downloading) return
        if (TranslatorService.running) { toast("Tắt Dịch Nhanh trước khi tải mô hình"); return }
        downloading = true
        progress.visibility = View.VISIBLE
        progress.isIndeterminate = false
        progress.progress = 0
        lifecycleScope.launch {
            try {
                SpeechModel.download(this@MainActivity, url) { p ->
                    if (p >= 0) {
                        progress.progress = p
                        txtModel.text = "Đang tải mô hình giọng nói… $p%"
                    } else {
                        progress.isIndeterminate = true
                        txtModel.text = "Đang giải nén…"
                    }
                }
                toast("Đã tải xong mô hình giọng nói")
            } catch (e: Exception) {
                toast("Tải lỗi: ${e.message}")
            } finally {
                downloading = false
                progress.visibility = View.GONE
                refresh()
            }
        }
    }

    private fun downloadOfflinePacks() {
        if (downloading) return
        downloading = true
        progress.visibility = View.VISIBLE
        progress.isIndeterminate = false
        val packs = TranslateEngine.OFFLINE_PACKS
        lifecycleScope.launch {
            var okCount = 0
            for ((i, pack) in packs.withIndex()) {
                txtModel.text = "Đang tải gói dịch ${pack.second} → Việt (${i + 1}/${packs.size})…"
                progress.progress = i * 100 / packs.size
                runCatching { TranslateEngine.downloadOffline(pack.first) }.onSuccess { okCount++ }
            }
            downloading = false
            progress.visibility = View.GONE
            toast("Đã tải $okCount/${packs.size} gói dịch offline")
            refresh()
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
