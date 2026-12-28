package dev.glyphboard

import android.content.Context
import java.util.Locale

/** Small offline typo dictionary. No text is uploaded or learned from other apps. */
internal object LocalDictionary {
    private val builtIn = mapOf(
        // Russian
        "превет" to "привет",
        "привт" to "привет",
        "спосибо" to "спасибо",
        "спасиба" to "спасибо",
        "пожалста" to "пожалуйста",
        "пожалуста" to "пожалуйста",
        "севодня" to "сегодня",
        "сегоня" to "сегодня",
        "завтро" to "завтра",
        "канешно" to "конечно",
        "конешно" to "конечно",
        "вообщем" to "в общем",
        "извени" to "извини",
        "извените" to "извините",
        "чтоли" to "что ли",
        "впринципе" to "в принципе",
        "вобщем" to "в общем",
        "потомучто" to "потому что",
        "потаму" to "потому",
        "кароче" to "короче",
        "кароч" to "короче",
        "незнаю" to "не знаю",
        "зделать" to "сделать",
        "потомушто" to "потому что",
        "воизбежание" to "во избежание",
        // English
        "teh" to "the",
        "hte" to "the",
        "adn" to "and",
        "taht" to "that",
        "thier" to "their",
        "becuase" to "because",
        "becasue" to "because",
        "recieve" to "receive",
        "acheive" to "achieve",
        "definately" to "definitely",
        "seperate" to "separate",
        "occured" to "occurred",
        "untill" to "until",
        "wich" to "which",
        "agian" to "again",
        "freind" to "friend",
        "wierd" to "weird",
        "thats" to "that's",
        "dont" to "don't",
        "doesnt" to "doesn't",
        "cant" to "can't",
        "wont" to "won't"
    )

    val builtInCount: Int get() = builtIn.size

    fun correction(context: Context, word: String): String? {
        val normalized = word.lowercase(Locale.ROOT)
        val replacement = GlyphPrefs.customCorrections(context)[normalized] ?: builtIn[normalized] ?: return null
        if (word.isEmpty()) return null
        return when {
            word.all { it.isUpperCase() } -> replacement.uppercase(Locale.ROOT)
            word.first().isUpperCase() -> replacement.replaceFirstChar { it.titlecase(Locale.ROOT) }
            else -> replacement
        }
    }
}
