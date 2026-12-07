package io.github.fvasco.pinpoi.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class PrimaryLanguageHelperTest {

    @Test
    fun resolveTargetLocale_chineseVariantsMapToSimplifiedChinese() {
        val chineseTags = listOf(
            "zh",
            "zh-CN",
            "zh_CN",
            "zh-SG",
            "zh-Hans",
            "zh-Hans-CN",
            "zh-TW",
            "zh-HK",
            "zh-MO",
            "zh-Hant",
            "zh-Hant-TW",
            "ZH-hk"
        )
        for (tag in chineseTags) {
            assertEquals("Expected Simplified Chinese for $tag", Locale.SIMPLIFIED_CHINESE,
                PrimaryLanguageHelper.resolveTargetLocaleFromTag(tag))
        }
    }

    @Test
    fun resolveTargetLocale_nonChineseAndMissingMapToEnglish() {
        val nonChineseTags = listOf(
            "en",
            "en-US",
            "en-GB",
            "ja-JP",
            "fr-FR",
            "de-DE",
            "ko-KR",
            "",
            "   ",
            null
        )
        for (tag in nonChineseTags) {
            assertEquals("Expected English for $tag", Locale.ENGLISH,
                PrimaryLanguageHelper.resolveTargetLocaleFromTag(tag))
        }
    }

    @Test
    fun parseCoordinatesText_handlesDecimalIntegerChineseCommaAndGeoUri() {
        assertEquals("39.9042" to "116.4074", parseCoordinatesText("39.9042, 116.4074"))
        assertEquals("39.9042" to "116.4074", parseCoordinatesText("39.9042，116.4074"))
        assertEquals("30" to "120", parseCoordinatesText("30, 120"))
        assertEquals("-33.8688" to "151.2093", parseCoordinatesText("geo:-33.8688,151.2093?q=Sydney"))
        assertNull(parseCoordinatesText("95.0, 120.0"))
        assertNull(parseCoordinatesText("Beijing"))
    }
}
