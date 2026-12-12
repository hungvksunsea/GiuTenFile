package vn.khachung.ket

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.util.Base64

/** Trạng thái khoá/mở của két, dùng chung cho mọi màn hình. */
object Session {
    @Volatile var unlocked = false
    /** Đang mở bộ chọn tệp / camera / lưu tệp của hệ thống: không khoá khi app tạm ẩn. */
    @Volatile var externalOp = false
    private var started = 0
    private var leftAt = 0L

    fun lock(ctx: Context) {
        unlocked = false
        Thumbs.clear()
        Crypto.forgetMaster()
        TempProvider.wipe(ctx, "view")
        TempProvider.wipeOld(ctx)
    }

    internal fun onStarted(ctx: Context) {
        if (started == 0 && unlocked && !externalOp) {
            val grace = Prefs.graceMs(ctx)
            if (SystemClock.elapsedRealtime() - leftAt >= grace) lock(ctx)
        }
        started++
    }

    internal fun onStopped() {
        started = maxOf(0, started - 1)
        if (started == 0) leftAt = SystemClock.elapsedRealtime()
    }
}

class KetApp : Application() {
    override fun onCreate() {
        super.onCreate()
        TempProvider.wipeOld(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) = Session.onStarted(a.applicationContext)
            override fun onActivityStopped(a: Activity) = Session.onStopped()
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }
}

/** Cài đặt + mã PIN (dạng băm). */
object Prefs {
    private const val NAME = "ket_prefs"
    private const val ITER = 60000

    private fun sp(c: Context) = c.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun hasPin(c: Context) = sp(c).contains("pin_hash")

    fun setPin(c: Context, pin: String) {
        val salt = Crypto.random(16)
        val h = Crypto.pbkdf2(pin.toCharArray(), salt, ITER)
        sp(c).edit()
            .putString("pin_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("pin_hash", Base64.encodeToString(h, Base64.NO_WRAP))
            .putInt("fails", 0)
            .putInt("pin_len", pin.length)
            .commit()
    }

    fun pinLength(c: Context) = sp(c).getInt("pin_len", 0)

    fun checkPin(c: Context, pin: String): Boolean {
        val s = sp(c)
        val salt = Base64.decode(s.getString("pin_salt", "") ?: "", Base64.NO_WRAP)
        val h = Base64.decode(s.getString("pin_hash", "") ?: "", Base64.NO_WRAP)
        return Crypto.constEq(Crypto.pbkdf2(pin.toCharArray(), salt, ITER), h)
    }

    fun fails(c: Context) = sp(c).getInt("fails", 0)
    fun setFails(c: Context, n: Int) {
        sp(c).edit().putInt("fails", n).putLong("fail_at", System.currentTimeMillis()).apply()
    }
    fun lastFailAt(c: Context) = sp(c).getLong("fail_at", 0L)

    /** Số giây phải chờ trước khi được nhập lại (sau 5 lần sai). */
    fun waitSeconds(c: Context): Long {
        val f = fails(c)
        if (f < 5) return 0
        val penalty = 30L * (1L shl minOf(f - 5, 6)) // 30s, 60s, 120s ... tối đa 32 phút
        val passed = (System.currentTimeMillis() - lastFailAt(c)) / 1000
        return maxOf(0, penalty - passed)
    }

    fun biometric(c: Context) = sp(c).getBoolean("bio", false)
    fun setBiometric(c: Context, v: Boolean) = sp(c).edit().putBoolean("bio", v).apply()

    /** Thời gian được rời app mà không phải nhập lại PIN. */
    fun graceMs(c: Context) = sp(c).getLong("grace", 0L)
    fun setGraceMs(c: Context, v: Long) = sp(c).edit().putLong("grace", v).apply()

    fun pendingCamera(c: Context): String? = sp(c).getString("cam", null)
    fun setPendingCamera(c: Context, v: String?) = sp(c).edit().putString("cam", v).commit()
}
