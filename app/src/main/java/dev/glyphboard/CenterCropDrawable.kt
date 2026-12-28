package dev.glyphboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import kotlin.math.roundToInt

internal class CenterCropDrawable(
    private val bitmap: Bitmap,
    dimPercent: Int
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scrimPaint = Paint().apply {
        val alpha = (dimPercent.coerceIn(0, 80) * 255f / 100f).roundToInt()
        color = Color.argb(alpha, 0, 0, 0)
    }
    private val destination = RectF()

    override fun draw(canvas: Canvas) {
        val drawBounds = bounds
        if (drawBounds.isEmpty || bitmap.isRecycled) return
        val scale = maxOf(
            drawBounds.width().toFloat() / bitmap.width,
            drawBounds.height().toFloat() / bitmap.height
        )
        val width = bitmap.width * scale
        val height = bitmap.height * scale
        val left = drawBounds.left + (drawBounds.width() - width) / 2f
        val top = drawBounds.top + (drawBounds.height() - height) / 2f
        destination.set(left, top, left + width, top + height)
        canvas.drawBitmap(bitmap, null, destination, paint)
        canvas.drawRect(drawBounds, scrimPaint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
