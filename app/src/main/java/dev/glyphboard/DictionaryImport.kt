package dev.glyphboard

import java.util.Locale

internal data class DictionaryImportPreview(
    val entries: Map<String, String>,
    val invalidLines: Int,
    val duplicateLines: Int
)

/** Parser for small, offline user dictionaries. Supported formats: TSV, comma/semicolon CSV, `wrong -> correct`, `wrong=correct`. */
internal object DictionaryImport {
    const val MAX_FILE_BYTES = 2 * 1024 * 1024
    const val MAX_ENTRIES = 5_000
    private const val MAX_WORD_LENGTH = 48
    private const val MAX_REPLACEMENT_LENGTH = 96

    fun parse(source: String): DictionaryImportPreview {
        val normalizedSource = source.removePrefix("\uFEFF")
        val entries = linkedMapOf<String, String>()
        var invalidLines = 0
        var duplicateLines = 0
        var firstDataLine = true
        var processedLines = 0

        normalizedSource.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) return@forEach
            processedLines++
            require(processedLines <= MAX_ENTRIES * 2) {
                "Слишком много строк. Максимум: ${MAX_ENTRIES * 2}."
            }

            val fields = parseFields(line)
            if (firstDataLine) {
                firstDataLine = false
                if (fields != null && isHeader(fields)) return@forEach
            }

            if (fields == null || fields.size != 2) {
                invalidLines++
                return@forEach
            }

            val wrong = fields[0].trim().lowercase(Locale.ROOT)
            val correct = fields[1].trim()
            if (!isValidPair(wrong, correct)) {
                invalidLines++
                return@forEach
            }

            if (entries.containsKey(wrong)) duplicateLines++
            entries[wrong] = correct
            require(entries.size <= MAX_ENTRIES) {
                "В файле больше $MAX_ENTRIES уникальных исправлений."
            }
        }

        return DictionaryImportPreview(entries, invalidLines, duplicateLines)
    }

    private fun parseFields(line: String): List<String>? {
        if ('\t' in line) {
            val parts = line.split('\t', limit = 3)
            return if (parts.size == 2) parts else null
        }

        val arrowIndex = line.indexOf("->")
        if (arrowIndex > 0) {
            if (line.indexOf("->", arrowIndex + 2) >= 0) return null
            return listOf(line.substring(0, arrowIndex), line.substring(arrowIndex + 2))
        }

        val csvDelimiter = detectCsvDelimiter(line)
        if (csvDelimiter != null) return parseCsvLine(line, csvDelimiter)

        val equalsIndex = line.indexOf('=')
        if (equalsIndex > 0) {
            return listOf(line.substring(0, equalsIndex), line.substring(equalsIndex + 1))
        }
        return null
    }

    private fun detectCsvDelimiter(line: String): Char? {
        var quoted = false
        var commas = 0
        var semicolons = 0
        var index = 0
        while (index < line.length) {
            val char = line[index]
            if (char == '"') {
                if (quoted && index + 1 < line.length && line[index + 1] == '"') {
                    index += 2
                    continue
                }
                quoted = !quoted
            } else if (!quoted) {
                when (char) {
                    ',' -> commas++
                    ';' -> semicolons++
                }
            }
            index++
        }
        return when {
            commas == 0 && semicolons == 0 -> null
            semicolons > commas -> ';'
            else -> ','
        }
    }

    private fun parseCsvLine(line: String, delimiter: Char): List<String>? {
        val fields = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var quoteClosed = false
        var index = 0

        while (index < line.length) {
            val char = line[index]
            when {
                char == '"' && quoted && index + 1 < line.length && line[index + 1] == '"' -> {
                    field.append('"')
                    index++
                }
                char == '"' && !quoted && field.all { it.isWhitespace() } && !quoteClosed -> { field.setLength(0); quoted = true }
                char == '"' && quoted -> {
                    quoted = false
                    quoteClosed = true
                }
                char == delimiter && !quoted -> {
                    fields += field.toString()
                    field.setLength(0)
                    quoteClosed = false
                }
                quoteClosed && !char.isWhitespace() -> return null
                else -> if (!quoteClosed || char.isWhitespace()) field.append(char)
            }
            index++
        }
        if (quoted) return null
        fields += field.toString()
        return fields.takeIf { it.size == 2 }
    }

    private fun isHeader(fields: List<String>): Boolean {
        if (fields.size != 2) return false
        val first = fields[0].trim().lowercase(Locale.ROOT)
        val second = fields[1].trim().lowercase(Locale.ROOT)
        val wrongHeaders = setOf("wrong", "typo", "incorrect", "ошибка", "опечатка", "неправильно")
        val correctHeaders = setOf("correct", "correction", "replacement", "исправление", "правильно", "замена")
        return first in wrongHeaders && second in correctHeaders
    }

    private fun isValidPair(wrong: String, correct: String): Boolean {
        if (wrong.isBlank() || correct.isBlank()) return false
        if (wrong.length > MAX_WORD_LENGTH || correct.length > MAX_REPLACEMENT_LENGTH) return false
        if (wrong == correct.lowercase(Locale.ROOT)) return false
        if (!wrong.all { it.isLetter() || it == '\'' || it == '’' || it == '-' }) return false
        if (wrong.any { it.isWhitespace() || it.isISOControl() }) return false
        if (correct.any { it.isISOControl() || it == '\u001E' || it == '\u001F' }) return false
        return correct.any(Char::isLetter)
    }
}
