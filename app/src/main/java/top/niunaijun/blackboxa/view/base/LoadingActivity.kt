package top.niunaijun.blackboxa.view.base

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.KeyEvent
import android.view.Window
import top.niunaijun.blackboxa.R

abstract class LoadingActivity : BaseActivity() {

    private var loadingDialog: Dialog? = null

    fun showLoading() {
        if (isFinishing || isDestroyed) return
        val existing = loadingDialog
        if (existing != null && existing.isShowing) return

        val dialog = Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(R.layout.dialog_loading)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setCancelable(false)
            setCanceledOnTouchOutside(false)
            setOnKeyListener { _, keyCode, _ ->
                keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE
            }
        }
        loadingDialog = dialog
        try {
            dialog.show()
        } catch (_: Throwable) {
        }
    }

    fun hideLoading() {
        val dialog = loadingDialog ?: return
        loadingDialog = null
        try {
            if (dialog.isShowing) {
                dialog.dismiss()
            }
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        hideLoading()
        super.onDestroy()
    }
}
