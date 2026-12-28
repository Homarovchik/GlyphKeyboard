package dev.glyphboard

internal data class SymbolCategory(val title: String, val values: List<String>)

internal object SymbolCatalog {
    fun categories(context: android.content.Context): List<SymbolCategory> = listOf(
        SymbolCategory("★", GlyphPrefs.favorites(context)),
        SymbolCategory("Недавние", GlyphPrefs.recents(context)),
        SymbolCategory("Фигуры", "♡ ♥ ღ ❥ ♤ ♠ ♢ ♦ ◇ ◆ ♧ ♣ ☆ ★ ✦ ✧ ✩ ✪ ○ ● ◌ ◎ ◇ □ ■ ▫ ▪ △ ▲ ▽ ▼ ◈".split(" ")),
        SymbolCategory("Стрелки", "← ↑ → ↓ ↔ ↕ ↖ ↗ ↘ ↙ ⇐ ⇑ ⇒ ⇓ ⇔ ↩ ↪ ↵ ⟵ ⟶ ⟷ ➜ ➤".split(" ")),
        SymbolCategory("Текст", "¦ | ~ < > « » ‹ › § ¶ † ‡ © ® ™ ° … • № ※ ⁂ ‼ ⁇ ‽ _ ^ `".split(" ")),
        SymbolCategory("Матем.", "± × ÷ ≠ ≈ ≡ ≤ ≥ ∞ √ ∑ ∏ ∆ ∫ ∂ ∈ ∉ ∅ ∩ ∪ ∝ ∴ ∵".split(" ")),
        SymbolCategory("Пункт.", "! ? . , : ; … - – — _ / \\ | @ # $ % & * + = ( ) [ ] { }".split(" "))
    )
}
