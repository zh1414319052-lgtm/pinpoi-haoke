package io.github.fvasco.pinpoi.util

import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding

/**
 * Safe WindowInsets helpers for Android 15 (targetSdk 35) edge-to-edge layout compatibility.
 */
object WindowInsetsHelper {

    fun applyTopSystemBarPadding(view: View) {
        val initialTop = view.paddingTop
        val initialLeft = view.paddingLeft
        val initialRight = view.paddingRight
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.updatePadding(
                left = initialLeft + bars.left,
                top = initialTop + bars.top,
                right = initialRight + bars.right
            )
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }

    fun applyBottomSystemBarPadding(view: View) {
        val initialBottom = view.paddingBottom
        val initialLeft = view.paddingLeft
        val initialRight = view.paddingRight
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.ime()
            )
            v.updatePadding(
                left = initialLeft + bars.left,
                right = initialRight + bars.right,
                bottom = initialBottom + bars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }

    fun applyBottomSystemBarMargin(view: View) {
        val lp = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val initialBottom = lp.bottomMargin
        val initialRight = lp.rightMargin
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            v.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = initialBottom + bars.bottom
                rightMargin = initialRight + bars.right
            }
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }
}
