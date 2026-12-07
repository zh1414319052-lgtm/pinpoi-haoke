package io.github.fvasco.pinpoi.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import kotlin.math.cos
import kotlin.math.sin

/**
 * Generates crisp Style B teardrop map pin drawables with a dynamic collection color,
 * pure white outline, and either a clean white center dot or an amber-gold star for favourites.
 */
object PinMarkerDrawableHelper {

    private val cache = LinkedHashMap<Long, BitmapDrawable>(64, 0.75f, true)

    fun createPinDrawable(
        context: Context,
        fillColor: Int,
        isFavourite: Boolean,
        hasNote: Boolean = false
    ): Drawable {
        val density = context.resources.displayMetrics.density
        val key = (fillColor.toLong() shl 4) or
            (if (isFavourite) 2L else 0L) or
            (if (hasNote) 1L else 0L)
        synchronized(cache) {
            cache[key]?.let { existing ->
                return existing.constantState?.newDrawable(context.resources) ?: existing
            }
        }

        val widthPx = (30f * density).toInt().coerceAtLeast(30)
        val heightPx = (38f * density).toInt().coerceAtLeast(38)
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val cx = widthPx / 2f
        val headRadius = widthPx * 0.37f
        val headCy = headRadius + 2.5f * density
        val tipY = heightPx - 2.5f * density

        // Subtle soft ground shadow
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 15, 32, 65)
            style = Paint.Style.FILL
        }
        canvas.drawOval(
            cx - headRadius * 0.55f,
            tipY - 2.2f * density,
            cx + headRadius * 0.55f,
            tipY + 1.8f * density,
            shadowPaint
        )

        // Teardrop silhouette path
        val path = Path().apply {
            moveTo(cx, tipY)
            cubicTo(
                cx - headRadius * 0.35f, headCy + headRadius * 1.15f,
                cx - headRadius * 1.05f, headCy + headRadius * 0.55f,
                cx - headRadius, headCy
            )
            arcTo(
                cx - headRadius,
                headCy - headRadius,
                cx + headRadius,
                headCy + headRadius,
                180f,
                180f,
                false
            )
            cubicTo(
                cx + headRadius * 1.05f, headCy + headRadius * 0.55f,
                cx + headRadius * 0.35f, headCy + headRadius * 1.15f,
                cx, tipY
            )
            close()
        }

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fillColor
            style = Paint.Style.FILL
        }
        canvas.drawPath(path, fillPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 1.9f * density
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(path, borderPaint)

        // Center badge: white circle with optional gold star for favourites
        val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        if (isFavourite) {
            canvas.drawCircle(cx, headCy, headRadius * 0.52f, innerPaint)
            drawFivePointStar(canvas, cx, headCy, headRadius * 0.42f, Color.parseColor("#E08B00"))
        } else {
            val dotRadius = if (hasNote) headRadius * 0.44f else headRadius * 0.36f
            canvas.drawCircle(cx, headCy, dotRadius, innerPaint)
            if (hasNote) {
                val innerDot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = fillColor
                    style = Paint.Style.FILL
                }
                canvas.drawCircle(cx, headCy, headRadius * 0.16f, innerDot)
            }
        }

        val drawable = BitmapDrawable(context.resources, bitmap)
        synchronized(cache) {
            if (cache.size > 48) {
                val firstKey = cache.keys.firstOrNull()
                if (firstKey != null) cache.remove(firstKey)
            }
            cache[key] = drawable
        }
        return drawable
    }

    private fun drawFivePointStar(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        outerRadius: Float,
        color: Int
    ) {
        val innerRadius = outerRadius * 0.45f
        val star = Path()
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) outerRadius else innerRadius
            val angle = Math.toRadians((i * 36.0) - 90.0)
            val x = cx + (r * cos(angle)).toFloat()
            val y = cy + (r * sin(angle)).toFloat()
            if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
        }
        star.close()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        canvas.drawPath(star, paint)
    }
}
