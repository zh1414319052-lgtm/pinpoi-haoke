package io.github.fvasco.pinpoi.util

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import io.github.fvasco.pinpoi.R
import java.net.URL
import java.util.regex.Pattern

const val DEBUG = false

private val HTML_PATTERN =
    Pattern.compile("<(\\w+)(\\s[^<>]*)?>.*<\\/\\1>|<\\w+(\\s[^<>]*)?/>", Pattern.DOTALL)

private val COORDINATE_INPUT_REGEX =
    """\s*(?:geo:(?://)?)?([+-]?\d+(?:\.\d+)?)(?:\s*[,，]\s*|\s+)([+-]?\d+(?:\.\d+)?)(?:\?.*)?\s*""".toRegex()

/**
 * Check value and throw assertion error if false
 */
fun assertDebug(check: Boolean, value: Any? = null) {
    if (DEBUG && !check)
        throw AssertionError(value?.toString())
}

/**
 * Try to detect HTML text
 */
fun CharSequence?.isHtml(): Boolean {
    return this != null && HTML_PATTERN.matcher(this).find()
}

/**
 * Check if text is a uri
 */
fun CharSequence?.isUri(): Boolean {
    return this?.matches("\\w{3,10}:/{1,3}.+".toRegex()) ?: false
}

/**
 * Append text (if present) to string builder using a separator (if present)
 */
fun append(text: CharSequence?, separator: CharSequence?, stringBuilder: StringBuilder) {
    if (!text.isNullOrEmpty()) {
        if (stringBuilder.isNotEmpty() && separator != null) {
            stringBuilder.append(separator)
        }
        stringBuilder.append(text)
    }
}

/**
 * Parse coordinate text in decimal or integer form, supporting ASCII/Chinese commas and geo: URIs.
 */
fun parseCoordinatesText(raw: String): Pair<String, String>? {
    val match = COORDINATE_INPUT_REGEX.matchEntire(raw.trim()) ?: return null
    val lat = match.groupValues[1].toDoubleOrNull() ?: return null
    val lon = match.groupValues[2].toDoubleOrNull() ?: return null
    if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
    return match.groupValues[1] to match.groupValues[2]
}

/**
 * Resolve a user-visible file name for a content:// or file:// URI.
 */
fun Context.resolveDisplayName(uri: Uri): String? {
    if (uri.scheme.equals("content", ignoreCase = true)) {
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
        }
    }
    val segment = uri.lastPathSegment ?: return null
    return segment.substringAfterLast('/').substringAfterLast(':').takeIf { it.isNotBlank() }
}

/**
 * Open a URL in the system default external browser with graceful fallback messaging.
 */
fun Context.openExternalUrl(url: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Log.w("PinPoi", "No browser found for $url", e)
        showLongToast(R.string.error_open_browser, this)
    } catch (e: Exception) {
        Log.w("PinPoi", "Cannot open $url", e)
        showLongToast(R.string.error_open_browser, this)
    }
}

/**
 * Create an usable URL
 */
fun makeURL(url: String): URL {
    val trimmed = url.trim()
    val spec = when {
        trimmed.startsWith("/") -> "file://$trimmed"
        trimmed.startsWith("http://") -> "https${trimmed.substring(4)}"
        else -> trimmed
    }
    return URL(spec)
}
