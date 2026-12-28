package dev.glyphboard

import android.content.Context
import android.graphics.Color
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

internal object GlyphPrefs {
    private const val FILE = "glyphboard_settings"
    private const val KEY_THEME = "theme"
    private const val KEY_HEIGHT = "key_height"
    private const val KEY_ROUNDNESS = "roundness"
    private const val KEY_HAPTICS = "haptics"
    private const val KEY_SOUND = "sound"
    private const val KEY_FAVORITES = "favorites"
    private const val KEY_RECENTS = "recents"
    private const val KEY_EMOJI_FAVORITES = "emoji_favorites"
    private const val KEY_EMOJI_RECENTS = "emoji_recents"
    private const val KEY_EMOJI_SKIN_TONE = "emoji_skin_tone"
    private const val KEY_ACCENT = "accent_hex"
    private const val KEY_LANGUAGE = "language"
    private const val KEY_KEYBOARD_BACKGROUND = "keyboard_background_hex"
    private const val KEY_KEY_COLOR = "key_color_hex"
    private const val KEY_TEXT_COLOR = "text_color_hex"
    private const val KEY_BACKGROUND_IMAGE_ENABLED = "background_image_enabled"
    private const val KEY_BACKGROUND_IMAGE_REVISION = "background_image_revision"
    private const val KEY_BACKGROUND_IMAGE_DIM_PERCENT = "background_image_dim_percent"
    private const val KEY_AUTO_CORRECT = "auto_correct"
    private const val KEY_CUSTOM_CORRECTIONS = "custom_corrections"
    private const val KEY_CLIPBOARD_HISTORY = "clipboard_history"
    private const val KEY_CLIPBOARD_HISTORY_INITIALIZED = "clipboard_history_initialized"
    private const val KEY_CLIPBOARD_LAST_SIGNATURE = "clipboard_last_signature"
    private const val KEY_CLIPBOARD_ENABLED = "clipboard_history_enabled"
    private const val KEY_CLIPBOARD_EXPIRY = "clipboard_history_expiry"
    private const val CLIPBOARD_LIFETIME_MS = 24L * 60L * 60L * 1000L
    private const val KEY_LANGUAGE_SWITCH_MODE = "language_switch_mode"
    private const val KEY_GIPHY_API_KEY = "giphy_api_key"
    private const val KEY_GIPHY_RATING = "giphy_rating"
    private const val KEY_GIPHY_RECENTS = "giphy_recents"
    private const val KEY_GIPHY_FAVORITES = "giphy_favorites"
    private const val SEPARATOR = "\u001F"
    private const val PAIR_SEPARATOR = "\u001E"

    // The IME checks this map while typing; parse SharedPreferences only once per process.
    @Volatile private var cachedCustomCorrections: Map<String, String>? = null

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun theme(context: Context): String = prefs(context).getString(KEY_THEME, "midnight") ?: "midnight"
    fun setTheme(context: Context, value: String) = prefs(context).edit().putString(KEY_THEME, value).apply()
    fun keyHeight(context: Context): Int = prefs(context).getInt(KEY_HEIGHT, 43).coerceIn(38, 58)
    fun setKeyHeight(context: Context, value: Int) = prefs(context).edit().putInt(KEY_HEIGHT, value.coerceIn(38, 58)).apply()
    fun roundness(context: Context): Int = prefs(context).getInt(KEY_ROUNDNESS, 12).coerceIn(4, 20)
    fun setRoundness(context: Context, value: Int) = prefs(context).edit().putInt(KEY_ROUNDNESS, value.coerceIn(4, 20)).apply()
    fun haptics(context: Context): Boolean = prefs(context).getBoolean(KEY_HAPTICS, false)
    fun setHaptics(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_HAPTICS, value).apply()
    fun sound(context: Context): Boolean = prefs(context).getBoolean(KEY_SOUND, false)
    fun setSound(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_SOUND, value).apply()
    fun accentHex(context: Context): String = prefs(context).getString(KEY_ACCENT, "") ?: ""
    fun setAccentHex(context: Context, value: String) = prefs(context).edit().putString(KEY_ACCENT, value).apply()
    fun language(context: Context): String = prefs(context).getString(KEY_LANGUAGE, "ru") ?: "ru"
    fun setLanguage(context: Context, value: String) = prefs(context).edit().putString(KEY_LANGUAGE, value).apply()
    fun keyboardBackgroundHex(context: Context): String = prefs(context).getString(KEY_KEYBOARD_BACKGROUND, "") ?: ""
    fun setKeyboardBackgroundHex(context: Context, value: String) = prefs(context).edit().putString(KEY_KEYBOARD_BACKGROUND, value).apply()
    fun keyColorHex(context: Context): String = prefs(context).getString(KEY_KEY_COLOR, "") ?: ""
    fun setKeyColorHex(context: Context, value: String) = prefs(context).edit().putString(KEY_KEY_COLOR, value).apply()
    fun textColorHex(context: Context): String = prefs(context).getString(KEY_TEXT_COLOR, "") ?: ""
    fun setTextColorHex(context: Context, value: String) = prefs(context).edit().putString(KEY_TEXT_COLOR, value).apply()

    fun backgroundImageEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BACKGROUND_IMAGE_ENABLED, false) && backgroundImageFile(context).exists()

    fun setBackgroundImageEnabled(context: Context, value: Boolean) =
        prefs(context).edit().putBoolean(KEY_BACKGROUND_IMAGE_ENABLED, value).apply()

    fun backgroundImageFile(context: Context) = java.io.File(context.filesDir, "keyboard-background.png")

    /** 0 = original brightness, 80 = strongly dimmed. 24% preserves the previous built-in scrim. */
    fun backgroundImageDimPercent(context: Context): Int =
        prefs(context).getInt(KEY_BACKGROUND_IMAGE_DIM_PERCENT, 24).coerceIn(0, 80)

    fun setBackgroundImageDimPercent(context: Context, value: Int) =
        prefs(context).edit().putInt(KEY_BACKGROUND_IMAGE_DIM_PERCENT, value.coerceIn(0, 80)).apply()
    fun backgroundImageRevision(context: Context): Int = prefs(context).getInt(KEY_BACKGROUND_IMAGE_REVISION, 0)
    fun bumpBackgroundImageRevision(context: Context) {
        prefs(context).edit().putInt(KEY_BACKGROUND_IMAGE_REVISION, backgroundImageRevision(context) + 1).apply()
    }

    fun autoCorrect(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO_CORRECT, false)
    fun setAutoCorrect(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_AUTO_CORRECT, value).apply()

    fun languageSwitchMode(context: Context): String =
        prefs(context).getString(KEY_LANGUAGE_SWITCH_MODE, "swipe") ?: "swipe"

    fun setLanguageSwitchMode(context: Context, value: String) {
        val safe = value.takeIf { it in setOf("button", "long_press", "swipe", "button_swipe") } ?: "swipe"
        prefs(context).edit().putString(KEY_LANGUAGE_SWITCH_MODE, safe).apply()
    }

    fun giphyApiKey(context: Context): String = prefs(context).getString(KEY_GIPHY_API_KEY, "") ?: ""
    fun setGiphyApiKey(context: Context, value: String) =
        prefs(context).edit().putString(KEY_GIPHY_API_KEY, value.trim()).apply()

    /** User-selectable, age-appropriate GIPHY ratings. */
    fun giphyRating(context: Context): String =
        prefs(context).getString(KEY_GIPHY_RATING, "g")?.takeIf { it == "g" || it == "pg" } ?: "g"

    fun setGiphyRating(context: Context, value: String) =
        prefs(context).edit().putString(KEY_GIPHY_RATING, if (value == "pg") "pg" else "g").apply()

    fun giphyRecents(context: Context): List<String> = readList(context, KEY_GIPHY_RECENTS).take(30)

    fun addGiphyRecent(context: Context, id: String) {
        if (id.isBlank()) return
        val current = readList(context, KEY_GIPHY_RECENTS)
        current.remove(id)
        current.add(0, id)
        writeList(context, KEY_GIPHY_RECENTS, current.take(30))
    }

    fun giphyFavorites(context: Context): List<String> = readList(context, KEY_GIPHY_FAVORITES).take(50)

    fun toggleGiphyFavorite(context: Context, id: String): Boolean {
        if (id.isBlank()) return false
        val current = readList(context, KEY_GIPHY_FAVORITES)
        val added = if (id in current) { current.remove(id); false } else { current.add(0, id); true }
        writeList(context, KEY_GIPHY_FAVORITES, current.take(50))
        return added
    }

    private fun readList(context: Context, key: String, fallback: List<String> = emptyList()): MutableList<String> {
        val raw = prefs(context).getString(key, null) ?: return fallback.toMutableList()
        return raw.split(SEPARATOR).filter { it.isNotBlank() }.distinct().toMutableList()
    }

    private fun writeList(context: Context, key: String, values: List<String>) {
        prefs(context).edit().putString(key, values.distinct().joinToString(SEPARATOR)).apply()
    }

    fun favorites(context: Context): List<String> = readList(
        context,
        KEY_FAVORITES,
        listOf("♡", "♤", "◇", "♧", "☆", "¦", "~", "<", ">")
    )

    fun toggleFavorite(context: Context, symbol: String) {
        val current = readList(context, KEY_FAVORITES, listOf("♡", "♤", "◇", "♧", "☆", "¦", "~", "<", ">"))
        if (symbol in current) current.remove(symbol) else current.add(0, symbol)
        writeList(context, KEY_FAVORITES, current)
    }

    fun addRecent(context: Context, symbol: String) {
        val current = readList(context, KEY_RECENTS)
        current.remove(symbol)
        current.add(0, symbol)
        writeList(context, KEY_RECENTS, current.take(40))
    }

    fun recents(context: Context): List<String> = readList(context, KEY_RECENTS)

    fun emojiFavorites(context: Context): List<String> = readList(context, KEY_EMOJI_FAVORITES)

    fun toggleEmojiFavorite(context: Context, emoji: String) {
        val current = readList(context, KEY_EMOJI_FAVORITES)
        if (emoji in current) current.remove(emoji) else current.add(0, emoji)
        writeList(context, KEY_EMOJI_FAVORITES, current)
    }

    fun addEmojiRecent(context: Context, emoji: String) {
        val current = readList(context, KEY_EMOJI_RECENTS)
        current.remove(emoji)
        current.add(0, emoji)
        writeList(context, KEY_EMOJI_RECENTS, current.take(40))
    }

    fun emojiRecents(context: Context): List<String> = readList(context, KEY_EMOJI_RECENTS)

    /** Clipboard history is local-only, bounded, and stored separately from symbol/emoji recents. */
    fun clipboardHistory(context: Context): List<String> =
        clipboardEntries(context).map { it.text }

    fun clipboardHistoryEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CLIPBOARD_ENABLED, true)

    /** Turning the history off also erases what was stored. */
    fun setClipboardHistoryEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_CLIPBOARD_ENABLED, value).apply()
        if (!value) eraseClipboardHistory(context)
    }

    fun clipboardExpiry(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CLIPBOARD_EXPIRY, false)

    fun setClipboardExpiry(context: Context, value: Boolean) {
        // Entries saved by older versions have no time; their 24 hours start now.
        if (value) writeClipboardEntries(context, clipboardEntries(context))
        prefs(context).edit().putBoolean(KEY_CLIPBOARD_EXPIRY, value).apply()
    }

    /** Keeps the last-seen signature, so the item just erased is not captured again. */
    @Synchronized
    fun eraseClipboardHistory(context: Context) {
        prefs(context).edit().putString(KEY_CLIPBOARD_HISTORY, "[]").apply()
    }

    private data class ClipEntry(val text: String, val savedAt: Long)

    @Synchronized
    private fun clipboardEntries(context: Context): List<ClipEntry> = runCatching {
        val raw = prefs(context).getString(KEY_CLIPBOARD_HISTORY, "[]") ?: "[]"
        val array = JSONArray(raw)
        val now = System.currentTimeMillis()
        val all = buildList {
            for (index in 0 until array.length()) {
                // Up to 0.3.13 an entry was a plain string.
                val item = array.opt(index)
                val entry = if (item is JSONObject) {
                    ClipEntry(item.optString("text"), item.optLong("savedAt", now))
                } else {
                    ClipEntry(array.optString(index), now)
                }
                if (entry.text.isNotBlank()) add(entry)
            }
        }.distinctBy { it.text }.take(30)
        if (!clipboardExpiry(context)) return@runCatching all
        val fresh = all.filter { now - it.savedAt < CLIPBOARD_LIFETIME_MS }
        if (fresh.size != all.size) writeClipboardEntries(context, fresh)
        fresh
    }.getOrDefault(emptyList())

    private fun writeClipboardEntries(context: Context, entries: List<ClipEntry>) {
        val array = JSONArray()
        entries.forEach { array.put(JSONObject().put("text", it.text).put("savedAt", it.savedAt)) }
        prefs(context).edit().putString(KEY_CLIPBOARD_HISTORY, array.toString()).apply()
    }

    fun isClipboardHistoryInitialized(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CLIPBOARD_HISTORY_INITIALIZED, false)

    fun markClipboardHistoryInitialized(context: Context) {
        prefs(context).edit()
            .putString(KEY_CLIPBOARD_LAST_SIGNATURE, clipboardSignature(emptyList()))
            .putBoolean(KEY_CLIPBOARD_HISTORY_INITIALIZED, true)
            .apply()
    }

    private fun clipboardSignature(entries: List<String>): String {
        val bytes = JSONArray(entries).toString().toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun shouldRecordClipboardEntries(context: Context, entries: List<String>): Boolean {
        if (entries.isEmpty()) return false
        return prefs(context).getString(KEY_CLIPBOARD_LAST_SIGNATURE, null) != clipboardSignature(entries)
    }

    @Synchronized
    fun addClipboardEntries(context: Context, entries: List<String>) {
        val current = clipboardEntries(context).toMutableList()
        val now = System.currentTimeMillis()
        entries.asReversed().forEach { raw ->
            val value = raw.take(5_000)
            if (value.isNotBlank()) {
                current.removeAll { it.text == value }
                current.add(0, ClipEntry(value, now))
            }
        }
        writeClipboardEntries(context, current.take(30))
        prefs(context).edit()
            .putString(KEY_CLIPBOARD_LAST_SIGNATURE, clipboardSignature(entries))
            .putBoolean(KEY_CLIPBOARD_HISTORY_INITIALIZED, true)
            .apply()
    }

    @Synchronized
    fun clearClipboardHistory(context: Context, currentClipboard: List<String>) {
        prefs(context).edit()
            .putString(KEY_CLIPBOARD_HISTORY, "[]")
            // Prevent the current system clipboard item from immediately reappearing after a clear.
            .putString(KEY_CLIPBOARD_LAST_SIGNATURE, clipboardSignature(currentClipboard))
            .putBoolean(KEY_CLIPBOARD_HISTORY_INITIALIZED, true)
            .apply()
    }

    /** 0 = default appearance; 1..5 = Fitzpatrick skin-tone modifiers. */
    fun emojiSkinTone(context: Context): Int =
        prefs(context).getInt(KEY_EMOJI_SKIN_TONE, 0).coerceIn(0, 5)

    fun setEmojiSkinTone(context: Context, value: Int) =
        prefs(context).edit().putInt(KEY_EMOJI_SKIN_TONE, value.coerceIn(0, 5)).apply()

    fun customCorrections(context: Context): Map<String, String> {
        cachedCustomCorrections?.let { return it }
        return synchronized(this) {
            cachedCustomCorrections?.let { return@synchronized it }
            val raw = prefs(context).getString(KEY_CUSTOM_CORRECTIONS, "") ?: ""
            val parsed = raw.split(SEPARATOR).mapNotNull { item ->
                val parts = item.split(PAIR_SEPARATOR, limit = 2)
                if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                    parts[0] to parts[1]
                } else null
            }.toMap()
            cachedCustomCorrections = parsed
            parsed
        }
    }

    private fun saveCustomCorrections(context: Context, corrections: Map<String, String>) {
        val encoded = corrections.entries.joinToString(SEPARATOR) { "${it.key}$PAIR_SEPARATOR${it.value}" }
        prefs(context).edit().putString(KEY_CUSTOM_CORRECTIONS, encoded).apply()
        cachedCustomCorrections = corrections.toMap()
    }

    @Synchronized
    fun addCustomCorrection(context: Context, wrong: String, correct: String) {
        val key = wrong.trim().lowercase(Locale.ROOT)
        val value = correct.trim()
        if (key.isBlank() || value.isBlank() || key == value.lowercase(Locale.ROOT)) return
        val corrections = customCorrections(context).toMutableMap()
        corrections[key] = value
        saveCustomCorrections(context, corrections)
    }

    /** Merge imported pairs. Existing entries can be explicitly preserved or overwritten. */
    @Synchronized
    fun mergeCustomCorrections(
        context: Context,
        imported: Map<String, String>,
        overwriteExisting: Boolean = true
    ): DictionaryMergeResult {
        val corrections = customCorrections(context).toMutableMap()
        var added = 0
        var updated = 0
        var skipped = 0

        imported.forEach { (rawKey, rawValue) ->
            val key = rawKey.trim().lowercase(Locale.ROOT)
            val value = rawValue.trim()
            if (key.isBlank() || value.isBlank() || key == value.lowercase(Locale.ROOT)) return@forEach
            if (corrections.containsKey(key)) {
                if (overwriteExisting) {
                    if (corrections[key] != value) updated++
                    corrections[key] = value
                } else {
                    skipped++
                }
            } else {
                corrections[key] = value
                added++
            }
        }

        require(corrections.size <= 10_000) { "Слишком много пользовательских исправлений (максимум 10 000)." }
        saveCustomCorrections(context, corrections)
        return DictionaryMergeResult(added, updated, skipped)
    }

    @Synchronized
    fun clearCustomCorrections(context: Context) {
        prefs(context).edit().remove(KEY_CUSTOM_CORRECTIONS).apply()
        cachedCustomCorrections = emptyMap()
    }
}

internal data class DictionaryMergeResult(val added: Int, val updated: Int, val skipped: Int)

internal data class Palette(
    val background: Int,
    val key: Int,
    val specialKey: Int,
    val text: Int,
    val muted: Int,
    val accent: Int,
    val panel: Int
)

internal object Palettes {
    fun get(
        name: String,
        accentOverride: Int? = null,
        backgroundOverride: Int? = null,
        keyOverride: Int? = null,
        textOverride: Int? = null
    ): Palette {
        val base = when (name) {
            "graphite" -> Palette(
                Color.rgb(27, 29, 33), Color.rgb(48, 51, 57), Color.rgb(64, 68, 76),
                Color.rgb(239, 241, 245), Color.rgb(167, 174, 185), Color.rgb(161, 174, 196), Color.rgb(36, 39, 45)
            )
            "light" -> Palette(
                Color.rgb(238, 239, 243), Color.WHITE, Color.rgb(220, 223, 231),
                Color.rgb(35, 38, 46), Color.rgb(102, 108, 120), Color.rgb(100, 87, 220), Color.rgb(229, 231, 237)
            )
            "neon" -> Palette(
                Color.rgb(13, 16, 23), Color.rgb(28, 34, 45), Color.rgb(39, 48, 65),
                Color.rgb(235, 244, 255), Color.rgb(142, 159, 181), Color.rgb(108, 232, 218), Color.rgb(19, 25, 36)
            )
            else -> Palette(
                Color.rgb(20, 21, 27), Color.rgb(39, 41, 50), Color.rgb(54, 57, 68),
                Color.rgb(242, 242, 248), Color.rgb(157, 160, 176), Color.rgb(157, 139, 255), Color.rgb(27, 29, 37)
            )
        }
        return base.copy(
            background = backgroundOverride ?: base.background,
            key = keyOverride ?: base.key,
            specialKey = keyOverride ?: base.specialKey,
            text = textOverride ?: base.text,
            accent = accentOverride ?: base.accent
        )
    }
}
