package vn.khachung.giuten

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast

/** Hộp thoại xác nhận tên file → (đổi tên nếu muốn) → chuẩn bị → gửi. */
object Flow {

    private const val THEME = android.R.style.Theme_Material_Light_Dialog_Alert

    fun confirmAndSend(act: Activity, items: MutableList<Incoming.Item>, onFinish: () -> Unit) {
        if (items.isEmpty()) { onFinish(); return }
        val zalo = ShareHelper.isZaloInstalled(act)
        val labels = items.mapIndexed { i, it ->
            val s = Incoming.humanSize(it.size)
            "${i + 1}. ${it.name}" + (if (s.isNotEmpty()) "   ($s)" else "") + "   ✏️"
        }.toTypedArray()

        AlertDialog.Builder(act, THEME)
            .setTitle("Kiểm tra tên file – chạm để đổi tên")
            .setItems(labels) { _, which ->
                renameDialog(act, items[which].name) { newName ->
                    if (newName != null) items[which].name = newName
                    confirmAndSend(act, items, onFinish)
                }
            }
            .setPositiveButton(if (zalo) "Gửi Zalo" else "Gửi") { _, _ ->
                send(act, items, toZalo = true, onFinish = onFinish)
            }
            .setNeutralButton("App khác") { _, _ ->
                send(act, items, toZalo = false, onFinish = onFinish)
            }
            .setNegativeButton("Hủy") { _, _ -> onFinish() }
            .setOnCancelListener { onFinish() }
            .show()
    }

    fun renameDialog(act: Activity, current: String, done: (String?) -> Unit) {
        val input = EditText(act).apply {
            setText(current)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            val dot = current.lastIndexOf('.')
            if (dot > 0) setSelection(0, dot) else selectAll()
        }
        val pad = (20 * act.resources.displayMetrics.density).toInt()
        val box = FrameLayout(act).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        val dlg = AlertDialog.Builder(act, THEME)
            .setTitle("Đổi tên file")
            .setView(box)
            .setPositiveButton("OK") { _, _ ->
                val v = input.text.toString().trim()
                done(if (v.isEmpty()) null else v)
            }
            .setNegativeButton("Hủy") { _, _ -> done(null) }
            .setOnCancelListener { done(null) }
            .create()
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
        input.requestFocus()
    }

    fun send(act: Activity, items: List<Incoming.Item>, toZalo: Boolean, onFinish: () -> Unit) {
        @Suppress("DEPRECATION")
        val progress = android.app.ProgressDialog(act, THEME).apply {
            setMessage("Đang chuẩn bị ${items.size} file…")
            setCancelable(false)
            show()
        }
        Thread {
            val result = try {
                Result.success(Incoming.prepare(act, items))
            } catch (e: Exception) {
                Result.failure(e)
            }
            act.runOnUiThread {
                try { progress.dismiss() } catch (_: Exception) {}
                result.onSuccess { files ->
                    try {
                        ShareHelper.share(act, files, toZalo)
                    } catch (e: Exception) {
                        Toast.makeText(act, "Lỗi gửi: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }.onFailure { e ->
                    Toast.makeText(act, "Lỗi đọc file: ${e.message}", Toast.LENGTH_LONG).show()
                }
                onFinish()
            }
        }.start()
    }
}
