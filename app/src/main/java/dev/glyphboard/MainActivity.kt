package dev.glyphboard

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

class MainActivity : Activity() {
    companion object {
        private const val REQUEST_BACKGROUND_IMAGE = 4107
        private const val REQUEST_DICTIONARY_IMPORT = 4108
    }

    private val pageBackground = Color.rgb(245, 246, 249)
    private val ink = Color.rgb(29, 31, 39)
    private val secondaryInk = Color.rgb(104, 109, 121)
    private val accent = Color.rgb(104, 91, 220)
    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = pageBackground
        window.navigationBarColor = pageBackground
        window.decorView.systemUiVisibility =
            android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val scroll = ScrollView(this).apply {
            setBackgroundColor(pageBackground)
            isFillViewport = true
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(30))
        }
        scroll.addView(root)
        setContentView(scroll)
        buildPage()
    }

    override fun onResume() {
        super.onResume()
        if (::root.isInitialized) buildPage()
    }

    @Deprecated("Deprecated in Android, retained for compatibility with the minSdk")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQUEST_BACKGROUND_IMAGE -> {
                try {
                    saveBackgroundImage(uri)
                    GlyphPrefs.bumpBackgroundImageRevision(this)
                    GlyphPrefs.setBackgroundImageEnabled(this, true)
                    Toast.makeText(this, "Фон-картинка установлена", Toast.LENGTH_SHORT).show()
                } catch (error: Exception) {
                    Toast.makeText(this, "Не удалось загрузить изображение: ${error.message ?: "ошибка"}", Toast.LENGTH_LONG).show()
                }
                buildPage()
            }
            REQUEST_DICTIONARY_IMPORT -> importDictionaryInBackground(uri)
        }
    }

    private fun saveBackgroundImage(uri: Uri) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri).use { stream ->
            requireNotNull(stream) { "Файл недоступен" }
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Не удалось прочитать изображение" }

        val maxDimension = 1800
        var sampleSize = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > maxDimension) sampleSize *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = contentResolver.openInputStream(uri).use { stream ->
            requireNotNull(stream) { "Файл недоступен" }
            BitmapFactory.decodeStream(stream, null, options)
        } ?: throw IllegalArgumentException("Неподдерживаемый формат изображения")

        try {
            FileOutputStream(GlyphPrefs.backgroundImageFile(this)).use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Не удалось сохранить изображение" }
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun loadBackgroundPreview(): Bitmap? {
        val file = GlyphPrefs.backgroundImageFile(this)
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > 900) sampleSize *= 2
        return BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sampleSize }
        )
    }

    private fun chooseBackgroundImage() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_BACKGROUND_IMAGE)
    }

    private fun chooseDictionaryFile() {
        // Some Android file pickers expose CSV with inconsistent MIME types.
        // Let the importer validate the selected file contents instead.
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_DICTIONARY_IMPORT)
    }

    private fun importDictionaryInBackground(uri: Uri) {
        Toast.makeText(this, "Читаю словарь…", Toast.LENGTH_SHORT).show()
        Thread({
            val result = runCatching {
                val input = contentResolver.openInputStream(uri)
                    ?: throw IllegalArgumentException("Не удалось открыть выбранный файл")
                val bytes = input.use { stream ->
                    ByteArrayOutputStream().use { output ->
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= DictionaryImport.MAX_FILE_BYTES) {
                                "Файл слишком большой. Максимальный размер — 2 МБ."
                            }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                }
                val text = String(bytes, StandardCharsets.UTF_8)
                DictionaryImport.parse(text)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess(::showDictionaryImportConfirmation)
                    .onFailure { error ->
                        Toast.makeText(
                            this,
                            "Не удалось импортировать словарь: ${error.message ?: "ошибка чтения"}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
            }
        }, "glyphboard-dictionary-import").start()
    }

    private fun showDictionaryImportConfirmation(preview: DictionaryImportPreview) {
        if (preview.entries.isEmpty()) {
            Toast.makeText(
                this,
                "Подходящих исправлений не найдено. Проверь формат файла.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val existing = GlyphPrefs.customCorrections(this)
        val willAdd = preview.entries.keys.count { it !in existing }
        val willConflict = preview.entries.size - willAdd
        val message = buildString {
            append("Найдено исправлений: ${preview.entries.size}\n")
            append("Новых записей: $willAdd\n")
            append("Совпадений с текущим словарём: $willConflict")
            if (preview.duplicateLines > 0) append("\nПовторы внутри файла: ${preview.duplicateLines} (используется последняя запись)")
            if (preview.invalidLines > 0) append("\nПропущено некорректных строк: ${preview.invalidLines}")
            append("\n\nВыбери, что делать с совпадающими ключами. Можно сохранить свои текущие исправления или заменить их значениями из файла.")
        }

        fun performImport(overwriteExisting: Boolean) {
            try {
                val merged = GlyphPrefs.mergeCustomCorrections(
                    this,
                    preview.entries,
                    overwriteExisting = overwriteExisting
                )
                val resultText = if (overwriteExisting) {
                    "Добавлено: ${merged.added}, обновлено: ${merged.updated}"
                } else {
                    "Добавлено: ${merged.added}, существующие сохранены: ${merged.skipped}"
                }
                Toast.makeText(this, resultText, Toast.LENGTH_LONG).show()
                buildPage()
            } catch (error: Exception) {
                Toast.makeText(this, "Ошибка сохранения: ${error.message ?: "неизвестная ошибка"}", Toast.LENGTH_LONG).show()
            }
        }

        AlertDialog.Builder(this)
            .setTitle("Импорт локального словаря")
            .setMessage(message)
            .setNegativeButton("Отмена", null)
            .setNeutralButton("Только новые") { _, _ -> performImport(false) }
            .setPositiveButton("Добавить и обновить") { _, _ -> performImport(true) }
            .show()
    }

    private fun buildPage() {
        root.removeAllViews()
        val title = TextView(this).apply {
            text = "GlyphBoard"
            textSize = 29f
            setTextColor(ink)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        root.addView(title)
        root.addView(label("Минималистичная клавиатура с библиотекой символов."), verticalSpace(18))

        sectionTitle("Подключение")
        card {
            addView(label("1. Разреши GlyphBoard в настройках экранных клавиатур."))
            addView(actionButton("Открыть настройки клавиатур") {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }, verticalSpace(10))
            addView(label("2. Выбери GlyphBoard в переключателе клавиатур."), verticalSpace(14))
            addView(actionButton("Выбрать GlyphBoard") {
                val manager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                manager.showInputMethodPicker()
            }, verticalSpace(10))
            val enabled = isImeEnabled()
            addView(label(if (enabled) "GlyphBoard включена в системе. Осталось выбрать её для ввода." else "Клавиатура пока не включена.").apply {
                setTextColor(if (enabled) Color.rgb(43, 125, 86) else secondaryInk)
            }, verticalSpace(5))
        }

        sectionTitle("Оформление")
        card {
            addView(label("Тема"))
            val themes = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val themeOptions = listOf(
                Triple("midnight", "Midnight", Color.rgb(20, 21, 27)),
                Triple("graphite", "Graphite", Color.rgb(48, 51, 57)),
                Triple("light", "Light", Color.rgb(238, 239, 243)),
                Triple("neon", "Neon", Color.rgb(13, 16, 23))
            )
            themeOptions.forEach { (id, name, swatch) ->
                val selected = GlyphPrefs.theme(this@MainActivity) == id
                val item = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(5), dp(8), dp(5), dp(8))
                    setOnClickListener {
                        GlyphPrefs.setTheme(this@MainActivity, id)
                        buildPage()
                    }
                }
                val preview = TextView(this@MainActivity).apply {
                    background = rounded(swatch, if (selected) accent else Color.rgb(218, 220, 228), dp(if (selected) 3 else 1))
                    text = "Aa"
                    textSize = 16f
                    gravity = Gravity.CENTER
                    setTextColor(if (id == "light") Color.DKGRAY else Color.WHITE)
                }
                item.addView(preview, LinearLayout.LayoutParams(dp(54), dp(44)))
                item.addView(TextView(this@MainActivity).apply {
                    text = name
                    textSize = 11f
                    setTextColor(if (selected) accent else secondaryInk)
                    gravity = Gravity.CENTER
                }, verticalSpace(5))
                themes.addView(item, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            addView(themes, verticalSpace(13))

            fun colorField(caption: String, initial: String): EditText {
                addView(label(caption, 13f), verticalSpace(9))
                val field = EditText(this@MainActivity).apply {
                    setSingleLine(true)
                    textSize = 14f
                    hint = "#RRGGBB"
                    setText(initial)
                    setPadding(dp(12), 0, dp(12), 0)
                    background = rounded(Color.rgb(245, 246, 249), Color.rgb(224, 226, 232), dp(1))
                }
                addView(field, verticalSpace(5).apply { height = dp(44) })
                return field
            }

            val backgroundField = colorField("Фон клавиатуры", GlyphPrefs.keyboardBackgroundHex(this@MainActivity))
            val keyField = colorField("Фон клавиш", GlyphPrefs.keyColorHex(this@MainActivity))
            val textField = colorField("Цвет символов", GlyphPrefs.textColorHex(this@MainActivity))
            val accentField = colorField("Акцентный цвет", GlyphPrefs.accentHex(this@MainActivity))
            addView(actionButton("Применить цвета") {
                fun normalize(field: EditText): String {
                    val raw = field.text.toString().trim()
                    return if (raw.isBlank() || raw.startsWith("#")) raw else "#$raw"
                }
                val bg = normalize(backgroundField)
                val key = normalize(keyField)
                val text = normalize(textField)
                val accentColor = normalize(accentField)
                val valid = listOf(bg, key, text, accentColor).all {
                    it.isBlank() || runCatching { Color.parseColor(it) }.isSuccess
                }
                if (!valid) {
                    Toast.makeText(this@MainActivity, "Проверь HEX-цвета, например #9D8BFF", Toast.LENGTH_SHORT).show()
                } else {
                    GlyphPrefs.setKeyboardBackgroundHex(this@MainActivity, bg)
                    GlyphPrefs.setKeyColorHex(this@MainActivity, key)
                    GlyphPrefs.setTextColorHex(this@MainActivity, text)
                    GlyphPrefs.setAccentHex(this@MainActivity, accentColor)
                    Toast.makeText(this@MainActivity, "Цвета обновлены", Toast.LENGTH_SHORT).show()
                }
            }.apply { textSize = 13f }, verticalSpace(12))

            addSwitchSetting(
                "Фон-картинка",
                "Прозрачные клавиши с тонкими границами",
                GlyphPrefs.backgroundImageEnabled(this@MainActivity)
            ) { GlyphPrefs.setBackgroundImageEnabled(this@MainActivity, it) }
            if (GlyphPrefs.backgroundImageFile(this@MainActivity).exists()) {
                val dimPercent = GlyphPrefs.backgroundImageDimPercent(this@MainActivity)
                val previewBitmap = loadBackgroundPreview()
                if (previewBitmap != null) {
                    addView(label("Предпросмотр", 12f), verticalSpace(5))
                    val preview = FrameLayout(this@MainActivity).apply {
                        background = rounded(Color.WHITE, Color.rgb(224, 226, 232), dp(1), dp(12).toFloat())
                        clipToOutline = true
                    }
                    preview.addView(ImageView(this@MainActivity).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setImageBitmap(previewBitmap)
                    }, FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    ))
                    val dimOverlay = View(this@MainActivity).apply {
                        setBackgroundColor(Color.BLACK)
                        alpha = dimPercent / 100f
                    }
                    preview.addView(dimOverlay, FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    ))
                    addView(preview, verticalSpace(7).apply { height = dp(112) })
                    addSeekSetting(
                        "Затемнение картинки",
                        0,
                        80,
                        dimPercent,
                        "%"
                    ) {
                        GlyphPrefs.setBackgroundImageDimPercent(this@MainActivity, it)
                        dimOverlay.alpha = it / 100f
                    }
                    addView(label("0% — без затемнения · 80% — очень тёмный фон. Изображение не изменяется.", 12f).apply {
                        setTextColor(secondaryInk)
                    }, verticalSpace(2))
                }
            }
            addView(actionButton("Выбрать изображение фона") { chooseBackgroundImage() }, verticalSpace(7))
            addView(actionButton("Убрать изображение фона") {
                GlyphPrefs.setBackgroundImageEnabled(this@MainActivity, false)
                GlyphPrefs.backgroundImageFile(this@MainActivity).delete()
                buildPage()
                Toast.makeText(this@MainActivity, "Изображение фона удалено", Toast.LENGTH_SHORT).show()
            }.apply {
                setTextColor(secondaryInk)
                background = rounded(Color.rgb(240, 241, 245), Color.TRANSPARENT, dp(12))
            }, verticalSpace(7))
        }

        sectionTitle("GIF-каталог · GIPHY")
        card {
            addView(label("Для GIF нужен личный API-ключ GIPHY. Запросы и загрузка превью идут напрямую с устройства к GIPHY; GlyphBoard не использует собственный прокси."))
            val apiKeyField = EditText(this@MainActivity).apply {
                setSingleLine(true)
                textSize = 14f
                hint = "GIPHY API key"
                setText(GlyphPrefs.giphyApiKey(this@MainActivity))
                setPadding(dp(12), 0, dp(12), 0)
                background = rounded(Color.rgb(245, 246, 249), Color.rgb(224, 226, 232), dp(1))
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            }
            addView(apiKeyField, verticalSpace(10).apply { height = dp(46) })
            addView(actionButton("Сохранить API-ключ") {
                val key = apiKeyField.text.toString().trim()
                if (key.isBlank()) {
                    GlyphPrefs.setGiphyApiKey(this@MainActivity, "")
                    Toast.makeText(this@MainActivity, "API-ключ очищен", Toast.LENGTH_SHORT).show()
                } else {
                    GlyphPrefs.setGiphyApiKey(this@MainActivity, key)
                    Toast.makeText(this@MainActivity, "API-ключ сохранён на устройстве", Toast.LENGTH_SHORT).show()
                }
            }, verticalSpace(7))
            addView(actionButton("Открыть панель разработчика GIPHY") {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://developers.giphy.com/dashboard/")))
            }.apply {
                setTextColor(secondaryInk)
                background = rounded(Color.rgb(240, 241, 245), Color.TRANSPARENT, dp(1), dp(12).toFloat())
            }, verticalSpace(7))

            addView(label("Фильтр контента", 14f).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }, verticalSpace(12))
            val ratingGroup = RadioGroup(this@MainActivity).apply {
                orientation = RadioGroup.VERTICAL
                listOf(
                    "g" to "G · Для всех",
                    "pg" to "PG · Умеренный"
                ).forEach { (value, title) ->
                    addView(RadioButton(this@MainActivity).apply {
                        id = View.generateViewId()
                        text = title
                        textSize = 14f
                        setTextColor(ink)
                        tag = value
                        isChecked = GlyphPrefs.giphyRating(this@MainActivity) == value
                    })
                }
                setOnCheckedChangeListener { group, checkedId ->
                    val selected = group.findViewById<RadioButton>(checkedId)?.tag as? String
                    if (selected != null) {
                        GlyphPrefs.setGiphyRating(this@MainActivity, selected)
                        Toast.makeText(this@MainActivity, "Фильтр GIF обновлён", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            addView(ratingGroup, verticalSpace(5))
            addView(label("Избранное и недавние хранят только ID GIF. Ответы API и сами медиафайлы не сохраняются в кэш. Вставка как изображения зависит от поддержки image/gif принимающим приложением; иначе вставляется ссылка GIPHY.", 12f).apply {
                setTextColor(secondaryInk)
            }, verticalSpace(8))
        }

        sectionTitle("Исправление текста")
        card {
            addSwitchSetting(
                "Автоисправление",
                "Локальный словарь · применяется после пробела или знака препинания",
                GlyphPrefs.autoCorrect(this@MainActivity)
            ) { GlyphPrefs.setAutoCorrect(this@MainActivity, it) }
            addView(label("Встроенный словарь: ${LocalDictionary.builtInCount} частых опечаток для русского и английского."), verticalSpace(7))
            addView(label("Твоих исправлений: ${GlyphPrefs.customCorrections(this@MainActivity).size}"), verticalSpace(4))
            addView(actionButton("Импортировать пользовательский словарь") {
                chooseDictionaryFile()
            }, verticalSpace(7))
            addView(label(
                "Импортируются пары «опечатка → исправление». UTF-8: TSV с TAB-разделителем, CSV с запятой или точкой с запятой, строки «ошибка -> исправление» или «ошибка=исправление». Заголовок необязателен; строки с # в начале — комментарии. В архиве есть CSV- и TSV-шаблоны."
            , 12f).apply { setTextColor(secondaryInk) }, verticalSpace(8))

            val wrongField = EditText(this@MainActivity).apply {
                setSingleLine(true)
                textSize = 14f
                hint = "Опечатка, например превет"
                setPadding(dp(12), 0, dp(12), 0)
                background = rounded(Color.rgb(245, 246, 249), Color.rgb(224, 226, 232), dp(1))
            }
            addView(wrongField, verticalSpace(8).apply { height = dp(44) })
            val correctField = EditText(this@MainActivity).apply {
                setSingleLine(true)
                textSize = 14f
                hint = "Правильный вариант, например привет"
                setPadding(dp(12), 0, dp(12), 0)
                background = rounded(Color.rgb(245, 246, 249), Color.rgb(224, 226, 232), dp(1))
            }
            addView(correctField, verticalSpace(6).apply { height = dp(44) })
            addView(actionButton("Добавить своё исправление") {
                val wrong = wrongField.text.toString().trim()
                val correct = correctField.text.toString().trim()
                if (wrong.isBlank() || correct.isBlank() || wrong.equals(correct, ignoreCase = true)) {
                    Toast.makeText(this@MainActivity, "Заполни оба поля разными словами", Toast.LENGTH_SHORT).show()
                } else {
                    GlyphPrefs.addCustomCorrection(this@MainActivity, wrong, correct)
                    wrongField.setText("")
                    correctField.setText("")
                    Toast.makeText(this@MainActivity, "Исправление добавлено", Toast.LENGTH_SHORT).show()
                    buildPage()
                }
            }, verticalSpace(8))
            val custom = GlyphPrefs.customCorrections(this@MainActivity)
            val customPreview = custom.entries.take(20).joinToString("\n") { "${it.key} → ${it.value}" }
            val customTail = if (custom.size > 20) "\n… и ещё ${custom.size - 20}" else ""
            addView(label(if (custom.isEmpty()) "Пользовательских исправлений пока нет." else
                "Твои исправления:\n$customPreview$customTail"), verticalSpace(8))
            if (custom.isNotEmpty()) {
                addView(actionButton("Очистить мои исправления") {
                    GlyphPrefs.clearCustomCorrections(this@MainActivity)
                    buildPage()
                }.apply {
                    setTextColor(secondaryInk)
                    background = rounded(Color.rgb(240, 241, 245), Color.TRANSPARENT, dp(12))
                }, verticalSpace(6))
            }
        }

        sectionTitle("Буфер обмена")
        card {
            addSwitchSetting(
                "Сохранять историю",
                "До 30 записей на этом устройстве. Выключение удаляет сохранённое",
                GlyphPrefs.clipboardHistoryEnabled(this@MainActivity)
            ) { GlyphPrefs.setClipboardHistoryEnabled(this@MainActivity, it) }
            addSwitchSetting(
                "Удалять через 24 часа",
                "Старые записи стираются при следующем открытии истории или клавиатуры",
                GlyphPrefs.clipboardExpiry(this@MainActivity)
            ) { GlyphPrefs.setClipboardExpiry(this@MainActivity, it) }
            addView(actionButton("Очистить историю буфера") {
                GlyphPrefs.eraseClipboardHistory(this@MainActivity)
                Toast.makeText(this@MainActivity, "История буфера очищена", Toast.LENGTH_SHORT).show()
            }, verticalSpace(10))
        }

        sectionTitle("Переключение раскладки")
        card {
            addView(label("Выбери жест или кнопку для смены RU / EN."))
            val group = RadioGroup(this@MainActivity).apply {
                orientation = RadioGroup.VERTICAL
                val options = listOf(
                    "button" to "Кнопка RU / EN в верхней панели",
                    "long_press" to "Долгое нажатие на пробел",
                    "swipe" to "Свайп по пробелу",
                    "button_swipe" to "Кнопка RU / EN + свайп по пробелу"
                )
                options.forEach { (value, title) ->
                    val radio = RadioButton(this@MainActivity).apply {
                        id = android.view.View.generateViewId()
                        text = title
                        textSize = 14f
                        setTextColor(ink)
                        tag = value
                        isChecked = GlyphPrefs.languageSwitchMode(this@MainActivity) == value
                    }
                    addView(radio)
                }
                setOnCheckedChangeListener { checkedGroup, checkedId ->
                    val selected = checkedGroup.findViewById<RadioButton>(checkedId)?.tag as? String
                    if (selected != null) {
                        GlyphPrefs.setLanguageSwitchMode(this@MainActivity, selected)
                        Toast.makeText(this@MainActivity, "Способ переключения сохранён", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            addView(group, verticalSpace(8))
        }

        sectionTitle("Размер и ощущения")
        card {
            addSeekSetting("Высота клавиш", 38, 58, GlyphPrefs.keyHeight(this@MainActivity), " dp") { GlyphPrefs.setKeyHeight(this@MainActivity, it) }
            addSeekSetting("Скругление клавиш", 4, 20, GlyphPrefs.roundness(this@MainActivity), "") { GlyphPrefs.setRoundness(this@MainActivity, it) }
            addSwitchSetting("Виброотклик", "Лёгкая отдача при нажатии", GlyphPrefs.haptics(this@MainActivity)) {
                GlyphPrefs.setHaptics(this@MainActivity, it)
            }
            addSwitchSetting("Звук клавиш", "По умолчанию выключен", GlyphPrefs.sound(this@MainActivity)) {
                GlyphPrefs.setSound(this@MainActivity, it)
            }
        }

        sectionTitle("Подсказки")
        card {
            addView(label("• В панели символов нажми на знак, чтобы вставить его.\n• Зажми знак, чтобы добавить или убрать его из избранного.\n• Кнопка ☆ открывает библиотеку символов.\n• Способ переключения RU / EN настраивается выше."))
            addView(actionButton("Сбросить настройки GlyphBoard") {
                GlyphPrefs.setTheme(this@MainActivity, "midnight")
                GlyphPrefs.setAccentHex(this@MainActivity, "")
                GlyphPrefs.setKeyboardBackgroundHex(this@MainActivity, "")
                GlyphPrefs.setKeyColorHex(this@MainActivity, "")
                GlyphPrefs.setTextColorHex(this@MainActivity, "")
                GlyphPrefs.setKeyHeight(this@MainActivity, 43)
                GlyphPrefs.setRoundness(this@MainActivity, 12)
                GlyphPrefs.setHaptics(this@MainActivity, true)
                GlyphPrefs.setSound(this@MainActivity, false)
                GlyphPrefs.setBackgroundImageEnabled(this@MainActivity, false)
                GlyphPrefs.backgroundImageFile(this@MainActivity).delete()
                GlyphPrefs.setBackgroundImageDimPercent(this@MainActivity, 24)
                GlyphPrefs.setAutoCorrect(this@MainActivity, false)
                GlyphPrefs.setLanguageSwitchMode(this@MainActivity, "swipe")
                GlyphPrefs.setGiphyApiKey(this@MainActivity, "")
                GlyphPrefs.setGiphyRating(this@MainActivity, "g")
                buildPage()
                Toast.makeText(this@MainActivity, "Настройки сброшены", Toast.LENGTH_SHORT).show()
            }.apply { setTextColor(secondaryInk); background = rounded(Color.rgb(240, 241, 245), Color.TRANSPARENT, dp(12)) }, verticalSpace(12))
        }

        root.addView(label("GlyphBoard 0.3.14 · GIF-каталог GIPHY доступен при настройке API-ключа.").apply {
            gravity = Gravity.CENTER
            textSize = 11f
        }, verticalSpace(18))
    }

    private fun LinearLayout.addSeekSetting(title: String, min: Int, max: Int, current: Int, suffix: String, onChange: (Int) -> Unit) {
        val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        val value = TextView(this@MainActivity).apply {
            text = "$title · $current$suffix"
            textSize = 14f
            setTextColor(ink)
        }
        val seek = SeekBar(this@MainActivity).apply {
            this.max = max - min
            progress = current - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val actual = min + progress
                    value.text = "$title · $actual$suffix"
                    if (fromUser) onChange(actual)
                }
                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
        }
        row.addView(value)
        row.addView(seek)
        addView(row, verticalSpace(14))
    }

    private fun LinearLayout.addSwitchSetting(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        val row = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val texts = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label(title))
        texts.addView(label(subtitle, 12f).apply { setTextColor(secondaryInk) })
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Switch(this@MainActivity).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, value -> onChange(value) }
        })
        addView(row, verticalSpace(15))
    }

    private fun sectionTitle(text: String) {
        root.addView(TextView(this).apply {
            this.text = text
            textSize = 17f
            setTextColor(ink)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, verticalSpace(22))
    }

    private fun card(content: LinearLayout.() -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = rounded(Color.WHITE, Color.rgb(231, 233, 239), dp(1), dp(17).toFloat())
            content()
        }
        root.addView(box, verticalSpace(9))
    }

    private fun label(text: String, size: Float = 14f) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(ink)
        setLineSpacing(dp(3).toFloat(), 1f)
    }

    private fun actionButton(text: String, action: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 14f
        setTextColor(Color.WHITE)
        background = rounded(accent, Color.TRANSPARENT, dp(1), dp(12).toFloat())
        setOnClickListener { action() }
    }

    private fun rounded(fill: Int, stroke: Int, strokeWidth: Int, radius: Float = dp(12).toFloat()) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radius
        if (stroke != Color.TRANSPARENT) setStroke(strokeWidth, stroke)
    }

    private fun isImeEnabled(): Boolean {
        val manager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        return manager.enabledInputMethodList.any { it.packageName == packageName && it.serviceName.endsWith("KeyboardService") }
    }

    private fun verticalSpace(dpValue: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(dpValue) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
