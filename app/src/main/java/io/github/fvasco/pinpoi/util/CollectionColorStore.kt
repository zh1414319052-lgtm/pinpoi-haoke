package io.github.fvasco.pinpoi.util

import android.content.Context
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import androidx.core.content.edit
import io.github.fvasco.pinpoi.R
import kotlin.math.abs

data class PinColorOption(
    val key: String,
    @StringRes val labelRes: Int,
    @ColorInt val colorInt: Int? // null means auto palette
)

/**
 * Persists optional user-selected pin colors per collection without altering SQLite schema.
 */
object CollectionColorStore {

    private const val PREFS_NAME = "pinpoi_collection_colors"
    private const val KEY_PREFIX = "col_color_"

    val OPTIONS: List<PinColorOption> = listOf(
        PinColorOption("auto", R.string.color_auto, null),
        PinColorOption("blue", R.string.color_blue, 0xFF1565C0.toInt()),
        PinColorOption("cyan", R.string.color_cyan, 0xFF00838F.toInt()),
        PinColorOption("green", R.string.color_green, 0xFF2E7D32.toInt()),
        PinColorOption("orange", R.string.color_orange, 0xFFEF6C00.toInt()),
        PinColorOption("red", R.string.color_red, 0xFFC62828.toInt()),
        PinColorOption("purple", R.string.color_purple, 0xFF6A1B9A.toInt()),
        PinColorOption("indigo", R.string.color_indigo, 0xFF283593.toInt()),
        PinColorOption("brown", R.string.color_brown, 0xFF4E342E.toInt()),
        PinColorOption("pink", R.string.color_pink, 0xFFAD1457.toInt()),
        PinColorOption("olive", R.string.color_olive, 0xFF558B2F.toInt()),
        PinColorOption("teal", R.string.color_teal, 0xFF00695C.toInt()),
        PinColorOption("slate", R.string.color_slate, 0xFF455A64.toInt())
    )

    private val AUTO_PALETTE: List<Int> = OPTIONS.mapNotNull { it.colorInt }

    fun getOption(context: Context, collectionId: Long): PinColorOption {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedKey = prefs.getString(KEY_PREFIX + collectionId, null)
        return OPTIONS.find { it.key == savedKey } ?: OPTIONS.first()
    }

    @ColorInt
    fun resolveColor(context: Context, collectionId: Long, fallbackName: String): Int {
        val chosen = getOption(context, collectionId).colorInt
        if (chosen != null) return chosen
        return AUTO_PALETTE[abs(fallbackName.hashCode()) % AUTO_PALETTE.size]
    }

    fun setOption(context: Context, collectionId: Long, option: PinColorOption) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            if (option.colorInt == null) {
                remove(KEY_PREFIX + collectionId)
            } else {
                putString(KEY_PREFIX + collectionId, option.key)
            }
        }
    }

    fun removeColor(context: Context, collectionId: Long) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            remove(KEY_PREFIX + collectionId)
        }
    }
}
