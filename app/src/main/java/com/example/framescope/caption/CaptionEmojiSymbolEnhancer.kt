package com.example.framescope.caption

import java.util.Locale

/**
 * Enhances captions according to the selected [CaptionGenerationMode] and [CaptionWordStyle].
 *
 * Rules:
 * - In [CaptionGenerationMode.TEXT_AND_NUMBERS]: plain letters & numbers only (no emojis, no symbols).
 * - In [CaptionGenerationMode.TEXT_NUMBERS_EMOJI_SYMBOL]:
 *     * Allowed symbols ONLY: '$', '?', '!' (never comma, period/dandi, hyphen, etc.).
 *     * Never replaces the spoken word — appends symbol/emoji directly adjacent with NO space.
 *     * Adds symbol/emoji only when spoken word cues or original ASR cues match.
 * - [CaptionWordStyle] applies consistently across canvas preview, MP4 export, and paragraph view.
 */
object CaptionEmojiSymbolEnhancer {

    private val allowedSymbols = setOf('$', '?', '!')

    private val currencyCueWords = setOf(
        "dollar", "dollars", "usd", "buck", "bucks", "money", "cash", "price",
        "cost", "costs", "worth", "paid", "pay", "payment", "profit", "income",
        "salary", "budget", "billion", "million", "thousand", "rich", "wealth",
        "expense", "rent", "discount", "sale", "deal", "bank", "revenue"
    )

    private val questionStartWords = setOf(
        "what", "whats", "why", "how", "hows", "where", "wheres", "when", "whens",
        "who", "whos", "whom", "whose", "which", "can", "could", "would", "should",
        "do", "does", "did", "is", "are", "was", "were", "will", "wont", "have", "has"
    )

    private val exclamationCueWords = setOf(
        "wow", "amazing", "awesome", "omg", "boom", "hey", "stop", "yay", "bravo",
        "congrats", "congratulations", "incredible", "unbelievable", "perfect",
        "hurray", "hooray", "alert", "warning", "danger", "urgent", "crazy",
        "insane", "epic", "finally", "bingo", "yes", "yeah", "woah", "whoa"
    )

    private val wordEmojiMap: Map<String, String> = mapOf(
        // Emotions & reactions
        "love" to "❤️", "heart" to "❤️", "lovely" to "❤️", "adore" to "❤️",
        "happy" to "😊", "joy" to "😊", "glad" to "😊", "cheerful" to "😊",
        "smile" to "😄", "smiling" to "😄", "grin" to "😁",
        "laugh" to "😂", "laughing" to "😂", "funny" to "😂", "hilarious" to "😂", "lol" to "😂", "haha" to "😂",
        "sad" to "😢", "cry" to "😢", "crying" to "😭", "tears" to "😭", "unhappy" to "😢",
        "angry" to "😡", "mad" to "😠", "rage" to "😡", "furious" to "😡",
        "wow" to "🤩", "amazing" to "🤩", "incredible" to "🤩", "awesome" to "🤩", "omg" to "😱",
        "shock" to "🤯", "shocked" to "🤯", "mindblown" to "🤯", "crazy" to "🤯", "insane" to "🤯",
        "cool" to "😎", "chill" to "😎", "stylish" to "😎", "boss" to "😎",
        "sleep" to "😴", "sleepy" to "😴", "tired" to "😴", "nap" to "😴",
        "sick" to "🤒", "ill" to "🤒", "fever" to "🤒",
        "kiss" to "😘", "hug" to "🤗", "cute" to "🥰",
        "think" to "🤔", "thinking" to "🤔", "wonder" to "🤔",
        "pray" to "🙏", "thanks" to "🙏", "thank" to "🙏", "please" to "🙏", "blessed" to "🙏",

        // Money & business
        "money" to "💰", "cash" to "💵", "dollar" to "💵", "dollars" to "💵",
        "usd" to "💵", "buck" to "💵", "bucks" to "💵", "rich" to "🤑",
        "wealth" to "💰", "profit" to "📈", "growth" to "📈", "grow" to "📈",
        "loss" to "📉", "crash" to "📉", "drop" to "📉",
        "bank" to "🏦", "coin" to "🪙", "gold" to "🪙", "diamond" to "💎", "gem" to "💎",
        "work" to "💼", "job" to "💼", "office" to "💼", "business" to "💼", "career" to "💼",

        // Energy, hype & symbols
        "fire" to "🔥", "flame" to "🔥", "hot" to "🔥", "lit" to "🔥", "burn" to "🔥",
        "boom" to "💥", "explode" to "💥", "bang" to "💥", "blast" to "💥",
        "rocket" to "🚀", "launch" to "🚀", "boost" to "🚀", "skyrocket" to "🚀",
        "star" to "⭐", "stars" to "⭐", "spark" to "✨", "sparkle" to "✨", "magic" to "✨", "shine" to "✨",
        "energy" to "⚡", "power" to "⚡", "electric" to "⚡", "lightning" to "⚡", "fast" to "⚡",
        "hundred" to "💯", "perfect" to "💯",
        "win" to "🏆", "winner" to "🏆", "winning" to "🏆", "champion" to "🏆", "trophy" to "🏆", "award" to "🏆",
        "king" to "👑", "queen" to "👑", "crown" to "👑",
        "party" to "🎉", "celebrate" to "🎉", "birthday" to "🎂", "congrats" to "🎉", "congratulations" to "🎉",
        "target" to "🎯", "goal" to "🎯", "focus" to "🎯",
        "idea" to "💡", "bulb" to "💡", "smart" to "💡", "tip" to "💡", "brain" to "🧠",
        "check" to "✅", "done" to "✅", "correct" to "✅", "yes" to "✅", "success" to "✅",
        "wrong" to "❌", "error" to "❌", "fail" to "❌", "no" to "❌", "stop" to "🛑",
        "warning" to "⚠️", "alert" to "⚠️", "danger" to "⚠️", "careful" to "⚠️",
        "question" to "❓", "exclamation" to "❗",

        // Gestures & body
        "clap" to "👏", "applause" to "👏", "bravo" to "👏",
        "thumbs" to "👍", "like" to "👍", "good" to "👍", "great" to "👍", "nice" to "👍",
        "ok" to "👌", "okay" to "👌",
        "strong" to "💪", "muscle" to "💪", "gym" to "💪", "workout" to "💪", "fitness" to "💪",
        "eyes" to "👀", "look" to "👀", "see" to "👀", "watch" to "👀",
        "hello" to "👋", "hi" to "👋", "hey" to "👋", "bye" to "👋", "wave" to "👋",
        "hand" to "✋", "run" to "🏃", "running" to "🏃",

        // Tech & media
        "phone" to "📱", "mobile" to "📱", "call" to "📞",
        "camera" to "📷", "photo" to "📷", "picture" to "🖼️",
        "video" to "🎬", "movie" to "🎬", "film" to "🎬", "cinema" to "🎬",
        "music" to "🎵", "song" to "🎶", "sing" to "🎤", "mic" to "🎤", "microphone" to "🎤", "podcast" to "🎙️",
        "audio" to "🎧", "sound" to "🔊", "headphones" to "🎧", "listen" to "🎧",
        "computer" to "💻", "laptop" to "💻", "code" to "💻", "coding" to "💻", "tech" to "💻",
        "game" to "🎮", "gaming" to "🎮", "play" to "🎮", "player" to "🎮",
        "bell" to "🔔", "subscribe" to "🔔", "notify" to "🔔",
        "link" to "🔗", "share" to "🔗", "search" to "🔍", "find" to "🔍",
        "lock" to "🔒", "safe" to "🔒", "secure" to "🔒", "secret" to "🔒", "private" to "🔒",
        "key" to "🔑", "unlock" to "🔓", "shield" to "🛡️", "protect" to "🛡️",
        "email" to "📧", "mail" to "📧", "message" to "💬", "chat" to "💬",
        "write" to "📝", "note" to "📝", "pen" to "🖊️", "book" to "📚", "read" to "📖", "study" to "📚", "learn" to "📚", "school" to "🏫",

        // Time, travel, nature & food
        "time" to "⏰", "clock" to "🕒", "hour" to "⏰", "minute" to "⏱️", "calendar" to "📅", "today" to "📅", "tomorrow" to "📅",
        "sun" to "☀️", "sunny" to "☀️", "summer" to "☀️", "morning" to "🌅",
        "moon" to "🌙", "night" to "🌙",
        "rain" to "🌧️", "storm" to "⛈️", "water" to "💧", "snow" to "❄️", "cold" to "🥶", "ice" to "🧊",
        "world" to "🌍", "earth" to "🌍", "global" to "🌍",
        "tree" to "🌳", "forest" to "🌲", "nature" to "🌿", "green" to "🌿", "flower" to "🌸", "rose" to "🌹",
        "home" to "🏠", "house" to "🏠",
        "car" to "🚗", "drive" to "🚗", "road" to "🛣️",
        "plane" to "✈️", "fly" to "✈️", "flight" to "✈️", "travel" to "✈️", "trip" to "🧳",
        "train" to "🚆", "bike" to "🚲", "bicycle" to "🚲", "boat" to "🚢", "ship" to "🚢",
        "food" to "🍔", "burger" to "🍔", "eat" to "🍽️", "hungry" to "😋", "pizza" to "🍕",
        "coffee" to "☕", "tea" to "🍵", "cake" to "🍰", "drink" to "🥤",
        "gift" to "🎁", "present" to "🎁", "bonus" to "🎁", "free" to "🎁",
        "dog" to "🐶", "puppy" to "🐶", "cat" to "🐱", "kitty" to "🐱",
        "flag" to "🚩", "health" to "🏥", "doctor" to "🩺", "smileface" to "😊"
    )

    private val pauseEmojis = listOf("⏸️", "✨", "💭", "💫")

    fun pauseEmoji(pauseIndex: Int): String = pauseEmojis[pauseIndex.coerceAtLeast(0) % pauseEmojis.size]

    /**
     * Strips every punctuation/symbol character EXCEPT letters, digits, whitespace,
     * and (when [allowCoreSymbolsAndEmoji] is true) strictly '$', '?', '!' and emojis.
     * Commas, periods/dandis (.), hyphens (-), colons, quotes, etc. are always removed.
     */
    fun stripDisallowedSymbols(
        text: String,
        allowCoreSymbolsAndEmoji: Boolean
    ): String {
        if (text.isBlank()) return ""
        val sb = StringBuilder(text.length)
        var lastWasSpace = true
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            val isApostrophe = cp == '\''.code || cp == '’'.code || cp == '‘'.code
            val isLetterOrDigit = Character.isLetterOrDigit(cp)
            val isAllowedSym = allowCoreSymbolsAndEmoji && cp < 128 && cp.toChar() in allowedSymbols
            val isEmoji = allowCoreSymbolsAndEmoji && isEmojiCodePoint(cp)
            val isJoinerOrVarSel = allowCoreSymbolsAndEmoji && (cp == 0x200D || cp == 0xFE0F || cp == 0xFE0E)

            when {
                isApostrophe -> Unit // keep contractions together: don't -> dont
                isLetterOrDigit || isAllowedSym || isEmoji || isJoinerOrVarSel -> {
                    sb.appendCodePoint(cp)
                    lastWasSpace = false
                }
                else -> {
                    if (!lastWasSpace) {
                        sb.append(' ')
                        lastWasSpace = true
                    }
                }
            }
            i += charCount
        }
        return sb.toString().trim()
    }

    /**
     * Preserves ONLY '$', '?', '!' cues from raw Whisper/ASR output when saving cue metadata,
     * stripping commas, periods/dandis, hyphens, and all other punctuation.
     */
    fun cleanAsrKeepingCueSymbols(raw: String): String {
        if (raw.isBlank()) return ""
        val noTags = raw.replace(Regex("""(\[[^\]]*\]|\([^)]*\))"""), " ")
        val sb = StringBuilder(noTags.length)
        var lastWasSpace = true
        for (ch in noTags) {
            when {
                ch == '\'' || ch == '’' || ch == '‘' -> Unit
                ch.isLetterOrDigit() -> {
                    sb.append(ch)
                    lastWasSpace = false
                }
                ch in allowedSymbols -> {
                    // Attach '$', '?', '!' directly onto adjacent token with no leading space
                    if (ch == '$' && lastWasSpace) {
                        sb.append('$')
                        lastWasSpace = false
                    } else {
                        sb.append(ch)
                        lastWasSpace = false
                    }
                }
                else -> {
                    if (!lastWasSpace) {
                        sb.append(' ')
                        lastWasSpace = true
                    }
                }
            }
        }
        return sb.toString().trim()
    }

    /**
     * Formats a single spoken word according to [mode] and [wordStyle].
     * Never replaces the spoken word — symbols ('$', '?', '!') and emojis attach
     * directly beside the word with zero space in between.
     */
    fun formatWordForDisplay(
        wordText: String,
        rawCueText: String = "",
        mode: CaptionGenerationMode,
        wordStyle: CaptionWordStyle,
        isFirstWordInSegment: Boolean,
        isLastWordInSegment: Boolean,
        segmentFirstWordLower: String
    ): String {
        val base = stripDisallowedSymbols(wordText, allowCoreSymbolsAndEmoji = (mode == CaptionGenerationMode.TEXT_NUMBERS_EMOJI_SYMBOL))
        if (base.isEmpty()) return ""

        val styled = applyWordStyle(
            text = base,
            style = wordStyle,
            isFirstWordInSentence = isFirstWordInSegment
        )

        if (mode == CaptionGenerationMode.TEXT_AND_NUMBERS) {
            return styled
        }

        // TEXT_NUMBERS_EMOJI_SYMBOL: attach '$', '?', '!' and/or matching emoji directly with NO space
        val lowerAlpha = base.lowercase(Locale.US).filter { it.isLetterOrDigit() }
        val cueLower = rawCueText.lowercase(Locale.US)

        val suffix = StringBuilder()

        // 1. Dollar symbol '$' (if cue in raw ASR or currency spoken cue)
        val hasDollarAlready = styled.contains('$')
        val needsDollar = !hasDollarAlready && (
            cueLower.contains('$') ||
                lowerAlpha in currencyCueWords
            )
        if (needsDollar) suffix.append('$')

        // 2. Question mark '?' (if cue in raw ASR, or question segment end, or word "question")
        val hasQuestionAlready = styled.contains('?')
        val isQuestionSegment = cueLower.contains('?') || segmentFirstWordLower in questionStartWords
        val needsQuestion = !hasQuestionAlready && (
            cueLower.contains('?') ||
                (isLastWordInSegment && isQuestionSegment) ||
                lowerAlpha == "question"
            )
        if (needsQuestion) suffix.append('?')

        // 3. Exclamation mark '!' (if cue in raw ASR or exclamation cue word)
        val hasExclAlready = styled.contains('!')
        val needsExcl = !hasExclAlready && !needsQuestion && (
            cueLower.contains('!') ||
                lowerAlpha in exclamationCueWords ||
                lowerAlpha == "exclamation"
            )
        if (needsExcl) suffix.append('!')

        // 4. Emoji beside word (NO space, NEVER replaces the word)
        val hasEmojiAlready = containsEmoji(styled)
        if (!hasEmojiAlready) {
            val matchedEmoji = wordEmojiMap[lowerAlpha]
            if (matchedEmoji != null) {
                suffix.append(matchedEmoji)
            }
        }

        return styled + suffix.toString()
    }

    /**
     * Applies one of the 4 Word Styles:
     * - [CaptionWordStyle.SENTENCE_CASE] ("Aa aa")
     * - [CaptionWordStyle.TITLE_CASE] ("Aa Aa")
     * - [CaptionWordStyle.LOWERCASE] ("aa aa")
     * - [CaptionWordStyle.UPPERCASE] ("AA AA")
     */
    fun applyWordStyle(
        text: String,
        style: CaptionWordStyle,
        isFirstWordInSentence: Boolean = false
    ): String {
        if (text.isEmpty()) return text
        return when (style) {
            CaptionWordStyle.UPPERCASE -> text.uppercase(Locale.US)
            CaptionWordStyle.LOWERCASE -> text.lowercase(Locale.US)
            CaptionWordStyle.TITLE_CASE -> capitalizeFirstLetterOnly(text)
            CaptionWordStyle.SENTENCE_CASE -> {
                if (isFirstWordInSentence) capitalizeFirstLetterOnly(text)
                else text.lowercase(Locale.US)
            }
        }
    }

    private fun capitalizeFirstLetterOnly(word: String): String {
        val lower = word.lowercase(Locale.US)
        val sb = StringBuilder(lower.length)
        var capitalized = false
        for (ch in lower) {
            if (!capitalized && ch.isLetter()) {
                sb.append(ch.uppercaseChar())
                capitalized = true
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun containsEmoji(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isEmojiCodePoint(cp)) return true
            i += Character.charCount(cp)
        }
        return false
    }

    private fun isEmojiCodePoint(cp: Int): Boolean {
        return cp in 0x1F300..0x1FAFF ||
            cp in 0x2600..0x27BF ||
            cp in 0x2300..0x23FF ||
            cp in 0x2B00..0x2BFF ||
            cp == 0x203C || cp == 0x2049 || cp == 0x2764
    }
}
