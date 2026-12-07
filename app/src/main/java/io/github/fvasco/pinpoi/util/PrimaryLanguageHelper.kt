package io.github.fvasco.pinpoi.util

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Resolves UI language strictly from the FIRST entry in the system preferred language list:
 * - Any Chinese variant (`zh`, `zh-CN`, `zh-TW`, `zh-HK`, `zh-SG`, `zh-Hans`, `zh-Hant`, ...) -> Simplified Chinese
 * - English (`en*`) or any other primary language / unavailable -> English
 *
 * Secondary entries in the system language list are intentionally ignored so that e.g.
 * `[en-US, zh-CN]` or `[ja-JP, zh-TW]` never fall back to Chinese.
 */
object PrimaryLanguageHelper {

    private val SIMPLIFIED_CHINESE: Locale = Locale.SIMPLIFIED_CHINESE
    private val ENGLISH: Locale = Locale.ENGLISH

    /**
     * Pure tag resolver for unit testing and shared language selection.
     */
    fun resolveTargetLocaleFromTag(primaryLanguageTag: String?): Locale {
        val raw = primaryLanguageTag?.trim().orEmpty()
        if (raw.isEmpty()) return ENGLISH
        val normalized = raw.replace('_', '-').lowercase(Locale.ROOT)
        val primarySubtag = normalized.substringBefore('-')
        return if (primarySubtag == "zh") SIMPLIFIED_CHINESE else ENGLISH
    }

    /**
     * Read the real system preferred language list (index 0 only), bypassing any app-local override.
     */
    fun resolveSystemPrimaryLocale(): Locale {
        val systemLocales = try {
            Resources.getSystem()?.configuration?.locales
        } catch (_: Exception) {
            null
        }
        val firstLocale = when {
            systemLocales != null && !systemLocales.isEmpty -> systemLocales.get(0)
            else -> {
                val defaultList = LocaleList.getDefault()
                if (!defaultList.isEmpty) defaultList.get(0) else null
            }
        }
        return resolveTargetLocaleFromTag(firstLocale?.toLanguageTag() ?: firstLocale?.language)
    }

    fun isSimplifiedChinese(locale: Locale = resolveSystemPrimaryLocale()): Boolean =
        locale.language.equals("zh", ignoreCase = true)

    fun wrapContext(base: Context): Context {
        val targetLocale = resolveSystemPrimaryLocale()
        Locale.setDefault(targetLocale)
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(targetLocale))
        return base.createConfigurationContext(config)
    }

    fun applyDefaultLocale(): Locale {
        val targetLocale = resolveSystemPrimaryLocale()
        Locale.setDefault(targetLocale)
        return targetLocale
    }

    fun formatDateTime(epochMillis: Long): String {
        val targetLocale = resolveSystemPrimaryLocale()
        val formatter = DateFormat.getDateTimeInstance(
            DateFormat.MEDIUM,
            DateFormat.SHORT,
            targetLocale
        )
        return formatter.format(Date(epochMillis))
    }
}
