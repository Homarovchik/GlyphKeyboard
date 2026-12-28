package dev.glyphboard

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.widget.EditText
import android.widget.GridLayout
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

internal class KeyboardView(
    context: Context,
    private val listener: Listener
) : LinearLayout(context) {

    interface Listener {
        fun onCommit(text: String)
        fun onDelete(isRepeat: Boolean)
        fun onEnter()
        fun onSymbolSelected(symbol: String)
        fun onToggleFavorite(symbol: String)
        fun onEmojiSelected(emoji: String)
        fun onToggleEmojiFavorite(emoji: String)
        fun onApplySuggestion(correctedWord: String)
        fun onOpenClipboard()
        fun onClipboardSelected(text: String)
        fun onClearClipboardHistory()
        fun onOpenGifs()
        fun onGifSearchRequested(query: String)
        fun onGifLoadCollection(collection: String)
        fun onGifSelected(item: GifItem)
        fun onSearchGifCreator(item: GifItem)
        fun onToggleGifFavorite(item: GifItem)
        fun onOpenSettings()
    }

    private enum class Mode { LETTERS, NUMBERS, SYMBOLS, EMOJI, CLIPBOARD, GIF }

    private data class KeySpec(
        val label: String,
        val weight: Float = 1f,
        val special: Boolean = false,
        val action: () -> Unit,
        val longAction: (() -> Unit)? = null,
        val letter: String? = null,
        val isShiftKey: Boolean = false,
        val repeatableDelete: Boolean = false,
        val isSpace: Boolean = false
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val letterKeyViews = mutableListOf<Pair<TextView, String>>()
    private var shiftKeyView: TextView? = null
    private var shiftTapPending = false
    private val pendingPress = PendingPress()
    private var hapticsEnabled = GlyphPrefs.haptics(context)
    private var soundEnabled = GlyphPrefs.sound(context)
    private var languageSwitchMode = GlyphPrefs.languageSwitchMode(context)
    private var backgroundImageEnabled = GlyphPrefs.backgroundImageEnabled(context)
    private var cachedBackgroundBitmap: Bitmap? = null
    private var cachedBackgroundStamp = Long.MIN_VALUE

    private val shiftTapRunnable = Runnable {
        // A single tap is one-shot Shift. Caps Lock changes only on a double tap.
        shiftTapPending = false
    }

    private var mode = Mode.LETTERS
    private var language = GlyphPrefs.language(context)
    private var shifted = false
    private var capsLocked = false
    private var selectedCategory = "★"
    private var selectedEmojiCategory = EmojiCatalog.RECENTS
    private var palette = currentPalette()
    private var digitRowView: View? = null
    private var suggestionRowView: TextView? = null
    private var toolbarView: View? = null
    private var currentCorrection: String? = null
    private var symbolScrollView: ScrollView? = null
    private var emojiScrollView: ScrollView? = null
    private var clipboardItems: List<String> = emptyList()
    private var gifQuery = ""
    private var gifItems: List<GifItem> = emptyList()
    private var gifLoading = false
    private var gifMessage: String? = null
    private var gifCollection = "popular"
    private var gifSearchActive = false
    private var gifQueryView: EditText? = null

    init {
        orientation = VERTICAL
        isMotionEventSplittingEnabled = true
        setPadding(dp(5), dp(5), dp(5), dp(13))
        applyKeyboardBackground()
        installNavigationBarInsets()
        render()
    }

    /** Reset transient navigation state whenever Android shows the input view again. */
    fun prepareForInputView() {
        // A key still held from the previous field must not be typed into this one.
        pendingPress.clear()
        currentCorrection = null
        mode = Mode.LETTERS
        gifSearchActive = false
        shifted = false
        capsLocked = false
        mainHandler.removeCallbacks(shiftTapRunnable)
        shiftTapPending = false
        refresh()
    }

    fun refresh() {
        palette = currentPalette()
        hapticsEnabled = GlyphPrefs.haptics(context)
        soundEnabled = GlyphPrefs.sound(context)
        languageSwitchMode = GlyphPrefs.languageSwitchMode(context)
        backgroundImageEnabled = GlyphPrefs.backgroundImageEnabled(context)
        applyKeyboardBackground()
        render()
    }

    /** Refresh dynamic catalog data without losing the user's current scroll position. */
    fun refreshSymbols(changedCategory: String) {
        when {
            mode == Mode.SYMBOLS && selectedCategory == changedCategory -> {
                val position = symbolScrollView?.scrollY ?: 0
                render()
                symbolScrollView?.post { symbolScrollView?.scrollTo(0, position) }
            }
            mode == Mode.EMOJI && selectedEmojiCategory == changedCategory -> {
                val position = emojiScrollView?.scrollY ?: 0
                render()
                emojiScrollView?.post { emojiScrollView?.scrollTo(0, position) }
            }
        }
    }

    /** Update the single local correction candidate without rebuilding the key rows. */
    fun updateSuggestions(word: String, correction: String?) {
        currentCorrection = correction?.takeIf { word.isNotBlank() && it != word }
        updateSuggestionRow()
    }

    fun setClipboardItems(items: List<String>) {
        clipboardItems = items.take(30)
        if (mode == Mode.CLIPBOARD) render()
    }

    fun isGifMode(): Boolean = mode == Mode.GIF

    fun appendGifQuery(value: String) {
        if (mode != Mode.GIF || !gifSearchActive || value.isEmpty()) return
        gifQuery = (gifQuery + value).take(50)
        gifCollection = "search"
        updateGifQueryView()
    }

    fun deleteGifQuery() {
        if (mode != Mode.GIF || !gifSearchActive || gifQuery.isEmpty()) return
        gifQuery = gifQuery.dropLast(lastGraphemeLength(gifQuery))
        gifCollection = "search"
        updateGifQueryView()
    }

    fun submitGifSearch() {
        if (mode != Mode.GIF) return
        val query = gifQuery.trim()
        if (query.isNotBlank()) {
            gifCollection = "search"
            // Return to browse mode once the search is submitted. The user can tap
            // the field again at any time to refine the query.
            gifSearchActive = false
            render()
            listener.onGifSearchRequested(query)
        }
    }

    fun searchGifCreator(username: String) {
        if (mode != Mode.GIF || username.isBlank()) return
        gifQuery = "@${username.removePrefix("@").take(40)}"
        gifCollection = "search"
        gifSearchActive = false
        render()
        listener.onGifSearchRequested(gifQuery)
    }

    fun setGifResults(items: List<GifItem>, loading: Boolean = false, message: String? = null) {
        gifItems = items
        gifLoading = loading
        gifMessage = message
        if (mode == Mode.GIF) render()
    }

    fun setGifLoading(loading: Boolean, message: String? = null) {
        gifLoading = loading
        gifMessage = message
        if (mode == Mode.GIF) render()
    }

    private fun updateGifQueryView() {
        gifQueryView?.apply {
            val current = gifQuery
            if (text.toString() != current) setText(current)
            setSelection(text.length)
            setTextColor(if (current.isBlank()) palette.muted else palette.text)
        }
    }

    private fun updateSuggestionRow() {
        val row = suggestionRowView ?: return
        val correction = currentCorrection
        val show = mode == Mode.LETTERS && !correction.isNullOrBlank()
        row.visibility = if (show) View.VISIBLE else View.GONE
        toolbarView?.visibility = if (show) View.INVISIBLE else View.VISIBLE
        if (show) row.text = "Исправить на «$correction»"
    }


    fun toggleLanguage() {
        mainHandler.removeCallbacks(shiftTapRunnable)
        shiftTapPending = false
        language = if (language == "ru") "en" else "ru"
        GlyphPrefs.setLanguage(context, language)
        shifted = false
        capsLocked = false
        render()
    }

    private fun applyKeyboardBackground() {
        if (backgroundImageEnabled) {
            val file = GlyphPrefs.backgroundImageFile(context)
            if (file.exists()) {
                val stamp = file.lastModified() xor file.length() xor GlyphPrefs.backgroundImageRevision(context).toLong()
                if (cachedBackgroundBitmap == null || cachedBackgroundStamp != stamp) {
                    cachedBackgroundBitmap = BitmapFactory.decodeFile(file.absolutePath)
                    cachedBackgroundStamp = stamp
                }
                val imageBitmap = cachedBackgroundBitmap
                if (imageBitmap != null) {
                    background = CenterCropDrawable(imageBitmap, GlyphPrefs.backgroundImageDimPercent(context))
                    return
                }
            }
        }
        setBackgroundColor(palette.background)
    }

    /**
     * Keep the IME window the same height as the regular letter keyboard.
     * Weighted ScrollViews can otherwise consume all height offered by InputMethodService,
     * making symbol/emoji pages expand toward the full screen. The content height below
     * mirrors addLetterLayout(): header + digit row + four regular key rows, plus insets.
     * Scrollable pages then use only the remaining space inside this fixed keyboard frame.
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Only these pages contain a weighted ScrollView. Other layouts keep their natural height.
        if (mode == Mode.GIF) {
            // Browsing keeps the IME at regular keyboard height. The full letter layout
            // appears only after the user focuses the GIF search field.
            // GIF browsing gets a little more vertical room for the preview grid and tabs.
            val browseHeightDp = 34 + 38 + 4 * (GlyphPrefs.keyHeight(context) + 4) + 30
            val searchHeightDp = 34 + 36 + 15 + 72 + 4 * 41
            val desiredHeight = dp(if (gifSearchActive) searchHeightDp else browseHeightDp) + paddingTop + paddingBottom
            val parentMode = View.MeasureSpec.getMode(heightMeasureSpec)
            val availableHeight = View.MeasureSpec.getSize(heightMeasureSpec)
            val targetHeight = if (parentMode == View.MeasureSpec.UNSPECIFIED) desiredHeight else minOf(desiredHeight, availableHeight)
            super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(targetHeight, View.MeasureSpec.EXACTLY))
            return
        }
        if (mode != Mode.EMOJI && mode != Mode.SYMBOLS && mode != Mode.CLIPBOARD) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }

        val letterRowsHeightDp = 34 + 38 + 4 * (GlyphPrefs.keyHeight(context) + 4)
        val desiredHeight = dp(letterRowsHeightDp) + paddingTop + paddingBottom
        val parentMode = View.MeasureSpec.getMode(heightMeasureSpec)
        val availableHeight = View.MeasureSpec.getSize(heightMeasureSpec)
        val targetHeight = if (parentMode == View.MeasureSpec.UNSPECIFIED) {
            desiredHeight
        } else {
            minOf(desiredHeight, availableHeight)
        }
        val fixedHeightSpec = View.MeasureSpec.makeMeasureSpec(targetHeight, View.MeasureSpec.EXACTLY)
        super.onMeasure(widthMeasureSpec, fixedHeightSpec)
    }

    private fun render() {
        pendingPress.flush()
        letterKeyViews.clear()
        shiftKeyView = null
        digitRowView = null
        suggestionRowView = null
        toolbarView = null
        symbolScrollView = null
        emojiScrollView = null
        gifQueryView = null
        removeAllViews()
        addHeader()
        when (mode) {
            Mode.LETTERS -> addLetterLayout()
            Mode.NUMBERS -> addNumberLayout()
            Mode.SYMBOLS -> addSymbolLayout()
            Mode.EMOJI -> addEmojiLayout()
            Mode.CLIPBOARD -> addClipboardLayout()
            Mode.GIF -> addGifLayout()
        }
    }

    private fun addHeader() {
        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(4))
        }
        val brand = TextView(context).apply {
            text = "glyphboard"
            textSize = 12f
            letterSpacing = 0.08f
            setTextColor(palette.muted)
            gravity = Gravity.CENTER_VERTICAL
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        header.addView(brand, LayoutParams(0, dp(30), 1f))
        if (languageSwitchMode == "button" || languageSwitchMode == "button_swipe") {
            header.addView(headerButton(language.uppercase()) { toggleLanguage() })
        } else {
            header.addView(TextView(context).apply {
                text = language.uppercase()
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(palette.muted)
                setPadding(dp(8), 0, dp(8), 0)
            })
        }
        when (mode) {
            Mode.CLIPBOARD -> {
                header.addView(headerButton("ABC") {
                    mode = Mode.LETTERS
                    render()
                })
                header.addView(headerButton("↻") { listener.onOpenClipboard() })
                header.addView(headerButton("GIF") { openGifMode() })
            }
            Mode.GIF -> {
                header.addView(headerButton("ABC") {
                    mode = Mode.LETTERS
                    render()
                })
                header.addView(headerButton("😀") {
                    mode = Mode.EMOJI
                    selectedEmojiCategory = EmojiCatalog.RECENTS
                    render()
                })
                header.addView(headerButton("📋") {
                    mode = Mode.CLIPBOARD
                    render()
                    listener.onOpenClipboard()
                })
            }
            Mode.SYMBOLS, Mode.EMOJI -> {
                header.addView(headerButton("ABC") {
                    mode = Mode.LETTERS
                    render()
                })
                header.addView(headerButton("GIF") { openGifMode() })
                header.addView(headerButton("📋") {
                    mode = Mode.CLIPBOARD
                    render()
                    listener.onOpenClipboard()
                })
            }
            else -> {
                header.addView(headerButton("☆") {
                    mode = Mode.SYMBOLS
                    selectedCategory = "★"
                    render()
                })
                header.addView(headerButton("😀") {
                    mode = Mode.EMOJI
                    selectedEmojiCategory = EmojiCatalog.RECENTS
                    render()
                })
                header.addView(headerButton("📋") {
                    mode = Mode.CLIPBOARD
                    render()
                    listener.onOpenClipboard()
                })
                header.addView(headerButton("GIF") { openGifMode() })
            }
        }
        header.addView(headerButton("⚙") { listener.onOpenSettings() })
        // The suggestion covers the toolbar instead of adding a row, so the keyboard never jumps.
        val suggestion = TextView(context).apply {
            textSize = 14f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setTextColor(palette.text)
            background = ripple(palette.panel, dp(8).toFloat())
            setOnClickListener {
                currentCorrection?.let { listener.onApplySuggestion(it) }
                tap()
            }
            visibility = View.GONE
            contentDescription = "Применить предложенное исправление"
        }
        toolbarView = header
        suggestionRowView = suggestion
        val slot = FrameLayout(context)
        slot.addView(header, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        slot.addView(suggestion, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(30)).apply {
            setMargins(dp(2), 0, dp(2), 0)
        })
        addView(slot, LayoutParams(LayoutParams.MATCH_PARENT, dp(34)))
        updateSuggestionRow()
    }

    private fun headerButton(label: String, action: () -> Unit): TextView = TextView(context).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(palette.text)
        background = panelRipple(dp(10).toFloat())
        setPadding(dp(12), 0, dp(12), 0)
        val lp = LayoutParams(LayoutParams.WRAP_CONTENT, dp(28)).apply {
            marginStart = dp(5)
        }
        layoutParams = lp
        setOnClickListener { tap(); action() }
    }

    private fun addLetterLayout() {
        val top = if (language == "ru") "й ц у к е н г ш щ з х".split(" ") else "q w e r t y u i o p".split(" ")
        val middle = if (language == "ru") "ф ы в а п р о л д ж э".split(" ") else "a s d f g h j k l".split(" ")
        val lower = if (language == "ru") "я ч с м и т ь б ю".split(" ") else "z x c v b n m".split(" ")

        digitRowView = addKeyRow("1 2 3 4 5 6 7 8 9 0".split(" ").map { digit ->
            KeySpec(digit, action = { commitKeyboardText(digit) })
        }, heightDp = 34)

        addKeyRow(top.map { char ->
            KeySpec(
                displayChar(char),
                action = { typeLetter(char) },
                longAction = if (language == "ru" && char == "е") {
                    { typeLetter("ё") }
                } else null,
                letter = char
            )
        })
        addKeyRow(middle.map { char ->
            KeySpec(displayChar(char), action = { typeLetter(char) }, letter = char)
        }, inset = 1)

        val third = mutableListOf<KeySpec>()
        third += KeySpec(
            if (shifted || capsLocked) "⇧" else "↑",
            1.35f,
            true,
            { handleShiftTap() },
            isShiftKey = true
        )
        lower.forEach { char ->
            third += KeySpec(
                displayChar(char),
                action = { typeLetter(char) },
                longAction = if (language == "ru" && char == "ь") ({ typeLetter("ъ") }) else null,
                letter = char
            )
        }
        third += KeySpec("⌫", 1.45f, true, { deleteKeyboardText() }, repeatableDelete = true)
        addKeyRow(third)

        addKeyRow(listOf(
            KeySpec("?123", 1.35f, true, { mode = Mode.NUMBERS; render() }),
            KeySpec(",", 0.8f, true, { commitKeyboardText(",") }),
            KeySpec("♡", 0.95f, true, { mode = Mode.SYMBOLS; selectedCategory = "★"; render() }),
            KeySpec("space", 4.2f, false, { commitKeyboardText(" ") }, isSpace = true),
            KeySpec(".", 0.8f, true, { commitKeyboardText(".") }),
            KeySpec("↵", 1.25f, true, { pressEnter() })
        ))
    }

    private fun addNumberLayout() {
        listOf("1 2 3 4 5 6 7 8 9 0", "@ # $ % & - + ( ) /", "* \" ' : ; ! ? _ =").forEachIndexed { index, line ->
            addKeyRow(line.split(" ").map { label ->
                KeySpec(label, action = { commitKeyboardText(label) })
            }, heightDp = GlyphPrefs.keyHeight(context) + if (index < 2) 10 else 9)
        }
        addKeyRow(listOf(
            KeySpec("ABC", 1.35f, true, { mode = Mode.LETTERS; render() }),
            KeySpec("=\\<", 1f, true, { mode = Mode.SYMBOLS; selectedCategory = "Пункт."; render() }),
            KeySpec("♡", 0.9f, true, { mode = Mode.SYMBOLS; selectedCategory = "★"; render() }),
            KeySpec("space", 3.8f, false, { commitKeyboardText(" ") }, isSpace = true),
            KeySpec("⌫", 1f, true, { deleteKeyboardText() }, repeatableDelete = true),
            KeySpec("↵", 1.2f, true, { pressEnter() })
        ), heightDp = GlyphPrefs.keyHeight(context) + 9)
    }

    private fun addSymbolLayout() {
        val categories = SymbolCatalog.categories(context)
        val tabsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val tabs = LinearLayout(context).apply { orientation = HORIZONTAL }
        categories.forEach { category ->
            val selected = category.title == selectedCategory
            val tab = TextView(context).apply {
                text = category.title
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(if (selected) palette.background else palette.text)
                background = if (selected) ripple(palette.accent, dp(11).toFloat()) else panelRipple(dp(11).toFloat())
                setPadding(dp(11), dp(8), dp(11), dp(8))
                setOnClickListener {
                    selectedCategory = category.title
                    render()
                }
            }
            tabs.addView(tab, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(5) })
        }
        tabsScroll.addView(tabs)
        addView(tabsScroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(38)))

        val selected = categories.firstOrNull { it.title == selectedCategory } ?: categories.first()
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        symbolScrollView = scroll
        val grid = GridLayout(context).apply {
            columnCount = 7
            alignmentMode = GridLayout.ALIGN_BOUNDS
            useDefaultMargins = false
            setPadding(dp(1), dp(3), dp(1), dp(3))
        }
        if (selected.values.isEmpty()) {
            val empty = TextView(context).apply {
                text = if (selected.title == "★") "Здесь будут избранные символы.\nЗажми символ в каталоге, чтобы добавить его." else "Пока пусто"
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(palette.muted)
                setPadding(dp(20), dp(18), dp(20), dp(18))
            }
            grid.addView(empty, GridLayout.LayoutParams().apply {
                width = LayoutParams.MATCH_PARENT
                height = LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(0, 7)
            })
        } else {
            selected.values.forEach { symbol ->
                val cell = TextView(context).apply {
                    text = symbol
                    textSize = if (symbol.length > 2) 17f else 23f
                    gravity = Gravity.CENTER
                    setTextColor(palette.text)
                    background = keyRipple(false, dp(GlyphPrefs.roundness(context)).toFloat())
                    setOnClickListener {
                        listener.onSymbolSelected(symbol)
                        tap()
                    }
                    setOnLongClickListener {
                        listener.onToggleFavorite(symbol)
                        true
                    }
                    contentDescription = "Символ $symbol. Долгое нажатие — добавить или убрать из избранного"
                }
                val params = GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f)
                ).apply {
                    width = 0
                    height = dp(44)
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                }
                grid.addView(cell, params)
            }
        }
        scroll.addView(grid, android.widget.FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addKeyRow(listOf(
            KeySpec("ABC", 1.4f, true, { mode = Mode.LETTERS; render() }),
            KeySpec("123", 1f, true, { mode = Mode.NUMBERS; render() }),
            KeySpec("space", 3.8f, false, { commitKeyboardText(" ") }, isSpace = true),
            KeySpec("⌫", 1f, true, { deleteKeyboardText() }, repeatableDelete = true),
            KeySpec("↵", 1.2f, true, { pressEnter() })
        ))
    }

    private fun commitKeyboardText(value: String) = listener.onCommit(value)

    private fun deleteKeyboardText(isRepeat: Boolean = false) = listener.onDelete(isRepeat)

    private fun pressEnter() = listener.onEnter()

    private fun addEmojiLayout() {
        val categories = EmojiCatalog.categories(context)
        val tabsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val tabs = LinearLayout(context).apply { orientation = HORIZONTAL }
        categories.forEach { category ->
            val selected = category.title == selectedEmojiCategory
            val tab = TextView(context).apply {
                text = category.title
                textSize = 17f
                gravity = Gravity.CENTER
                setTextColor(if (selected) palette.background else palette.text)
                background = if (selected) ripple(palette.accent, dp(11).toFloat()) else panelRipple(dp(11).toFloat())
                setPadding(dp(10), dp(5), dp(10), dp(5))
                setOnClickListener {
                    selectedEmojiCategory = category.title
                    render()
                }
            }
            tabs.addView(tab, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(5) })
        }
        tabsScroll.addView(tabs)
        addView(tabsScroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(38)))

        val selected = categories.firstOrNull { it.title == selectedEmojiCategory } ?: categories.first()
        val values = selected.values
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        emojiScrollView = scroll
        val grid = GridLayout(context).apply {
            columnCount = 8
            alignmentMode = GridLayout.ALIGN_BOUNDS
            useDefaultMargins = false
            setPadding(dp(1), dp(2), dp(1), dp(2))
        }
        if (values.isEmpty()) {
            val empty = TextView(context).apply {
                text = when {
                    selected.title == EmojiCatalog.RECENTS -> "Здесь будут недавние эмодзи"
                    selected.title == EmojiCatalog.FAVORITES -> "Зажми эмодзи, чтобы добавить его в избранное"
                    else -> "Пока пусто"
                }
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(palette.muted)
                setPadding(dp(20), dp(18), dp(20), dp(18))
            }
            grid.addView(empty, GridLayout.LayoutParams().apply {
                width = LayoutParams.MATCH_PARENT
                height = LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(0, 8)
            })
        } else {
            values.forEach { item ->
                val emoji = item.value
                val cell = TextView(context).apply {
                    text = emoji
                    textSize = 20f
                    gravity = Gravity.CENTER
                    setTextColor(palette.text)
                    background = emojiCellRipple(dp(GlyphPrefs.roundness(context)).toFloat())
                    setOnClickListener {
                        listener.onEmojiSelected(emoji)
                        tap()
                    }
                    setOnLongClickListener {
                        listener.onToggleEmojiFavorite(emoji)
                        true
                    }
                    contentDescription = "Эмодзи $emoji. ${item.keywords}. Долгое нажатие — избранное"
                }
                val params = GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f)
                ).apply {
                    width = 0
                    height = dp(38)
                    setMargins(dp(1), dp(1), dp(1), dp(1))
                }
                grid.addView(cell, params)
            }
        }
        scroll.addView(grid, android.widget.FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addKeyRow(listOf(
            KeySpec("ABC", 1.4f, true, { mode = Mode.LETTERS; render() }),
            KeySpec("123", 1f, true, { mode = Mode.NUMBERS; render() }),
            KeySpec("space", 3.8f, false, { commitKeyboardText(" ") }, isSpace = true),
            KeySpec("⌫", 1f, true, { deleteKeyboardText() }, repeatableDelete = true),
            KeySpec("↵", 1.2f, true, { pressEnter() })
        ))
    }

    private fun openGifMode() {
        mode = Mode.GIF
        gifSearchActive = false
        gifQuery = ""
        gifCollection = "popular"
        gifItems = emptyList()
        gifLoading = true
        gifMessage = null
        render()
        listener.onOpenGifs()
    }

    private fun addGifLayout() {
        val searchPanel = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(7), 0, dp(7), 0)
            background = panelRipple(dp(10).toFloat())
        }
        gifQueryView = EditText(context).apply {
            textSize = 13f
            setTextColor(palette.text)
            setHintTextColor(palette.muted)
            hint = "Поиск GIF"
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            isSingleLine = true
            isFocusable = true
            isFocusableInTouchMode = true
            isCursorVisible = gifSearchActive
            showSoftInputOnFocus = false
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            background = null
            setPadding(0, 0, 0, 0)
            setText(gifQuery)
            if (gifSearchActive) {
                post {
                    requestFocus()
                    setSelection(text.length)
                }
            }
            setOnClickListener {
                if (!gifSearchActive) {
                    gifSearchActive = true
                    render()
                    gifQueryView?.post {
                        gifQueryView?.requestFocus()
                        gifQueryView?.setSelection(gifQueryView?.text?.length ?: 0)
                    }
                    tap()
                } else {
                    requestFocus()
                    setSelection(text.length)
                }
            }
        }
        searchPanel.addView(gifQueryView, LayoutParams(0, dp(32), 1f))
        searchPanel.addView(headerButton("×") {
            gifQuery = ""
            if (gifSearchActive) {
                updateGifQueryView()
                gifQueryView?.requestFocus()
            } else {
                gifCollection = "popular"
                listener.onGifLoadCollection("popular")
            }
            tap()
        })
        addView(searchPanel, LayoutParams(LayoutParams.MATCH_PARENT, dp(36)).apply {
            setMargins(dp(2), dp(1), dp(2), dp(3))
        })

        val gridScroll = ScrollView(context).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        if (gifLoading) {
            gridScroll.addView(gifStatusView("Загружаю GIF…"))
        } else if (gifItems.isEmpty()) {
            gridScroll.addView(gifStatusView(gifMessage ?: "Пока нет GIF. Выбери подборку или введи запрос."))
        } else {
            val masonry = LinearLayout(context).apply {
                orientation = HORIZONTAL
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
            val leftColumn = LinearLayout(context).apply { orientation = VERTICAL }
            val rightColumn = LinearLayout(context).apply { orientation = VERTICAL }
            masonry.addView(leftColumn, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            masonry.addView(rightColumn, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            val screenWidthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
            val columnWidthDp = ((screenWidthDp - 20f) / 2f).coerceAtLeast(90f)
            gifItems.forEachIndexed { index, item ->
                val ratio = (item.previewHeight.toFloat() / item.previewWidth.coerceAtLeast(1))
                    .coerceIn(0.52f, 1.55f)
                val tileHeight = (columnWidthDp * ratio).roundToInt().coerceIn(70, 142)
                val tile = FrameLayout(context).apply {
                    background = panelRipple(dp(7).toFloat())
                    clipToOutline = true
                    addView(GifPreviewView(context, item.previewUrl), FrameLayout.LayoutParams(
                        LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT
                    ))
                    addView(TextView(context).apply {
                        text = "☆"
                        textSize = 14f
                        gravity = Gravity.CENTER
                        setTextColor(Color.WHITE)
                        background = rounded(Color.argb(135, 0, 0, 0), dp(7).toFloat())
                        setOnClickListener {
                            listener.onToggleGifFavorite(item)
                            if (gifCollection == "favorites") {
                                gifItems = gifItems.filterNot { it.id == item.id }
                                render()
                            }
                            tap()
                        }
                    }, FrameLayout.LayoutParams(dp(27), dp(27), Gravity.TOP or Gravity.END).apply {
                        setMargins(0, dp(3), dp(3), 0)
                    })
                    setOnClickListener { listener.onGifSelected(item); tap() }
                    setOnLongClickListener {
                        listener.onSearchGifCreator(item)
                        tap()
                        true
                    }
                    contentDescription = "Отправить GIF: ${item.title}. Долгое нажатие — GIF этого автора"
                }
                // Keep GIPHY's response order intact: even items stay in the left column,
                // odd items in the right column; only the card heights vary by rendition.
                val column = if (index % 2 == 0) leftColumn else rightColumn
                column.addView(tile, LayoutParams(LayoutParams.MATCH_PARENT, dp(tileHeight)).apply {
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                })
            }
            gridScroll.addView(masonry, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        addView(gridScroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        // SwiftKey-style navigation sits below the result grid. While the search
        // keyboard is open, hide these chips to preserve room for actual results.
        if (!gifSearchActive) {
            val collectionsScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
            }
            val collections = LinearLayout(context).apply { orientation = HORIZONTAL }
            listOf("popular" to "Популярное", "recent" to "Недавние", "favorites" to "Избранное").forEach { (key, title) ->
                val selected = gifCollection == key
                collections.addView(TextView(context).apply {
                    text = title
                    textSize = 11f
                    gravity = Gravity.CENTER
                    setTextColor(if (selected) palette.background else palette.text)
                    background = if (selected) ripple(palette.accent, dp(9).toFloat()) else panelRipple(dp(9).toFloat())
                    setPadding(dp(11), dp(4), dp(11), dp(4))
                    setOnClickListener {
                        gifSearchActive = false
                        gifCollection = key
                        if (key == "popular") listener.onGifLoadCollection("popular") else listener.onGifLoadCollection(key)
                        render()
                        tap()
                    }
                }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(29)).apply { setMargins(dp(2), dp(1), dp(2), dp(1)) })
            }
            collectionsScroll.addView(collections)
            addView(collectionsScroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(31)))

            val categoriesScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
            }
            val categories = LinearLayout(context).apply { orientation = HORIZONTAL }
            listOf(
                "Реакции" to "reaction",
                "Привет" to "hello",
                "Радость" to "happy",
                "Животные" to "animals",
                "Смешное" to "funny"
            ).forEach { (title, query) ->
                categories.addView(TextView(context).apply {
                    text = title
                    textSize = 11f
                    gravity = Gravity.CENTER
                    setTextColor(palette.text)
                    background = panelRipple(dp(9).toFloat())
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    setOnClickListener {
                        gifSearchActive = false
                        gifQuery = query
                        gifCollection = "search"
                        render()
                        listener.onGifSearchRequested(query)
                        tap()
                    }
                }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(28)).apply { setMargins(dp(2), dp(1), dp(3), dp(1)) })
            }
            categoriesScroll.addView(categories)
            addView(categoriesScroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(30)))
        }

        addView(TextView(context).apply {
            text = "Powered by GIPHY"
            textSize = 9f
            gravity = Gravity.CENTER
            setTextColor(palette.muted)
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(15)))

        if (gifSearchActive) addGifKeyboardRows()
    }

    private fun gifStatusView(message: String): TextView = TextView(context).apply {
        text = message
        textSize = 12f
        gravity = Gravity.CENTER
        setTextColor(palette.muted)
        setPadding(dp(12), dp(20), dp(12), dp(20))
        minHeight = dp(64)
    }

    private fun addGifKeyboardRows() {
        val top = if (language == "ru") "й ц у к е н г ш щ з х".split(" ") else "q w e r t y u i o p".split(" ")
        val middle = if (language == "ru") "ф ы в а п р о л д ж э".split(" ") else "a s d f g h j k l".split(" ")
        val lower = if (language == "ru") "я ч с м и т ь б ю".split(" ") else "z x c v b n m".split(" ")
        addKeyRow(top.map { char -> KeySpec(displayChar(char), action = { typeLetter(char) }, letter = char) }, heightDp = 37)
        addKeyRow(middle.map { char -> KeySpec(displayChar(char), action = { typeLetter(char) }, letter = char) }, heightDp = 37, inset = 1)
        val third = mutableListOf<KeySpec>()
        third += KeySpec("⇧", 1.15f, true, { handleShiftTap() }, isShiftKey = true)
        lower.forEach { char -> third += KeySpec(displayChar(char), action = { typeLetter(char) }, letter = char) }
        third += KeySpec("⌫", 1.25f, true, { deleteKeyboardText() }, repeatableDelete = true)
        addKeyRow(third, heightDp = 37)
        addKeyRow(listOf(
            KeySpec("ABC", 1.1f, true, { mode = Mode.LETTERS; render() }),
            KeySpec("space", 3.2f, false, { commitKeyboardText(" ") }, isSpace = true),
            KeySpec("⌫", 1f, true, { deleteKeyboardText() }, repeatableDelete = true),
            KeySpec("↵", 1.15f, true, { pressEnter() })
        ), heightDp = 37)
    }

    private fun addClipboardLayout() {
        val toolbar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(2))
        }
        toolbar.addView(TextView(context).apply {
            text = "История буфера · ${clipboardItems.size}"
            textSize = 12f
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(palette.muted)
        }, LayoutParams(0, dp(32), 1f))
        toolbar.addView(TextView(context).apply {
            text = "Очистить"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(if (clipboardItems.isEmpty()) palette.muted else palette.text)
            alpha = if (clipboardItems.isEmpty()) 0.45f else 1f
            isEnabled = clipboardItems.isNotEmpty()
            background = panelRipple(dp(9).toFloat())
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener {
                listener.onClearClipboardHistory()
                tap()
            }
            contentDescription = "Очистить историю буфера обмена"
        }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(30)))
        addView(toolbar, LayoutParams(LayoutParams.MATCH_PARENT, dp(34)))

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val list = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        if (clipboardItems.isEmpty()) {
            list.addView(TextView(context).apply {
                text = if (GlyphPrefs.clipboardHistoryEnabled(context)) {
                    "История пуста. Скопированный во время работы клавиатуры текст появится здесь."
                } else {
                    "История буфера выключена в настройках."
                }
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(palette.muted)
                setPadding(dp(18), dp(22), dp(18), dp(22))
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else {
            clipboardItems.forEachIndexed { index, textValue ->
                val preview = textValue.replace("\n", " ↵ ").replace("\t", "  ")
                list.addView(TextView(context).apply {
                    text = preview
                    textSize = 14f
                    maxLines = 4
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER_VERTICAL
                    setTextColor(palette.text)
                    background = panelRipple(dp(10).toFloat())
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    contentDescription = "Вставить элемент истории буфера ${index + 1}"
                    setOnClickListener {
                        listener.onClipboardSelected(textValue)
                        tap()
                    }
                }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    setMargins(dp(2), dp(2), dp(2), dp(4))
                })
            }
        }
        scroll.addView(list, android.widget.FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addKeyRow(listOf(
            KeySpec("ABC", 1.4f, true, { mode = Mode.LETTERS; render() }),
            KeySpec("123", 1f, true, { mode = Mode.NUMBERS; render() }),
            KeySpec("space", 3.8f, false, { commitKeyboardText(" ") }, isSpace = true),
            KeySpec("⌫", 1f, true, { deleteKeyboardText() }, repeatableDelete = true),
            KeySpec("↵", 1.2f, true, { pressEnter() })
        ))
    }

    private fun addKeyRow(
        keys: List<KeySpec>,
        inset: Int = 0,
        heightDp: Int = GlyphPrefs.keyHeight(context)
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            isMotionEventSplittingEnabled = true
            gravity = Gravity.CENTER
            if (inset > 0) setPadding(dp(inset * 3), 0, dp(inset * 3), 0)
        }
        keys.forEach { spec ->
            val key = TextView(context).apply {
                text = if (spec.isSpace) {
                    when (languageSwitchMode) {
                        "swipe", "button_swipe" -> "${language.uppercase()}  ⇄  ${if (language == "ru") "EN" else "RU"}"
                        "long_press" -> "ЗАЖМИ · ${language.uppercase()} / ${if (language == "ru") "EN" else "RU"}"
                        else -> ""
                    }
                } else spec.label
                textSize = when {
                    spec.isSpace -> if (languageSwitchMode == "long_press") 10f else 11f
                    spec.label.length > 2 -> 13f
                    spec.special -> 17f
                    else -> 21f
                }
                gravity = Gravity.CENTER
                setTextColor(if (spec.isSpace) palette.muted else palette.text)
                typeface = if (spec.special) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
                background = keyRipple(spec.special, dp(GlyphPrefs.roundness(context)).toFloat())
                isClickable = true
                isFocusable = false
                if (spec.letter != null) letterKeyViews += this to spec.letter
                if (spec.isShiftKey) shiftKeyView = this
                installKeyInteraction(this, spec)
            }
            val params = LayoutParams(0, dp(heightDp), spec.weight).apply {
                setMargins(dp(2), dp(2), dp(2), dp(2))
            }
            row.addView(key, params)
        }
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, dp(heightDp + 4)))
        return row
    }

    /**
     * Handles physical taps on ACTION_DOWN instead of waiting for the click generated on ACTION_UP.
     * This keeps the input path short during fast typing and avoids rebuilding any key rows per tap.
     */
    private fun installKeyInteraction(key: TextView, spec: KeySpec) {
        var downX = 0f
        var downY = 0f
        var longHandled = false
        var swipeHandled = false
        var deleteHeld = false
        var held: PendingPress.Token? = null

        val longPressTask = Runnable {
            if (key.isPressed && !longHandled) {
                longHandled = true
                pendingPress.cancel(held)
                when {
                    spec.isSpace && languageSwitchMode == "long_press" -> toggleLanguage()
                    spec.longAction != null -> spec.longAction.invoke()
                }
                tap()
            }
        }
        val repeatDeleteTask = object : Runnable {
            override fun run() {
                if (!deleteHeld) return
                deleteKeyboardText(isRepeat = true)
                mainHandler.postDelayed(this, 48L)
            }
        }

        // Accessibility activation still uses the normal click action.
        key.setOnClickListener {
            tap()
            spec.action()
        }

        key.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // If another finger hits a key while one is waiting for release, commit it first.
                    pendingPress.flush()
                    held = null
                    downX = event.x
                    downY = event.y
                    longHandled = false
                    swipeHandled = false
                    view.isPressed = true
                    when {
                        spec.repeatableDelete -> {
                            deleteKeyboardText()
                            tap()
                            deleteHeld = true
                            mainHandler.removeCallbacks(repeatDeleteTask)
                            mainHandler.postDelayed(repeatDeleteTask, ViewConfiguration.getLongPressTimeout().toLong())
                        }
                        spec.isSpace || spec.longAction != null -> {
                            held = pendingPress.hold {
                                // Once committed as a short press it can no longer become a long one.
                                mainHandler.removeCallbacks(longPressTask)
                                spec.action()
                                tap()
                            }
                            if (!spec.isSpace || languageSwitchMode == "long_press") {
                                mainHandler.postDelayed(longPressTask, ViewConfiguration.getLongPressTimeout().toLong())
                            }
                        }
                        else -> {
                            spec.action()
                            tap()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (spec.isSpace && (languageSwitchMode == "swipe" || languageSwitchMode == "button_swipe") && !swipeHandled) {
                        val dx = event.x - downX
                        val dy = event.y - downY
                        if (abs(dx) >= dp(38) && abs(dx) > abs(dy) * 1.25f) {
                            swipeHandled = true
                            pendingPress.cancel(held)
                            mainHandler.removeCallbacks(longPressTask)
                            tap()
                            toggleLanguage()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    view.isPressed = false
                    mainHandler.removeCallbacks(longPressTask)
                    if (spec.repeatableDelete) {
                        deleteHeld = false
                        mainHandler.removeCallbacks(repeatDeleteTask)
                    } else {
                        pendingPress.release(held)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    pendingPress.cancel(held)
                    deleteHeld = false
                    mainHandler.removeCallbacks(longPressTask)
                    mainHandler.removeCallbacks(repeatDeleteTask)
                    true
                }
                else -> true
            }
        }
    }

    private fun displayChar(char: String): String = if (shifted || capsLocked) char.uppercase() else char

    private fun handleShiftTap() {
        val isDoubleTap = shiftTapPending
        mainHandler.removeCallbacks(shiftTapRunnable)
        shiftTapPending = !isDoubleTap
        if (!isDoubleTap) {
            mainHandler.postDelayed(shiftTapRunnable, ViewConfiguration.getDoubleTapTimeout().toLong())
        }
        val next = ShiftState(shifted, capsLocked).tapped(isDoubleTap)
        shifted = next.shifted
        capsLocked = next.capsLocked
        updateLetterKeyLabels()
    }

    private fun typeLetter(char: String) {
        var labelsChanged = false
        if (shiftTapPending) {
            mainHandler.removeCallbacks(shiftTapRunnable)
            shiftTapPending = false
        }
        commitKeyboardText(displayChar(char))
        if (shifted && !capsLocked) {
            shifted = false
            labelsChanged = true
        }
        if (labelsChanged) updateLetterKeyLabels()
    }

    private fun updateLetterKeyLabels() {
        letterKeyViews.forEach { (view, letter) -> view.text = displayChar(letter) }
        shiftKeyView?.text = if (shifted || capsLocked) "⇧" else "↑"
    }

    private fun tap() {
        if (hapticsEnabled) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        if (soundEnabled) playSoundEffect(android.view.SoundEffectConstants.CLICK)
    }

    private fun rounded(color: Int, radius: Float, stroke: Int? = null): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun ripple(color: Int, radius: Float): RippleDrawable {
        val a = Color.argb(58, Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent))
        return RippleDrawable(ColorStateList.valueOf(a), rounded(color, radius), null)
    }

    private fun keyRipple(special: Boolean, radius: Float): RippleDrawable {
        if (!backgroundImageEnabled) return ripple(if (special) palette.specialKey else palette.key, radius)
        val fill = if (special) Color.argb(58, 18, 20, 28) else Color.argb(38, 18, 20, 28)
        val border = Color.argb(118, Color.red(palette.text), Color.green(palette.text), Color.blue(palette.text))
        val content = rounded(fill, radius, border)
        val rippleColor = ColorStateList.valueOf(Color.argb(72, Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent)))
        return RippleDrawable(rippleColor, content, null)
    }

    /** Transparent emoji cells keep the grid visually clean while retaining touch feedback. */
    private fun emojiCellRipple(radius: Float): RippleDrawable {
        val rippleColor = ColorStateList.valueOf(
            Color.argb(64, Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent))
        )
        return RippleDrawable(rippleColor, rounded(Color.TRANSPARENT, radius), null)
    }

    private fun panelRipple(radius: Float): RippleDrawable {
        if (!backgroundImageEnabled) return ripple(palette.panel, radius)
        val fill = Color.argb(48, 14, 16, 22)
        val border = Color.argb(92, Color.red(palette.text), Color.green(palette.text), Color.blue(palette.text))
        return RippleDrawable(
            ColorStateList.valueOf(Color.argb(60, Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent))),
            rounded(fill, radius, border),
            null
        )
    }

    private fun currentPalette(): Palette = Palettes.get(
        GlyphPrefs.theme(context),
        parseColor(GlyphPrefs.accentHex(context)),
        parseColor(GlyphPrefs.keyboardBackgroundHex(context)),
        parseColor(GlyphPrefs.keyColorHex(context)),
        parseColor(GlyphPrefs.textColorHex(context))
    )

    private fun parseColor(value: String): Int? {
        val clean = value.trim()
        if (clean.isBlank()) return null
        return runCatching { Color.parseColor(if (clean.startsWith("#")) clean else "#$clean") }.getOrNull()
    }

    private fun installNavigationBarInsets() {
        setOnApplyWindowInsetsListener { view, insets ->
            val navigationBottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            view.setPadding(dp(5), dp(5), dp(5), dp(5) + navigationBottom + dp(5))
            insets
        }
        requestApplyInsets()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}
