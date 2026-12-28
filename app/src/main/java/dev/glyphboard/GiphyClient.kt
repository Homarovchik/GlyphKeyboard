package dev.glyphboard

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class GifItem(
    val id: String,
    val title: String,
    val previewUrl: String,
    val previewWidth: Int,
    val previewHeight: Int,
    val transferUrl: String,
    val pageUrl: String,
    val creatorUsername: String? = null,
    val creatorDisplayName: String? = null
)

/** Direct, non-caching GIPHY API/media client. API and media requests are made from this device. */
internal object GiphyClient {
    private const val API_BASE = "https://api.giphy.com/v1/gifs"

    fun trending(apiKey: String, rating: String, limit: Int = 18): List<GifItem> =
        requestItems("$API_BASE/trending?${commonParams(apiKey, rating)}&limit=$limit")

    fun search(apiKey: String, rating: String, query: String, language: String = "ru", limit: Int = 18): List<GifItem> {
        val safeQuery = query.trim().take(50)
        require(safeQuery.isNotBlank()) { "Введи запрос для поиска GIF" }
        val q = URLEncoder.encode(safeQuery, "UTF-8")
        val lang = if (language == "en") "en" else "ru"
        return requestItems("$API_BASE/search?${commonParams(apiKey, rating)}&q=$q&lang=$lang&limit=$limit")
    }

    fun byIds(apiKey: String, rating: String, ids: List<String>): List<GifItem> {
        if (ids.isEmpty()) return emptyList()
        val value = URLEncoder.encode(ids.take(30).joinToString(","), "UTF-8")
        return requestItems("$API_BASE?${commonParams(apiKey, rating)}&ids=$value")
    }

    fun downloadForImmediateTransfer(mediaUrl: String): ByteArray {
        val connection = URL(mediaUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = 12_000
        connection.readTimeout = 20_000
        connection.useCaches = false
        connection.setRequestProperty("Cache-Control", "no-cache, no-store")
        connection.setRequestProperty("Accept", "image/gif")
        try {
            connection.connect()
            check(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "GIPHY не смог отдать выбранную GIF (HTTP ${connection.responseCode})"
            }
            val declaredLength = connection.contentLengthLong
            require(declaredLength <= 6L * 1024L * 1024L || declaredLength < 0) { "GIF слишком большая для передачи" }
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 6 * 1024 * 1024) { "GIF превышает лимит 6 МБ" }
                    output.write(buffer, 0, count)
                }
            }
            val bytes = output.toByteArray()
            require(bytes.isNotEmpty() && bytes.size >= 6 &&
                (bytes.copyOfRange(0, 6).toString(Charsets.US_ASCII).startsWith("GIF8"))) {
                "GIPHY вернул неподдерживаемый формат. Попробуй другую GIF."
            }
            return bytes
        } finally {
            connection.disconnect()
        }
    }

    private fun requestItems(requestUrl: String): List<GifItem> {
        val connection = URL(requestUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = 12_000
        connection.readTimeout = 18_000
        connection.useCaches = false
        connection.setRequestProperty("Cache-Control", "no-cache, no-store")
        connection.setRequestProperty("Accept", "application/json")
        try {
            connection.connect()
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                val error = runCatching { connection.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
                val message = runCatching { JSONObject(error ?: "{}").optJSONObject("meta")?.optString("msg") }.getOrNull()
                throw IllegalStateException(message?.takeIf { it.isNotBlank() } ?: "Ошибка GIPHY: HTTP ${connection.responseCode}")
            }
            val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(text)
            val meta = root.optJSONObject("meta")
            check(meta == null || meta.optInt("status", 200) == 200) {
                meta?.optString("msg")?.takeIf { it.isNotBlank() } ?: "GIPHY вернул ошибку"
            }
            val array = root.optJSONArray("data") ?: return emptyList()
            return buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val images = item.optJSONObject("images") ?: continue
                    // GIPHY supplies dedicated still renditions for preview grids. They are
                    // substantially lighter than loading an animated GIF into every tile.
                    val preview = images.optJSONObject("fixed_height_small_still")
                        ?: images.optJSONObject("fixed_width_small_still")
                        ?: images.optJSONObject("downsized_still")
                        ?: images.optJSONObject("original_still")
                        ?: images.optJSONObject("fixed_height_small")
                        ?: images.optJSONObject("fixed_width_small")
                        ?: continue
                    val previewUrl = preview.optString("url").takeIf { it.startsWith("https://") } ?: continue
                    val previewWidth = preview.optString("width").toIntOrNull()?.coerceAtLeast(1) ?: 160
                    val previewHeight = preview.optString("height").toIntOrNull()?.coerceAtLeast(1) ?: 100
                    val original = images.optJSONObject("downsized_medium")
                        ?: images.optJSONObject("downsized")
                        ?: images.optJSONObject("original") ?: continue
                    val transferUrl = original.optString("url").takeIf { it.startsWith("https://") } ?: continue
                    val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val pageUrl = item.optString("url").takeIf { it.startsWith("https://") }
                        ?: "https://giphy.com/gifs/$id"
                    val user = item.optJSONObject("user")
                    val creatorUsername = user?.optString("username")?.takeIf { it.isNotBlank() }
                    val creatorDisplayName = user?.optString("display_name")?.takeIf { it.isNotBlank() }
                    add(GifItem(
                        id,
                        item.optString("title").ifBlank { "GIF" },
                        previewUrl,
                        previewWidth,
                        previewHeight,
                        transferUrl,
                        pageUrl,
                        creatorUsername,
                        creatorDisplayName
                    ))
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun commonParams(apiKey: String, rating: String): String =
        "api_key=${URLEncoder.encode(apiKey.trim(), "UTF-8")}&rating=${if (rating == "pg") "pg" else "g"}"
}
