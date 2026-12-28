package dev.glyphboard

import android.content.ClipboardManager
import android.content.ClipDescription
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.util.concurrent.Executors

class KeyboardService : InputMethodService(), KeyboardView.Listener {
    private companion object {
        const val DELETE_LOOKBEHIND = 128
        // ClipDescription.EXTRA_IS_SENSITIVE; the constant itself only exists from API 33.
        const val EXTRA_SENSITIVE_CLIP = "android.content.extra.IS_SENSITIVE"
    }

    private var keyboardView: KeyboardView? = null
    private val typedWord = StringBuilder()
    private var autoCorrectionAllowedForField = false
    private var clipboardHistoryAllowedForField = false
    private val clipboardManager by lazy { getSystemService(CLIPBOARD_SERVICE) as ClipboardManager }
    private var clipboardListenerRegistered = false
    private val gifExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var gifRequestSerial = 0
    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        captureClipboardHistory()
    }

    override fun onCreateInputView(): View {
        keyboardView = KeyboardView(this, this)
        return keyboardView!!
    }

    private fun updateCurrentWordSuggestion() {
        val word = typedWord.toString()
        val correction = if (autoCorrectionAllowedForField && word.length >= 2) {
            LocalDictionary.correction(this, word)
        } else null
        keyboardView?.updateSuggestions(word, correction)
    }

    private fun readClipboardTextItems(): List<String> = runCatching {
        val clip = clipboardManager.primaryClip ?: return@runCatching emptyList<String>()
        // Password managers mark secrets as sensitive; those are never stored.
        if (clip.description.extras?.getBoolean(EXTRA_SENSITIVE_CLIP) == true) {
            return@runCatching emptyList<String>()
        }
        (0 until clip.itemCount)
            .mapNotNull { index -> clip.getItemAt(index).text?.toString()?.takeIf { it.isNotBlank() } }
            .distinct()
            .take(20)
    }.getOrDefault(emptyList())

    private fun captureClipboardHistory() {
        if (!clipboardHistoryAllowedForField || !GlyphPrefs.clipboardHistoryEnabled(this)) return
        val entries = readClipboardTextItems()
        if (entries.isNotEmpty()) {
            if (GlyphPrefs.shouldRecordClipboardEntries(this, entries)) {
                GlyphPrefs.addClipboardEntries(this, entries)
            }
        } else {
            GlyphPrefs.markClipboardHistoryInitialized(this)
        }
        keyboardView?.setClipboardItems(GlyphPrefs.clipboardHistory(this))
    }

    private fun registerClipboardListener() {
        if (clipboardListenerRegistered) return
        clipboardListenerRegistered = runCatching {
            clipboardManager.addPrimaryClipChangedListener(clipboardListener)
            true
        }.getOrDefault(false)
    }

    private fun unregisterClipboardListener() {
        if (!clipboardListenerRegistered) return
        runCatching { clipboardManager.removePrimaryClipChangedListener(clipboardListener) }
        clipboardListenerRegistered = false
    }

    override fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        super.onStartInput(info, restarting)
        typedWord.setLength(0)
        autoCorrectionAllowedForField = isSafeTextField(info)
        clipboardHistoryAllowedForField = isClipboardHistoryAllowed(info)
        keyboardView?.updateSuggestions("", null)
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (clipboardHistoryAllowedForField && GlyphPrefs.clipboardHistoryEnabled(this)) {
            registerClipboardListener()
            // Read once when the keyboard opens to catch a copy made while the IME was hidden.
            // A stored signature prevents a just-cleared clipboard entry from being re-added.
            captureClipboardHistory()
            keyboardView?.setClipboardItems(GlyphPrefs.clipboardHistory(this))
        } else {
            unregisterClipboardListener()
            keyboardView?.setClipboardItems(emptyList())
        }
        keyboardView?.prepareForInputView()
        updateCurrentWordSuggestion()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        unregisterClipboardListener()
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        unregisterClipboardListener()
        gifRequestSerial++
        gifExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onCommit(text: String) {
        if (keyboardView?.isGifMode() == true) {
            keyboardView?.appendGifQuery(text)
            return
        }
        val connection = currentInputConnection ?: return
        if (text.isEmpty()) return

        if (text.length == 1 && text[0].isLetter()) {
            connection.commitText(text, 1)
            if (typedWord.length < 48) typedWord.append(text)
            updateCurrentWordSuggestion()
            return
        }

        if (text.length == 1 && (text[0] == '\'' || text[0] == '’' || text[0] == '-')) {
            connection.commitText(text, 1)
            if (typedWord.length < 48) typedWord.append(text)
            updateCurrentWordSuggestion()
            return
        }

        if (isWordBoundary(text)) {
            commitBoundary(connection, text)
            return
        }

        connection.commitText(text, 1)
        typedWord.setLength(0)
        updateCurrentWordSuggestion()
    }

    private fun commitBoundary(connection: InputConnection, boundary: String) {
        // Normal typing must not make a synchronous editor round trip on every space.
        if (!autoCorrectionAllowedForField || !GlyphPrefs.autoCorrect(this) || typedWord.length < 2) {
            connection.commitText(boundary, 1)
            typedWord.setLength(0)
            updateCurrentWordSuggestion()
            return
        }
        val original = typedWord.toString()
        // Verify that the exact word we tracked is still immediately before the cursor.
        // If the user moved the cursor or edited text elsewhere, skip correction safely.
        val cursorWordMatches = original.isNotEmpty() &&
            connection.getTextBeforeCursor(original.length, 0)?.toString() == original
        val corrected = if (
            cursorWordMatches && GlyphPrefs.autoCorrect(this) && autoCorrectionAllowedForField && original.length >= 2
        ) {
            LocalDictionary.correction(this, original)
        } else null

        if (corrected != null) {
            connection.beginBatchEdit()
            try {
                connection.deleteSurroundingTextInCodePoints(original.codePointCount(0, original.length), 0)
                connection.commitText(corrected + boundary, 1)
            } finally {
                connection.endBatchEdit()
            }
        } else {
            connection.commitText(boundary, 1)
        }
        typedWord.setLength(0)
        updateCurrentWordSuggestion()
    }

    private fun isWordBoundary(text: String): Boolean =
        text == " " || text == "\n" || (text.length == 1 && !text[0].isLetterOrDigit())

    private fun isClipboardHistoryAllowed(info: EditorInfo?): Boolean {
        if (info == null) return false
        if ((info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) return false
        val inputClass = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        if (inputClass == InputType.TYPE_CLASS_TEXT) {
            return variation !in setOf(
                InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            )
        }
        if (inputClass == InputType.TYPE_CLASS_NUMBER) {
            return variation != InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        return true
    }

    private fun isSafeTextField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputType = info.inputType
        if ((inputType and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false
        if ((inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0) return false
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return variation !in setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_URI
        )
    }

    override fun onDelete(isRepeat: Boolean) {
        if (keyboardView?.isGifMode() == true) {
            keyboardView?.deleteGifQuery()
            return
        }
        val connection = currentInputConnection ?: return
        val selectedText = if (!isRepeat) {
            runCatching { connection.getSelectedText(0)?.toString() }.getOrNull()
        } else null
        if (!selectedText.isNullOrEmpty()) {
            // commitText replaces the active selection; an empty replacement deletes it.
            connection.commitText("", 1)
            typedWord.setLength(0)
            updateCurrentWordSuggestion()
            return
        }
        val before = connection.getTextBeforeCursor(DELETE_LOOKBEHIND, 0)
        if (before.isNullOrEmpty()) {
            // The editor does not expose its text: keep the previous single code point delete.
            connection.deleteSurroundingTextInCodePoints(1, 0)
        } else {
            connection.deleteSurroundingText(lastGraphemeLength(before), 0)
        }
        typedWord.setLength(typedWord.length - lastGraphemeLength(typedWord))
        updateCurrentWordSuggestion()
    }

    override fun onEnter() {
        if (keyboardView?.isGifMode() == true) {
            keyboardView?.submitGifSearch()
            return
        }
        val connection = currentInputConnection
        if (connection != null && typedWord.isNotEmpty() && GlyphPrefs.autoCorrect(this) && autoCorrectionAllowedForField) {
            val original = typedWord.toString()
            val cursorWordMatches = connection.getTextBeforeCursor(original.length, 0)?.toString() == original
            val corrected = if (cursorWordMatches) LocalDictionary.correction(this, original) else null
            if (corrected != null) {
                connection.beginBatchEdit()
                try {
                    connection.deleteSurroundingTextInCodePoints(original.codePointCount(0, original.length), 0)
                    connection.commitText(corrected, 1)
                } finally {
                    connection.endBatchEdit()
                }
            }
        }
        typedWord.setLength(0)
        updateCurrentWordSuggestion()

        val info = currentInputEditorInfo
        val options = info?.imeOptions ?: EditorInfo.IME_ACTION_NONE
        val action = options and EditorInfo.IME_MASK_ACTION
        val noEnterAction = (options and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val multiline = info != null &&
            (info.inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT &&
            (info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
        // Multiline editors need a newline, not an IME action that may hide the keyboard.
        if (noEnterAction || multiline || action == EditorInfo.IME_ACTION_NONE ||
            action == EditorInfo.IME_ACTION_UNSPECIFIED) {
            connection?.commitText("\n", 1)
            return
        }
        if (action in setOf(EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_SEARCH,
                EditorInfo.IME_ACTION_SEND, EditorInfo.IME_ACTION_NEXT,
                EditorInfo.IME_ACTION_DONE, EditorInfo.IME_ACTION_PREVIOUS)) {
            if (connection?.performEditorAction(action) == true) return
        }
        connection?.commitText("\n", 1)
    }

    override fun onSymbolSelected(symbol: String) {
        currentInputConnection?.commitText(symbol, 1)
        typedWord.setLength(0)
        updateCurrentWordSuggestion()
        GlyphPrefs.addRecent(this, symbol)
        keyboardView?.refreshSymbols("Недавние")
    }

    override fun onToggleFavorite(symbol: String) {
        GlyphPrefs.toggleFavorite(this, symbol)
        keyboardView?.refreshSymbols("★")
    }

    override fun onEmojiSelected(emoji: String) {
        currentInputConnection?.commitText(emoji, 1)
        typedWord.setLength(0)
        updateCurrentWordSuggestion()
        GlyphPrefs.addEmojiRecent(this, emoji)
        keyboardView?.refreshSymbols(EmojiCatalog.RECENTS)
    }

    override fun onToggleEmojiFavorite(emoji: String) {
        GlyphPrefs.toggleEmojiFavorite(this, emoji)
        keyboardView?.refreshSymbols(EmojiCatalog.FAVORITES)
    }

    override fun onApplySuggestion(correctedWord: String) {
        val connection = currentInputConnection ?: return
        val original = typedWord.toString()
        if (original.isBlank() || correctedWord.isBlank()) return
        val cursorWordMatches = connection.getTextBeforeCursor(original.length, 0)?.toString() == original
        if (!cursorWordMatches) {
            typedWord.setLength(0)
            updateCurrentWordSuggestion()
            return
        }
        connection.beginBatchEdit()
        try {
            connection.deleteSurroundingTextInCodePoints(original.codePointCount(0, original.length), 0)
            connection.commitText(correctedWord, 1)
        } finally {
            connection.endBatchEdit()
        }
        typedWord.setLength(0)
        typedWord.append(correctedWord)
        updateCurrentWordSuggestion()
    }

    override fun onOpenClipboard() {
        val history = if (clipboardHistoryAllowedForField) GlyphPrefs.clipboardHistory(this) else emptyList()
        keyboardView?.setClipboardItems(history)
    }

    override fun onClearClipboardHistory() {
        GlyphPrefs.clearClipboardHistory(this, readClipboardTextItems())
        keyboardView?.setClipboardItems(emptyList())
    }

    override fun onClipboardSelected(text: String) {
        if (text.isEmpty()) return
        currentInputConnection?.commitText(text, 1)
        typedWord.setLength(0)
        updateCurrentWordSuggestion()
    }

    override fun onOpenGifs() {
        loadGifItems { apiKey, rating -> GiphyClient.trending(apiKey, rating) }
    }

    override fun onGifSearchRequested(query: String) {
        loadGifItems { apiKey, rating -> GiphyClient.search(apiKey, rating, query, GlyphPrefs.language(this)) }
    }

    override fun onGifLoadCollection(collection: String) {
        when (collection) {
            "recent" -> {
                val ids = GlyphPrefs.giphyRecents(this)
                if (ids.isEmpty()) {
                    gifRequestSerial++
                    keyboardView?.setGifResults(emptyList(), false, "Недавних GIF пока нет")
                } else loadGifItems { apiKey, rating -> GiphyClient.byIds(apiKey, rating, ids) }
            }
            "favorites" -> {
                val ids = GlyphPrefs.giphyFavorites(this)
                if (ids.isEmpty()) {
                    gifRequestSerial++
                    keyboardView?.setGifResults(emptyList(), false, "Избранных GIF пока нет")
                } else loadGifItems { apiKey, rating -> GiphyClient.byIds(apiKey, rating, ids) }
            }
            else -> loadGifItems { apiKey, rating -> GiphyClient.trending(apiKey, rating) }
        }
    }

    private fun loadGifItems(request: (String, String) -> List<GifItem>) {
        val serial = ++gifRequestSerial
        val apiKey = GlyphPrefs.giphyApiKey(this)
        if (apiKey.isBlank()) {
            keyboardView?.setGifResults(emptyList(), false, "Добавь GIPHY API-ключ в настройках ⚙")
            return
        }
        keyboardView?.setGifLoading(true)
        gifExecutor.execute {
            val result = runCatching { request(apiKey, GlyphPrefs.giphyRating(this)) }
            mainHandler.post {
                if (serial != gifRequestSerial || keyboardView?.isGifMode() != true) return@post
                result.onSuccess { items ->
                    keyboardView?.setGifResults(items, false, if (items.isEmpty()) "Ничего не найдено" else null)
                }.onFailure { error ->
                    keyboardView?.setGifResults(emptyList(), false, error.message ?: "Не удалось загрузить GIF")
                }
            }
        }
    }

    override fun onGifSelected(item: GifItem) {
        GlyphPrefs.addGiphyRecent(this, item.id)
        // Capture the editor connection now; never send a delayed GIF into a different app.
        val connection = currentInputConnection ?: return
        val acceptsGif = currentInputEditorInfo?.contentMimeTypes?.any {
            ClipDescription.compareMimeTypes(it, "image/gif")
        } == true
        if (!acceptsGif) {
            connection.commitText(item.pageUrl, 1)
            typedWord.setLength(0)
            updateCurrentWordSuggestion()
            Toast.makeText(this, "Приложение не принимает GIF напрямую — вставлена ссылка GIPHY", Toast.LENGTH_LONG).show()
            return
        }

        keyboardView?.setGifLoading(true, "Подготавливаю GIF…")
        gifExecutor.execute {
            val bytes = runCatching { GiphyClient.downloadForImmediateTransfer(item.transferUrl) }
            mainHandler.post {
                bytes.onSuccess { payload ->
                    val uri = GifTransferStore.issue(this, payload)
                    val description = ClipDescription(item.title.ifBlank { "GIF" }, arrayOf("image/gif"))
                    val content = InputContentInfo(uri, description, null)
                    val accepted = runCatching {
                        connection.commitContent(
                            content,
                            InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
                            null
                        )
                    }.getOrDefault(false)
                    if (!accepted) {
                        GifTransferStore.discard(uri)
                        connection.commitText(item.pageUrl, 1)
                        Toast.makeText(this, "Не удалось вставить GIF — добавлена ссылка", Toast.LENGTH_LONG).show()
                    }
                    typedWord.setLength(0)
                    updateCurrentWordSuggestion()
                    keyboardView?.setGifLoading(false)
                }.onFailure { error ->
                    keyboardView?.setGifLoading(false)
                    Toast.makeText(this, error.message ?: "Не удалось подготовить GIF", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onSearchGifCreator(item: GifItem) {
        val username = item.creatorUsername
        if (username.isNullOrBlank()) {
            Toast.makeText(this, "Автор не указан в данных GIPHY", Toast.LENGTH_SHORT).show()
            return
        }
        val creatorLabel = item.creatorDisplayName?.let { "$it (@$username)" } ?: "@$username"
        Toast.makeText(this, "GIF от $creatorLabel · ищу ещё", Toast.LENGTH_SHORT).show()
        keyboardView?.searchGifCreator(username)
    }

    override fun onToggleGifFavorite(item: GifItem) {
        val added = GlyphPrefs.toggleGiphyFavorite(this, item.id)
        Toast.makeText(this, if (added) "Добавлено в избранное" else "Удалено из избранного", Toast.LENGTH_SHORT).show()
    }

    override fun onOpenSettings() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
    }
}
