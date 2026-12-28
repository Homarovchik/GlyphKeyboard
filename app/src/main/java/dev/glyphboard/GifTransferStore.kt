package dev.glyphboard

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Keeps one selected GIF in RAM briefly; receivers may open the same URI more than once. */
internal object GifTransferStore {
    private val pending = ConcurrentHashMap<String, ByteArray>()
    private val handler = Handler(Looper.getMainLooper())

    fun issue(context: Context, bytes: ByteArray): Uri {
        val token = UUID.randomUUID().toString()
        pending[token] = bytes
        // The receiving app can inspect metadata and open the descriptor in separate passes.
        // Keep the payload available for a short window instead of consuming it on first open.
        handler.postDelayed({ pending.remove(token) }, 120_000L)
        return Uri.Builder()
            .scheme("content")
            .authority("${context.packageName}.gifprovider")
            .appendPath("gif")
            .appendPath(token)
            .build()
    }

    fun get(token: String): ByteArray? = pending[token]

    fun size(uri: Uri): Long? = uri.lastPathSegment?.let(pending::get)?.size?.toLong()

    fun discard(uri: Uri) {
        uri.lastPathSegment?.let(pending::remove)
    }
}

class GifContentProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "image/gif"

    override fun getStreamTypes(uri: Uri, mimeTypeFilter: String): Array<String>? =
        if (android.content.ClipDescription.compareMimeTypes("image/gif", mimeTypeFilter)) {
            arrayOf("image/gif")
        } else null

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        require(mode == "r") { "GIF доступна только для чтения" }
        val token = uri.lastPathSegment ?: throw IllegalArgumentException("Некорректный GIF URI")
        val bytes = GifTransferStore.get(token) ?: throw java.io.FileNotFoundException("Временная GIF уже недоступна")
        val pipe = ParcelFileDescriptor.createReliablePipe()
        Thread({
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { output ->
                    output.write(bytes)
                    output.flush()
                }
            } catch (error: Exception) {
                runCatching { pipe[1].closeWithError(error.message ?: "GIF transfer failed") }
            }
        }, "glyphboard-gif-transfer").start()
        return pipe[0]
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val row = android.database.MatrixCursor(columns, 1)
        val values = Array<Any?>(columns.size) { index ->
            when (columns[index]) {
                OpenableColumns.DISPLAY_NAME -> "glyphboard.gif"
                OpenableColumns.SIZE -> GifTransferStore.size(uri)
                else -> null
            }
        }
        row.addRow(values)
        return row
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
