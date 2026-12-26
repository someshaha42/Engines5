package com.example.framescope.caption

import java.text.Normalizer

/**
 * Meaning-preserving script converter for recognized speech and imported captions.
 * Never translates meaning into English — converts non-Latin scripts into Latin letters
 * according to the selected output mode while keeping existing Latin-script text intact.
 */
object CaptionTextTransformer {

    private val russianMap = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d",
        'е' to "e", 'ё' to "yo", 'ж' to "zh", 'з' to "z", 'и' to "i",
        'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n",
        'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t",
        'у' to "u", 'ф' to "f", 'х' to "kh", 'ц' to "ts", 'ч' to "ch",
        'ш' to "sh", 'щ' to "shch", 'ъ' to "", 'ы' to "y", 'ь' to "",
        'э' to "e", 'ю' to "yu", 'я' to "ya",
        'є' to "ye", 'і' to "i", 'ї' to "yi", 'ґ' to "g"
    )

    private val ukrainianMap = russianMap + mapOf(
        'г' to "h", 'ґ' to "g", 'е' to "e", 'є' to "ye",
        'и' to "y", 'і' to "i", 'ї' to "yi", 'й' to "i",
        'х' to "kh", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh",
        'щ' to "shch", 'ю' to "yu", 'я' to "ya", 'ь' to ""
    )

    fun transform(
        text: String,
        mode: CaptionTextOutputMode,
        languageCode: String = "en"
    ): String {
        if (text.isEmpty()) return text
        val converted = when (mode) {
            CaptionTextOutputMode.PRESERVE_ORIGINAL -> text
            CaptionTextOutputMode.PRESERVE_LATIN -> preserveLatinOnlyConvertForeign(text, languageCode)
            CaptionTextOutputMode.LANGUAGE_AWARE_ROMANIZATION -> romanize(text, languageCode, stripDiacritics = false)
            CaptionTextOutputMode.ENGLISH_ALPHABET -> toEnglishAlphabetAZ(text, languageCode)
        }
        return stripSpeechSymbols(converted, keepCombiningMarks = mode != CaptionTextOutputMode.ENGLISH_ALPHABET)
    }

    /**
     * Removes commas, full stops, quotes, dashes, and all punctuation/symbols
     * so captions display clean spoken words only.
     */
    fun stripSpeechSymbols(text: String, keepCombiningMarks: Boolean = true): String {
        if (text.isBlank()) return ""
        val sb = StringBuilder(text.length)
        var lastWasSpace = true
        for (ch in text) {
            val type = Character.getType(ch)
            when {
                // Drop apostrophes without splitting contractions (e.g., don't -> dont)
                ch == '\'' || ch == '’' || ch == '‘' -> Unit
                ch.isLetter() || ch.isDigit() -> {
                    sb.append(ch)
                    lastWasSpace = false
                }
                keepCombiningMarks && (
                    type == Character.NON_SPACING_MARK.toInt() ||
                        type == Character.COMBINING_SPACING_MARK.toInt() ||
                        ch == '\u200C' || ch == '\u200D'
                    ) -> {
                    sb.append(ch)
                    lastWasSpace = false
                }
                else -> {
                    // Treat whitespace, commas, periods, dari (।), dashes, slashes, and symbols as word separators
                    if (!lastWasSpace) {
                        sb.append(' ')
                        lastWasSpace = true
                    }
                }
            }
        }
        return sb.toString().trim()
    }

    private fun toEnglishAlphabetAZ(text: String, languageCode: String): String {
        val romanized = romanize(text, languageCode, stripDiacritics = true)
        val decomposed = Normalizer.normalize(romanized, Normalizer.Form.NFD)
        val sb = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            when {
                Character.getType(ch) == Character.NON_SPACING_MARK.toInt() -> continue
                ch.code < 128 -> sb.append(ch)
                ch == '’' || ch == '‘' -> continue
                else -> sb.append(' ')
            }
        }
        return stripSpeechSymbols(sb.toString(), keepCombiningMarks = false)
    }

    private fun preserveLatinOnlyConvertForeign(text: String, languageCode: String): String {
        // Keep every Latin word/token completely verbatim; romanize only tokens with non-Latin letters.
        val tokenRegex = Regex("(\\s+|[^\\s]+)")
        return tokenRegex.replace(text) { match ->
            val token = match.value
            if (token.isBlank()) return@replace token
            val hasNonLatinLetter = token.any { ch ->
                ch.isLetter() && ch.code >= 0x0250 && !isLatinExtended(ch)
            }
            if (hasNonLatinLetter) {
                romanize(token, languageCode, stripDiacritics = false)
            } else {
                token
            }
        }
    }

    private fun romanize(text: String, languageCode: String, stripDiacritics: Boolean): String {
        val lang = languageCode.lowercase()
        val isUkrainian = lang.startsWith("uk") || text.any { it in "іїєґІЇЄҐ" }
        val table = if (isUkrainian) ukrainianMap else russianMap

        val sb = StringBuilder(text.length * 2)
        for (i in text.indices) {
            val ch = text[i]
            val lower = ch.lowercaseChar()
            val mapped = table[lower]
            if (mapped != null) {
                val out = if (ch.isUpperCase() && mapped.isNotEmpty()) {
                    val nextIsUpper = (i + 1 < text.length && text[i + 1].isUpperCase())
                    if (nextIsUpper) mapped.uppercase()
                    else mapped.replaceFirstChar { it.uppercaseChar() }
                } else {
                    mapped
                }
                sb.append(out)
            } else {
                if (stripDiacritics && ch.code in 0x00C0..0x024F) {
                    val norm = Normalizer.normalize(ch.toString(), Normalizer.Form.NFD)
                    norm.forEach { n ->
                        if (Character.getType(n) != Character.NON_SPACING_MARK.toInt()) {
                            sb.append(n)
                        }
                    }
                } else {
                    sb.append(ch)
                }
            }
        }
        return sb.toString()
    }

    private fun isLatinExtended(ch: Char): Boolean {
        val block = Character.UnicodeBlock.of(ch)
        return block == Character.UnicodeBlock.BASIC_LATIN ||
            block == Character.UnicodeBlock.LATIN_1_SUPPLEMENT ||
            block == Character.UnicodeBlock.LATIN_EXTENDED_A ||
            block == Character.UnicodeBlock.LATIN_EXTENDED_B ||
            block == Character.UnicodeBlock.LATIN_EXTENDED_ADDITIONAL
    }

    fun detectScriptLanguageHint(text: String, modelLanguages: List<String> = emptyList()): String {
        val hasUkSpecific = text.any { it in "іїєґІЇЄҐ" }
        if (hasUkSpecific) return "uk"
        val hasCyrillic = text.any { it in '\u0400'..'\u04FF' }
        if (hasCyrillic) {
            return if (modelLanguages.any { it.startsWith("uk") } &&
                !modelLanguages.any { it.startsWith("ru") }
            ) "uk" else "ru"
        }
        return "en"
    }
}
