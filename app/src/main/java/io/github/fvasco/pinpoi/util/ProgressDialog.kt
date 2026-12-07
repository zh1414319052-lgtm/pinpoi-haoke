package io.github.fvasco.pinpoi.util

import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

class ProgressDialog(context: Context) : DialogInterface {

    private val dialog: AlertDialog

    private val tvText = TextView(context)

    init {
        val density = context.resources.displayMetrics.density
        val paddingPx = (20 * density).toInt()
        val gapPx = (16 * density).toInt()

        val ll = LinearLayout(context)
        ll.orientation = LinearLayout.HORIZONTAL
        ll.setPadding(paddingPx, paddingPx, paddingPx, paddingPx)
        ll.gravity = Gravity.CENTER_VERTICAL

        val progressBar = ProgressBar(context)
        progressBar.isIndeterminate = true
        val pbParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        pbParams.marginEnd = gapPx
        progressBar.layoutParams = pbParams
        ll.addView(progressBar)

        tvText.textSize = 15f
        tvText.layoutParams = LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            1f
        )
        ll.addView(tvText)

        val builder = AlertDialog.Builder(context)
        builder.setCancelable(false)
        builder.setView(ll)
        dialog = builder.create()
    }

    fun setTitle(title: CharSequence?) {
        runOnUiThread {
            tvText.text = title
        }
    }

    fun show() {
        runOnUiThread {
            if (!dialog.isShowing) {
                dialog.show()
                val window = dialog.window
                if (window != null) {
                    val layoutParams = WindowManager.LayoutParams()
                    layoutParams.copyFrom(window.attributes)
                    layoutParams.width = WindowManager.LayoutParams.MATCH_PARENT
                    layoutParams.height = WindowManager.LayoutParams.WRAP_CONTENT
                    window.attributes = layoutParams
                }
            }
        }
    }

    override fun dismiss() {
        runOnUiThread {
            if (dialog.isShowing) {
                dialog.dismiss()
            }
        }
    }

    override fun cancel() {
        runOnUiThread {
            if (dialog.isShowing) {
                dialog.cancel()
            }
        }
    }
}
