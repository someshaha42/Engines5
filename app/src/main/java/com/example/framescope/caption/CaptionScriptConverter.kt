package com.example.framescope.caption

import java.text.Normalizer
import java.util.Locale

/**
 * 100% offline phonetic script transliterator across English (Latin A–Z),
 * Hindi (Devanagari), and Bengali (Bangla).
 *
 * Guarantees that whatever language the user selects in the Language tab:
 * - ENGLISH -> ALL spoken Hindi / Bengali / English words are written in English (Latin) letters.
 * - HINDI   -> ALL spoken English / Bengali / Hindi words are written in Hindi (Devanagari) script.
 * - BENGALI -> ALL spoken English / Hindi / Bengali words are written in Bengali (Bangla) script.
 */
object CaptionScriptConverter {

    fun enforceTargetScript(text: String, target: CaptionTargetLanguage): String {
        if (text.isBlank()) return text
        return when (target) {
            CaptionTargetLanguage.ENGLISH -> toLatinEnglish(text)
            CaptionTargetLanguage.HINDI -> toDevanagariHindi(text)
            CaptionTargetLanguage.BENGALI -> toBengaliBangla(text)
        }
    }

    private fun isDevanagari(ch: Char): Boolean = ch.code in 0x0900..0x097F
    private fun isBengali(ch: Char): Boolean = ch.code in 0x0980..0x09FF
    private fun isLatinLetter(ch: Char): Boolean = (ch in 'A'..'Z') || (ch in 'a'..'z')

    private fun mapWords(text: String, convertToken: (String) -> String): String {
        val sb = StringBuilder(text.length * 2)
        var i = 0
        val n = text.length
        while (i < n) {
            val ch = text[i]
            if (ch.isWhitespace()) {
                sb.append(ch)
                i++
            } else {
                val start = i
                while (i < n && !text[i].isWhitespace()) i++
                sb.append(convertToken(text.substring(start, i)))
            }
        }
        return sb.toString()
    }

    // =========================================================================
    // 1. TARGET: ENGLISH (Latin A–Z)
    // =========================================================================

    private fun toLatinEnglish(text: String): String = mapWords(text) { token ->
        val out = when {
            token.any(::isDevanagari) -> devanagariWordToLatin(token)
            token.any(::isBengali) -> bengaliWordToLatin(token)
            else -> token
        }
        val decomposed = Normalizer.normalize(out, Normalizer.Form.NFD)
        buildString(decomposed.length) {
            for (c in decomposed) {
                when {
                    Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> Unit
                    c.code < 128 -> append(c)
                    isDevanagari(c) || isBengali(c) -> Unit
                    else -> append(c)
                }
            }
        }
    }

    private val devaIndepVowelsLatin = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee",
        'उ' to "u", 'ऊ' to "oo", 'ऋ' to "ri", 'ए' to "e",
        'ऐ' to "ai", 'ओ' to "o", 'औ' to "au", 'ऍ' to "e", 'ऑ' to "o"
    )

    private val devaMatrasLatin = mapOf(
        'ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u",
        'ू' to "oo", 'ृ' to "ri", 'े' to "e", 'ै' to "ai",
        'ो' to "o", 'ौ' to "au", 'ॅ' to "e", 'ॉ' to "o"
    )

    private val devaConsonantsLatin = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "ng",
        'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "ny",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ल' to "l", 'ळ' to "l", 'व' to "v",
        'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
        'क़' to "q", 'ख़' to "kh", 'ग़' to "gh", 'ज़' to "z",
        'ड़' to "r", 'ढ़' to "rh", 'फ़' to "f", 'य़' to "y"
    )

    private val devaNuktaOverrides = mapOf(
        'क' to "q", 'ख' to "kh", 'ग' to "gh", 'ज' to "z",
        'ड' to "r", 'ढ' to "rh", 'फ' to "f", 'य' to "y"
    )

    private val devaDigitsLatin = mapOf(
        '०' to '0', '१' to '1', '२' to '2', '३' to '3', '४' to '4',
        '५' to '5', '६' to '6', '७' to '7', '८' to '8', '९' to '9'
    )

    private fun devanagariWordToLatin(word: String): String {
        val sb = StringBuilder(word.length * 2)
        val n = word.length
        var i = 0
        while (i < n) {
            val ch = word[i]
            val digit = devaDigitsLatin[ch]
            if (digit != null) {
                sb.append(digit); i++; continue
            }
            val indep = devaIndepVowelsLatin[ch]
            if (indep != null) {
                sb.append(indep); i++; continue
            }
            if (ch == 'ं' || ch == 'ँ') {
                val nextCons = if (i + 1 < n) word[i + 1] else ' '
                sb.append(if (nextCons in "पफबभम") "m" else "n")
                i++; continue
            }
            if (ch == 'ः') { sb.append('h'); i++; continue }
            if (ch == '्' || ch == '़') { i++; continue }

            val base = devaConsonantsLatin[ch]
            if (base != null) {
                var j = i + 1
                var consText = base
                if (j < n && word[j] == '़') {
                    consText = devaNuktaOverrides[ch] ?: base
                    j++
                }
                sb.append(consText)
                val next = if (j < n) word[j] else '\u0000'
                val matra = devaMatrasLatin[next]
                when {
                    next == '्' -> i = j + 1
                    matra != null -> {
                        sb.append(matra)
                        i = j + 1
                    }
                    j < n -> {
                        // Keep inherent 'a' when followed by another letter inside the word
                        val isEndOrNasalEnd = (j == n - 1 && (next == 'ं' || next == 'ँ'))
                        if (!isEndOrNasalEnd || sb.length <= 2) {
                            if (devaConsonantsLatin.containsKey(next) || next == 'ं' || next == 'ँ') {
                                sb.append('a')
                            }
                        }
                        i = j
                    }
                    else -> {
                        // Word-final schwa deletion in Hindi (e.g., दोस्त -> dost, भारत -> bharat)
                        i = j
                    }
                }
                continue
            }
            val strayMatra = devaMatrasLatin[ch]
            if (strayMatra != null) {
                sb.append(strayMatra); i++; continue
            }
            if (ch.code < 128) sb.append(ch)
            i++
        }
        return sb.toString()
    }

    private val bnIndepVowelsLatin = mapOf(
        'অ' to "o", 'আ' to "a", 'ই' to "i", 'ঈ' to "i",
        'উ' to "u", 'ঊ' to "u", 'ঋ' to "ri", 'এ' to "e",
        'ঐ' to "oi", 'ও' to "o", 'ঔ' to "ou"
    )

    private val bnMatrasLatin = mapOf(
        'া' to "a", 'ি' to "i", 'ী' to "i", 'ু' to "u",
        'ূ' to "u", 'ৃ' to "ri", 'ে' to "e", 'ৈ' to "oi",
        'ো' to "o", 'ৌ' to "ou"
    )

    private val bnConsonantsLatin = mapOf(
        'ক' to "k", 'খ' to "kh", 'গ' to "g", 'ঘ' to "gh", 'ঙ' to "ng",
        'চ' to "ch", 'ছ' to "chh", 'জ' to "j", 'ঝ' to "jh", 'ঞ' to "n",
        'ট' to "t", 'ঠ' to "th", 'ড' to "d", 'ঢ' to "dh", 'ণ' to "n",
        'ত' to "t", 'থ' to "th", 'দ' to "d", 'ধ' to "dh", 'ন' to "n",
        'প' to "p", 'ফ' to "ph", 'ব' to "b", 'ভ' to "bh", 'ম' to "m",
        'য' to "j", 'র' to "r", 'ল' to "l", 'শ' to "sh", 'ষ' to "sh",
        'স' to "s", 'হ' to "h", 'ড়' to "r", 'ঢ়' to "rh", 'য়' to "y",
        'ৎ' to "t"
    )

    private val bnNuktaOverrides = mapOf('ড' to "r", 'ঢ' to "rh", 'য' to "y")

    private val bnDigitsLatin = mapOf(
        '০' to '0', '১' to '1', '২' to '2', '৩' to '3', '৪' to '4',
        '৫' to '5', '৬' to '6', '৭' to '7', '৮' to '8', '৯' to '9'
    )

    private fun bengaliWordToLatin(word: String): String {
        val sb = StringBuilder(word.length * 2)
        val n = word.length
        var i = 0
        while (i < n) {
            val ch = word[i]
            val digit = bnDigitsLatin[ch]
            if (digit != null) {
                sb.append(digit); i++; continue
            }
            val indep = bnIndepVowelsLatin[ch]
            if (indep != null) {
                sb.append(indep); i++; continue
            }
            when (ch) {
                'ং' -> { sb.append("ng"); i++; continue }
                'ঁ' -> { sb.append("n"); i++; continue }
                'ঃ' -> { sb.append("h"); i++; continue }
                '্', '়', '\u200C', '\u200D' -> { i++; continue }
            }
            val base = bnConsonantsLatin[ch]
            if (base != null) {
                var j = i + 1
                var consText = base
                if (j < n && word[j] == '়') {
                    consText = bnNuktaOverrides[ch] ?: base
                    j++
                }
                sb.append(consText)
                val next = if (j < n) word[j] else '\u0000'
                val matra = bnMatrasLatin[next]
                when {
                    next == '্' -> i = j + 1
                    matra != null -> {
                        sb.append(matra)
                        i = j + 1
                    }
                    ch == 'ৎ' -> i = j
                    j < n && bnConsonantsLatin.containsKey(next) -> {
                        sb.append('o')
                        i = j
                    }
                    j < n && (next == 'ং' || next == 'ঁ') -> {
                        sb.append('o')
                        i = j
                    }
                    else -> i = j
                }
                continue
            }
            val strayMatra = bnMatrasLatin[ch]
            if (strayMatra != null) {
                sb.append(strayMatra); i++; continue
            }
            if (ch.code < 128) sb.append(ch)
            i++
        }
        return sb.toString()
    }

    // =========================================================================
    // 2. TARGET: HINDI (Devanagari)
    // =========================================================================

    private fun toDevanagariHindi(text: String): String = mapWords(text) { token ->
        when {
            token.any(::isBengali) -> bengaliToDevanagari(token)
            token.any(::isLatinLetter) -> latinWordToDevanagari(token)
            else -> token
        }
    }

    private fun bengaliToDevanagari(word: String): String {
        val sb = StringBuilder(word.length)
        for (ch in word) {
            val mapped = when (ch) {
                'অ' -> "अ"
                'আ' -> "आ"
                'ই' -> "इ"
                'ঈ' -> "ई"
                'উ' -> "उ"
                'ঊ' -> "ऊ"
                'ঋ' -> "ऋ"
                'এ' -> "ए"
                'ঐ' -> "ऐ"
                'ও' -> "ओ"
                'ঔ' -> "औ"
                'া' -> "ा"
                'ি' -> "ि"
                'ী' -> "ी"
                'ু' -> "ु"
                'ূ' -> "ू"
                'ৃ' -> "ृ"
                'ে' -> "े"
                'ৈ' -> "ै"
                'ো' -> "ो"
                'ৌ' -> "ौ"
                '্' -> "्"
                'ং' -> "ं"
                'ঁ' -> "ँ"
                'ঃ' -> "ः"
                '়' -> "़"
                'ৎ' -> "त्"
                'ক' -> "क"
                'খ' -> "ख"
                'গ' -> "ग"
                'ঘ' -> "घ"
                'ঙ' -> "ङ"
                'চ' -> "च"
                'ছ' -> "छ"
                'জ' -> "ज"
                'ঝ' -> "झ"
                'ঞ' -> "ञ"
                'ট' -> "ट"
                'ঠ' -> "ठ"
                'ড' -> "ड"
                'ঢ' -> "ढ"
                'ণ' -> "ण"
                'ত' -> "त"
                'থ' -> "थ"
                'দ' -> "द"
                'ধ' -> "ध"
                'ন' -> "न"
                'প' -> "प"
                'ফ' -> "फ"
                'ব' -> "ब"
                'ভ' -> "भ"
                'ম' -> "म"
                'য' -> "य"
                'র' -> "र"
                'ল' -> "ल"
                'শ' -> "श"
                'ষ' -> "ष"
                'স' -> "स"
                'হ' -> "ह"
                'ড়' -> "ड़"
                'ঢ়' -> "ढ़"
                'য়' -> "य"
                '০' -> "0"; '১' -> "1"; '২' -> "2"; '৩' -> "3"; '৪' -> "4"
                '৫' -> "5"; '৬' -> "6"; '৭' -> "7"; '৮' -> "8"; '৯' -> "9"
                '\u200C', '\u200D' -> ""
                else -> ch.toString()
            }
            sb.append(mapped)
        }
        return sb.toString()
    }

    private val commonEnglishToHindi = mapOf(
        "i" to "आई", "me" to "मी", "my" to "माय", "you" to "यू", "your" to "योर",
        "we" to "वी", "our" to "आवर", "they" to "दे", "them" to "देम", "he" to "ही",
        "she" to "शी", "it" to "इट", "is" to "इज", "am" to "एम", "are" to "आर",
        "was" to "वाज", "were" to "वर", "be" to "बी", "been" to "बीन", "the" to "द",
        "a" to "अ", "an" to "एन", "and" to "एंड", "or" to "और", "but" to "बट",
        "in" to "इन", "on" to "ऑन", "at" to "एट", "to" to "टू", "for" to "फॉर",
        "of" to "ऑफ", "with" to "विथ", "from" to "फ्रॉम", "this" to "दिस", "that" to "दैट",
        "what" to "व्हाट", "who" to "हू", "how" to "हाउ", "why" to "व्हाय", "where" to "व्हेयर",
        "when" to "व्हेन", "here" to "हियर", "there" to "देयर", "now" to "नाउ", "today" to "टुडे",
        "tomorrow" to "टुमारो", "yes" to "यस", "no" to "नो", "not" to "नॉट", "ok" to "ओके",
        "okay" to "ओके", "hello" to "हेलो", "hi" to "हाय", "hey" to "हे", "bye" to "बाय",
        "thank" to "थैंक", "thanks" to "थैंक्स", "please" to "प्लीज", "sorry" to "सॉरी",
        "welcome" to "वेलकम", "good" to "गुड", "great" to "ग्रेट", "best" to "बेस्ट",
        "nice" to "नाइस", "love" to "लव", "like" to "लाइक", "share" to "शेयर",
        "subscribe" to "सब्सक्राइब", "comment" to "कमेंट", "channel" to "चैनल",
        "video" to "वीडियो", "videos" to "वीडियोज", "watch" to "वॉच", "watching" to "वाचिंग",
        "friend" to "फ्रेंड", "friends" to "फ्रेंड्स", "guys" to "गाइज", "brother" to "ब्रदर",
        "sister" to "सिस्टर", "name" to "नेम", "time" to "टाइम", "life" to "लाइफ",
        "world" to "वर्ल्ड", "money" to "मनी", "water" to "वाटर", "phone" to "फोन",
        "app" to "ऐप", "camera" to "कैमरा", "caption" to "कैप्शन", "captions" to "कैप्शन्स",
        "edit" to "एडिट", "music" to "म्यूजिक", "style" to "स्टाइल", "font" to "फॉन्ट",
        "text" to "टेक्स्ट", "voice" to "वॉइस", "make" to "मेक", "new" to "न्यू",
        "open" to "ओपन", "start" to "स्टार्ट", "stop" to "स्टॉप", "play" to "प्ले",
        "can" to "कैन", "will" to "विल", "do" to "डू", "did" to "डिड", "have" to "हैव",
        "has" to "हैज", "go" to "गो", "going" to "गोइंग", "come" to "कम", "see" to "सी",
        "look" to "लुक", "very" to "वेरी", "much" to "मच", "more" to "मोर", "all" to "ऑल",
        "one" to "वन", "two" to "टू", "three" to "थ्री", "four" to "फोर", "five" to "फाइव",
        "english" to "इंग्लिश", "hindi" to "हिंदी", "bengali" to "बंगाली", "bangla" to "बांग्ला"
    )

    private fun latinWordToDevanagari(word: String): String {
        val lower = word.lowercase(Locale.US)
        commonEnglishToHindi[lower]?.let { return it }
        return latinPhoneticToIndic(
            word = lower,
            indepVowel = { v ->
                when (v) {
                    "aa" -> "आ"; "ee" -> "ई"; "oo" -> "ऊ"; "ai" -> "ऐ"; "ei" -> "ऐ"
                    "au" -> "औ"; "ou" -> "औ"; "a" -> "अ"; "e" -> "ए"; "i" -> "इ"
                    "o" -> "ओ"; "u" -> "उ"; else -> v
                }
            },
            matra = { v ->
                when (v) {
                    "aa" -> "ा"; "ee" -> "ी"; "oo" -> "ू"; "ai" -> "ै"; "ei" -> "ै"
                    "au" -> "ौ"; "ou" -> "ौ"; "a" -> "ा"; "e" -> "े"; "i" -> "ि"
                    "o" -> "ो"; "u" -> "ु"; else -> ""
                }
            },
            consonant = { c ->
                when (c) {
                    "chh" -> "छ"; "ksh" -> "क्ष"; "sh" -> "श"; "ch" -> "च"
                    "kh" -> "ख"; "gh" -> "घ"; "jh" -> "झ"; "th" -> "थ"
                    "dh" -> "ध"; "ph" -> "फ"; "bh" -> "भ"; "ng" -> "ंग"
                    "k" -> "क"; "c" -> "क"; "q" -> "क"; "g" -> "ग"; "j" -> "ज"
                    "t" -> "त"; "d" -> "द"; "n" -> "न"; "p" -> "प"; "f" -> "फ"
                    "b" -> "ब"; "m" -> "म"; "y" -> "य"; "r" -> "र"; "l" -> "ल"
                    "v" -> "व"; "w" -> "व"; "s" -> "स"; "z" -> "ज"; "h" -> "ह"
                    "x" -> "क्स"; else -> c
                }
            },
            virama = "्"
        )
    }

    // =========================================================================
    // 3. TARGET: BENGALI (Bangla)
    // =========================================================================

    private fun toBengaliBangla(text: String): String = mapWords(text) { token ->
        when {
            token.any(::isDevanagari) -> devanagariToBengali(token)
            token.any(::isLatinLetter) -> latinWordToBengali(token)
            else -> token
        }
    }

    private fun devanagariToBengali(word: String): String {
        val sb = StringBuilder(word.length)
        for (ch in word) {
            val mapped = when (ch) {
                'अ' -> "অ"
                'आ' -> "আ"
                'इ' -> "ই"
                'ई' -> "ঈ"
                'उ' -> "উ"
                'ऊ' -> "ঊ"
                'ऋ' -> "ঋ"
                'ए', 'ऍ' -> "এ"
                'ऐ' -> "ঐ"
                'ओ', 'ऑ' -> "ও"
                'औ' -> "ঔ"
                'ा' -> "া"
                'ि' -> "ি"
                'ी' -> "ী"
                'ु' -> "ু"
                'ू' -> "ূ"
                'ृ' -> "ৃ"
                'े', 'ॅ' -> "ে"
                'ै' -> "ৈ"
                'ो', 'ॉ' -> "ো"
                'ौ' -> "ৌ"
                '्' -> "্"
                'ं' -> "ং"
                'ँ' -> "ঁ"
                'ः' -> "ঃ"
                '़' -> "়"
                'क', 'क़' -> "ক"
                'ख', 'ख़' -> "খ"
                'ग', 'ग़' -> "গ"
                'घ' -> "ঘ"
                'ङ' -> "ঙ"
                'च' -> "চ"
                'छ' -> "ছ"
                'ज', 'ज़' -> "জ"
                'झ' -> "ঝ"
                'ञ' -> "ঞ"
                'ट' -> "ট"
                'ठ' -> "ঠ"
                'ड' -> "ড"
                'ड़' -> "ড়"
                'ढ' -> "ঢ"
                'ढ़' -> "ঢ়"
                'ण' -> "ণ"
                'त' -> "ত"
                'थ' -> "থ"
                'द' -> "দ"
                'ध' -> "ধ"
                'न' -> "ন"
                'प' -> "প"
                'फ', 'फ़' -> "ফ"
                'ब', 'व' -> "ব"
                'भ' -> "ভ"
                'म' -> "ম"
                'य', 'य़' -> "য়"
                'र' -> "র"
                'ल', 'ळ' -> "ল"
                'श' -> "শ"
                'ष' -> "ষ"
                'स' -> "স"
                'ह' -> "হ"
                '०' -> "0"; '१' -> "1"; '२' -> "2"; '३' -> "3"; '४' -> "4"
                '५' -> "5"; '६' -> "6"; '७' -> "7"; '८' -> "8"; '९' -> "9"
                else -> ch.toString()
            }
            sb.append(mapped)
        }
        return sb.toString()
    }

    private val commonEnglishToBengali = mapOf(
        "i" to "আই", "me" to "মি", "my" to "মাই", "you" to "ইউ", "your" to "ইয়োর",
        "we" to "উই", "our" to "আওয়ার", "they" to "দে", "them" to "দেম", "he" to "হি",
        "she" to "শি", "it" to "ইট", "is" to "ইজ", "am" to "অ্যাম", "are" to "আর",
        "was" to "ওয়াজ", "were" to "ওয়ার", "be" to "বি", "been" to "বিন", "the" to "দ্য",
        "a" to "আ", "an" to "অ্যান", "and" to "অ্যান্ড", "or" to "অর", "but" to "বাট",
        "in" to "ইন", "on" to "অন", "at" to "অ্যাট", "to" to "টু", "for" to "ফর",
        "of" to "অফ", "with" to "উইথ", "from" to "ফ্রম", "this" to "দিস", "that" to "দ্যাট",
        "what" to "হোয়াট", "who" to "হু", "how" to "হাউ", "why" to "হোয়াই", "where" to "হোয়ার",
        "when" to "হোয়েন", "here" to "হেয়ার", "there" to "দেয়ার", "now" to "নাউ", "today" to "টুডে",
        "tomorrow" to "টুমরো", "yes" to "ইয়েস", "no" to "নো", "not" to "নট", "ok" to "ওকে",
        "okay" to "ওকে", "hello" to "হ্যালো", "hi" to "হাই", "hey" to "হে", "bye" to "বাই",
        "thank" to "থ্যাঙ্ক", "thanks" to "থ্যাঙ্কস", "please" to "প্লিজ", "sorry" to "সরি",
        "welcome" to "ওয়েলকাম", "good" to "গুড", "great" to "গ্রেট", "best" to "বেস্ট",
        "nice" to "নাইস", "love" to "লাভ", "like" to "লাইক", "share" to "শেয়ার",
        "subscribe" to "সাবস্ক্রাইব", "comment" to "কমেন্ট", "channel" to "চ্যানেল",
        "video" to "ভিডিও", "videos" to "ভিডিওজ", "watch" to "ওয়াচ", "watching" to "ওয়াচিং",
        "friend" to "ফ্রেন্ড", "friends" to "ফ্রেন্ডস", "guys" to "গাইজ", "brother" to "ব্রাদার",
        "sister" to "সিস্টার", "name" to "নেম", "time" to "টাইম", "life" to "লাইফ",
        "world" to "ওয়ার্ল্ড", "money" to "মানি", "water" to "ওয়াটার", "phone" to "ফোন",
        "app" to "অ্যাপ", "camera" to "ক্যামেরা", "caption" to "ক্যাপশন", "captions" to "ক্যাপশনস",
        "edit" to "এডিট", "music" to "মিউজিক", "style" to "স্টাইল", "font" to "ফন্ট",
        "text" to "টেক্সট", "voice" to "ভয়েস", "make" to "মেক", "new" to "নিউ",
        "open" to "ওপেন", "start" to "স্টার্ট", "stop" to "স্টপ", "play" to "প্লে",
        "can" to "ক্যান", "will" to "উইল", "do" to "ডু", "did" to "ডিড", "have" to "হ্যাভ",
        "has" to "হ্যাজ", "go" to "গো", "going" to "গোয়িং", "come" to "কাম", "see" to "সি",
        "look" to "লুক", "very" to "ভেরি", "much" to "মাচ", "more" to "মোর", "all" to "অল",
        "one" to "ওয়ান", "two" to "টু", "three" to "থ্রি", "four" to "ফোর", "five" to "ফাইভ",
        "english" to "ইংলিশ", "hindi" to "হিন্দি", "bengali" to "বাংলা", "bangla" to "বাংলা"
    )

    private fun latinWordToBengali(word: String): String {
        val lower = word.lowercase(Locale.US)
        commonEnglishToBengali[lower]?.let { return it }
        return latinPhoneticToIndic(
            word = lower,
            indepVowel = { v ->
                when (v) {
                    "aa" -> "আ"; "ee" -> "ঈ"; "oo" -> "উ"; "ai" -> "ঐ"; "ei" -> "এই"
                    "au" -> "ঔ"; "ou" -> "ঔ"; "a" -> "আ"; "e" -> "এ"; "i" -> "ই"
                    "o" -> "ও"; "u" -> "উ"; else -> v
                }
            },
            matra = { v ->
                when (v) {
                    "aa" -> "া"; "ee" -> "ী"; "oo" -> "ু"; "ai" -> "ৈ"; "ei" -> "ে"
                    "au" -> "ৌ"; "ou" -> "ৌ"; "a" -> "া"; "e" -> "ে"; "i" -> "ি"
                    "o" -> "ো"; "u" -> "ু"; else -> ""
                }
            },
            consonant = { c ->
                when (c) {
                    "chh" -> "ছ"; "ksh" -> "ক্ষ"; "sh" -> "শ"; "ch" -> "চ"
                    "kh" -> "খ"; "gh" -> "ঘ"; "jh" -> "ঝ"; "th" -> "থ"
                    "dh" -> "ধ"; "ph" -> "ফ"; "bh" -> "ভ"; "ng" -> "ং"
                    "k" -> "ক"; "c" -> "ক"; "q" -> "ক"; "g" -> "গ"; "j" -> "জ"
                    "t" -> "ত"; "d" -> "দ"; "n" -> "ন"; "p" -> "প"; "f" -> "ফ"
                    "b" -> "ব"; "m" -> "ম"; "y" -> "য়"; "r" -> "র"; "l" -> "ল"
                    "v" -> "ভ"; "w" -> "ও"; "s" -> "স"; "z" -> "জ"; "h" -> "হ"
                    "x" -> "ক্স"; else -> c
                }
            },
            virama = "্"
        )
    }

    // Shared phonetic parser converting Latin digraphs & syllables into any Indic abugida
    private val consTri = listOf("chh", "ksh")
    private val consDi = listOf("sh", "ch", "kh", "gh", "jh", "th", "dh", "ph", "bh", "ng")
    private val vowelDi = listOf("aa", "ee", "oo", "ai", "ei", "au", "ou")
    private val vowelsSingle = setOf('a', 'e', 'i', 'o', 'u')

    private fun latinPhoneticToIndic(
        word: String,
        indepVowel: (String) -> String,
        matra: (String) -> String,
        consonant: (String) -> String,
        virama: String
    ): String {
        val sb = StringBuilder(word.length * 2)
        val n = word.length
        var i = 0
        var prevWasConsonant = false

        while (i < n) {
            val ch = word[i]
            if (ch !in 'a'..'z') {
                sb.append(ch)
                prevWasConsonant = false
                i++
                continue
            }

            // 1. Check multi-char vowels
            val vDi = vowelDi.firstOrNull { word.startsWith(it, i) }
            if (vDi != null) {
                sb.append(if (prevWasConsonant) matra(vDi) else indepVowel(vDi))
                prevWasConsonant = false
                i += vDi.length
                continue
            }
            if (ch in vowelsSingle) {
                val vs = ch.toString()
                if (prevWasConsonant && ch == 'a' && i < n - 1) {
                    // Inherent short vowel after consonant inside a word
                    prevWasConsonant = false
                } else {
                    sb.append(if (prevWasConsonant) matra(vs) else indepVowel(vs))
                    prevWasConsonant = false
                }
                i++
                continue
            }

            // 2. Check multi-char consonants
            val cMatch = consTri.firstOrNull { word.startsWith(it, i) }
                ?: consDi.firstOrNull { word.startsWith(it, i) }
                ?: ch.toString()
            if (prevWasConsonant && cMatch != "ng") {
                sb.append(virama)
            }
            sb.append(consonant(cMatch))
            prevWasConsonant = cMatch != "ng"
            i += cMatch.length
        }
        return sb.toString()
    }
}
