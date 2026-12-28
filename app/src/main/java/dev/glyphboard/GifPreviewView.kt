package dev.glyphboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Small in-memory preview. GIPHY still renditions are preferred to avoid decoding many animations. */
internal class GifPreviewView(context: Context, private val mediaUrl: String) : View(context) {
    companion object {
        private val loader = Executors.newFixedThreadPool(3)
        private const val MAX_PREVIEW_BYTES = 1_500_000
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    @Volatile private var movie: Movie? = null
    @Volatile private var bitmap: Bitmap? = null
    @Volatile private var failed = false
    private var startedAt = 0L
    @Volatile private var loadTask: Future<*>? = null
    @Volatile private var activeConnection: HttpURLConnection? = null

    init {
        setBackgroundColor(Color.rgb(42, 42, 46))
        loadTask = loader.submit {
            val bytes = runCatching {
                val connection = URL(mediaUrl).openConnection() as HttpURLConnection
                activeConnection = connection
                connection.connectTimeout = 10_000
                connection.readTimeout = 15_000
                connection.instanceFollowRedirects = true
                connection.useCaches = false
                connection.setRequestProperty("Cache-Control", "no-cache, no-store")
                connection.setRequestProperty("Accept", "image/gif,image/webp,image/png,image/jpeg")
                try {
                    check(connection.responseCode == HttpURLConnection.HTTP_OK) {
                        "Preview HTTP ${connection.responseCode}"
                    }
                    connection.inputStream.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= MAX_PREVIEW_BYTES) { "GIF preview too large" }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                } finally {
                    activeConnection = null
                    connection.disconnect()
                }
            }.getOrNull()
            val decodedMovie = bytes?.let { Movie.decodeByteArray(it, 0, it.size) }
            val decodedBitmap = if (decodedMovie == null && bytes != null) {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } else null
            post {
                movie = decodedMovie
                bitmap = decodedBitmap
                failed = decodedMovie == null && decodedBitmap == null
                startedAt = SystemClock.uptimeMillis()
                invalidate()
            }
        }
    }

    override fun onDetachedFromWindow() {
        loadTask?.cancel(true)
        loadTask = null
        activeConnection?.disconnect()
        activeConnection = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val currentMovie = movie
        val currentBitmap = bitmap
        if (currentMovie == null && currentBitmap == null) {
            paint.color = if (failed) Color.argb(150, 255, 255, 255) else Color.argb(70, 255, 255, 255)
            canvas.drawCircle(width / 2f, height / 2f, dp(if (failed) 5 else 3).toFloat(), paint)
            return
        }

        val sourceWidth = (currentMovie?.width() ?: currentBitmap?.width ?: 1).coerceAtLeast(1)
        val sourceHeight = (currentMovie?.height() ?: currentBitmap?.height ?: 1).coerceAtLeast(1)
        val scale = maxOf(width.toFloat() / sourceWidth, height.toFloat() / sourceHeight)
        val drawWidth = sourceWidth * scale
        val drawHeight = sourceHeight * scale
        val left = (width - drawWidth) / 2f
        val top = (height - drawHeight) / 2f
        canvas.save()
        canvas.clipRect(RectF(0f, 0f, width.toFloat(), height.toFloat()))
        if (currentMovie != null) {
            val duration = currentMovie.duration()
            val time = if (duration > 0) ((SystemClock.uptimeMillis() - startedAt) % duration).toInt() else 0
            currentMovie.setTime(time)

            // Movie.draw() uses the GIF's intrinsic pixel dimensions. Unlike drawBitmap(dstRect),
            // it does not scale into the destination bounds by itself. Apply the same center-crop
            // transform explicitly or small GIPHY renditions remain tiny in the tile's corner.
            canvas.save()
            canvas.translate(left, top)
            canvas.scale(scale, scale)
            currentMovie.draw(canvas, 0f, 0f, paint)
            canvas.restore()
            if (duration > 0) postInvalidateDelayed(100L)
        } else {
            currentBitmap?.let { canvas.drawBitmap(it, null, RectF(left, top, left + drawWidth, top + drawHeight), paint) }
        }
        canvas.restore()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
