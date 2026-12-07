package io.github.fvasco.pinpoi

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.view.Menu
import androidx.annotation.ColorRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.fvasco.pinpoi.util.PrimaryLanguageHelper
import java.util.Locale

/**
 * Base activity enforcing system primary-language (index 0) locale resolution across
 * fresh launch, activity recreation, and system language changes, plus consistent
 * edge-to-edge system bar appearance and toolbar icon contrast.
 */
abstract class BaseActivity : AppCompatActivity() {

    private var appliedLocale: Locale? = null

    protected open val useImmersiveEdgeToEdge: Boolean = false

    override fun attachBaseContext(newBase: Context) {
        val target = PrimaryLanguageHelper.resolveSystemPrimaryLocale()
        appliedLocale = target
        super.attachBaseContext(PrimaryLanguageHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        PrimaryLanguageHelper.applyDefaultLocale()
        super.onCreate(savedInstanceState)
        if (useImmersiveEdgeToEdge) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
        }
        applySystemBarAppearance()
    }

    override fun onResume() {
        super.onResume()
        val currentTarget = PrimaryLanguageHelper.resolveSystemPrimaryLocale()
        if (appliedLocale != null && appliedLocale != currentTarget) {
            appliedLocale = currentTarget
            recreate()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applySystemBarAppearance()
        val currentTarget = PrimaryLanguageHelper.resolveSystemPrimaryLocale()
        if (appliedLocale != null && appliedLocale != currentTarget) {
            appliedLocale = currentTarget
            recreate()
        }
    }

    protected fun isNightMode(): Boolean {
        val mode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    private fun applySystemBarAppearance() {
        val lightBars = !isNightMode()
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = lightBars
            isAppearanceLightNavigationBars = lightBars
        }
    }

    protected fun tintMenuIcons(
        menu: Menu,
        @ColorRes defaultTintRes: Int = R.color.pinpoi_text_primary
    ) {
        val defaultColor = ContextCompat.getColor(this, defaultTintRes)
        for (i in 0 until menu.size()) {
            val item = menu.getItem(i)
            item.icon?.let { raw ->
                val wrapped = DrawableCompat.wrap(raw.mutate())
                DrawableCompat.setTint(wrapped, defaultColor)
                item.icon = wrapped
            }
        }
    }
}
