package io.github.fvasco.pinpoi

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import io.github.fvasco.pinpoi.util.PrimaryLanguageHelper
import java.io.File

class PinPoiApplication : Application() {

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(PrimaryLanguageHelper.wrapContext(base))
    }

    override fun onCreate() {
        super.onCreate()
        PrimaryLanguageHelper.applyDefaultLocale()
        configureOsmDroid()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        PrimaryLanguageHelper.applyDefaultLocale()
    }

    private fun configureOsmDroid() {
        val osmConfig = org.osmdroid.config.Configuration.getInstance()
        val basePath = File(cacheDir, "osmdroid")
        val tileCache = File(basePath, "tiles")
        if (!tileCache.exists()) {
            tileCache.mkdirs()
        }
        osmConfig.osmdroidBasePath = basePath
        osmConfig.osmdroidTileCache = tileCache
        osmConfig.userAgentValue = "$packageName/${BuildConfig.VERSION_NAME}"
    }
}
