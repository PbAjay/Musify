package com.ajayrajesh.musify.data.lyrics

/**
 * Clean-room 100% Offline Multi-Script Lyrics Romanizer for Musify v1.6.0.
 *
 * - Deterministically transliterates **Malayalam**, **Hindi (Devanagari)**, **Tamil**,
 *   **Japanese (Hiragana & Katakana)**, and **Korean (Hangul)** into readable Latin sing-along
 *   phonetics directly on-device with zero network requests, zero API keys, and zero telemetry.
 * - Pure Latin / English text passes through completely untouched.
 */
object LyricsRomanizer {

    fun needsRomanization(text: String): Boolean {
        for (ch in text) {
            val code = ch.code
            if (code in 0x0D00..0x0D7F || // Malayalam
                code in 0x0900..0x097F || // Devanagari (Hindi / Marathi)
                code in 0x0B80..0x0BFF || // Tamil
                code in 0x3040..0x30FF || // Hiragana & Katakana
                code in 0xAC00..0xD7A3    // Hangul Syllables
            ) {
                return true
            }
        }
        return false
    }

    fun romanizeLine(input: String): String {
        if (input.isBlank() || !needsRomanization(input)) return input
        val sb = StringBuilder(input.length * 2)
        var i = 0
        val n = input.length
        while (i < n) {
            val ch = input[i]
            val code = ch.code
            when {
                code in 0x0D00..0x0D7F -> i = appendIndic(input, i, MALAYALAM_VOWELS, MALAYALAM_CONSONANTS, MALAYALAM_MATRAS, '\u0D4D', MALAYALAM_EXTRAS, sb)
                code in 0x0900..0x097F -> i = appendIndic(input, i, DEVANAGARI_VOWELS, DEVANAGARI_CONSONANTS, DEVANAGARI_MATRAS, '\u094D', DEVANAGARI_EXTRAS, sb)
                code in 0x0B80..0x0BFF -> i = appendIndic(input, i, TAMIL_VOWELS, TAMIL_CONSONANTS, TAMIL_MATRAS, '\u0BCD', TAMIL_EXTRAS, sb)
                code in 0xAC00..0xD7A3 -> {
                    appendHangulSyllable(code, sb)
                    i++
                }
                code in 0x3040..0x30FF -> i = appendKana(input, i, sb)
                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        return sb.toString()
    }

    fun romanizeLines(lines: List<String>): List<String> = lines.map { romanizeLine(it) }

    private fun appendIndic(
        s: String,
        index: Int,
        vowels: Map<Char, String>,
        consonants: Map<Char, String>,
        matras: Map<Char, String>,
        virama: Char,
        extras: Map<Char, String>,
        out: StringBuilder
    ): Int {
        val ch = s[index]
        val cons = consonants[ch]
        if (cons != null) {
            out.append(cons)
            val next = if (index + 1 < s.length) s[index + 1] else '\u0000'
            return when {
                next == virama -> index + 2
                matras.containsKey(next) -> {
                    out.append(matras.getValue(next))
                    index + 2
                }
                else -> {
                    // Append inherent 'a' (with Hindi word-final schwa deletion heuristic).
                    val nextCh = if (index + 1 < s.length) s[index + 1] else ' '
                    val isDiacriticExtra = nextCh == '\u0901' || nextCh == '\u0902' || nextCh == '\u0903' || nextCh == '\u093C'
                    val isWordEnd = index + 1 >= s.length || nextCh.isWhitespace() || (!nextCh.isLetter() && !isDiacriticExtra)
                    if (!(virama == '\u094D' && isWordEnd && cons.length <= 2)) {
                        out.append('a')
                    }
                    index + 1
                }
            }
        }
        vowels[ch]?.let { out.append(it); return index + 1 }
        matras[ch]?.let { out.append(it); return index + 1 }
        extras[ch]?.let { out.append(it); return index + 1 }
        if (ch == virama) return index + 1
        out.append(ch)
        return index + 1
    }

    private fun appendHangulSyllable(code: Int, out: StringBuilder) {
        val idx = code - 0xAC00
        val initial = idx / 588
        val medial = (idx % 588) / 28
        val finalIdx = idx % 28
        out.append(HANGUL_INITIALS[initial])
        out.append(HANGUL_MEDIALS[medial])
        out.append(HANGUL_FINALS[finalIdx])
    }

    private fun appendKana(s: String, index: Int, out: StringBuilder): Int {
        val ch = normalizeKatakanaToHiragana(s[index])
        if (ch == 'っ' && index + 1 < s.length) {
            val nextNorm = normalizeKatakanaToHiragana(s[index + 1])
            val nextRom = KANA_MAP[nextNorm]
            if (!nextRom.isNullOrEmpty() && nextRom[0].isLetter()) {
                out.append(nextRom[0])
                return index + 1
            }
        }
        if (s[index] == 'ー') {
            if (out.isNotEmpty() && out.last() in "aeiou") {
                out.append(out.last())
            }
            return index + 1
        }
        if (index + 1 < s.length) {
            val nextNorm = normalizeKatakanaToHiragana(s[index + 1])
            val combo = "$ch$nextNorm"
            KANA_DIGRAPHS[combo]?.let {
                out.append(it)
                return index + 2
            }
        }
        KANA_MAP[ch]?.let {
            out.append(it)
            return index + 1
        }
        out.append(s[index])
        return index + 1
    }

    private fun normalizeKatakanaToHiragana(ch: Char): Char {
        val c = ch.code
        return if (c in 0x30A1..0x30F6) (c - 0x60).toChar() else ch
    }

    // ---- Malayalam (U+0D00..U+0D7F) ----
    private val MALAYALAM_VOWELS = mapOf(
        'അ' to "a", 'ആ' to "aa", 'ഇ' to "i", 'ഈ' to "ee", 'ഉ' to "u", 'ഊ' to "oo",
        'ഋ' to "ru", 'എ' to "e", 'ഏ' to "ee", 'ഐ' to "ai", 'ഒ' to "o", 'ഓ' to "oo", 'ഔ' to "au"
    )
    private val MALAYALAM_CONSONANTS = mapOf(
        'ക' to "k", 'ഖ' to "kh", 'ഗ' to "g", 'ഘ' to "gh", 'ങ' to "ng",
        'ച' to "ch", 'ഛ' to "chh", 'ജ' to "j", 'ഝ' to "jh", 'ഞ' to "nj",
        'ട' to "t", 'ഠ' to "th", 'ഡ' to "d", 'ഢ' to "dh", 'ണ' to "n",
        'ത' to "th", 'ഥ' to "th", 'ദ' to "d", 'ധ' to "dh", 'ന' to "n",
        'പ' to "p", 'ഫ' to "ph", 'ബ' to "b", 'ഭ' to "bh", 'മ' to "m",
        'യ' to "y", 'ര' to "r", 'ല' to "l", 'വ' to "v", 'ശ' to "sh",
        'ഷ' to "sh", 'സ' to "s", 'ഹ' to "h", 'ള' to "l", 'ഴ' to "zh", 'റ' to "r"
    )
    private val MALAYALAM_MATRAS = mapOf(
        'ാ' to "aa", 'ി' to "i", 'ീ' to "ee", 'ു' to "u", 'ൂ' to "oo",
        'ൃ' to "ru", 'െ' to "e", 'േ' to "ee", 'ൈ' to "ai", 'ൊ' to "o",
        'ോ' to "oo", 'ൌ' to "au", 'ൗ' to "au"
    )
    private val MALAYALAM_EXTRAS = mapOf(
        'ം' to "m", 'ഃ' to "h",
        'ൺ' to "n", 'ൻ' to "n", 'ർ' to "r", 'ൽ' to "l", 'ൾ' to "l", 'ൿ' to "k"
    )

    // ---- Hindi / Devanagari (U+0900..U+097F) ----
    private val DEVANAGARI_VOWELS = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee", 'उ' to "u", 'ऊ' to "oo",
        'ऋ' to "ri", 'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au"
    )
    private val DEVANAGARI_CONSONANTS = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "ng",
        'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "ny",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v", 'श' to "sh",
        'ष' to "sh", 'स' to "s", 'ह' to "h", 'ळ' to "l",
        'क़' to "q", 'ख़' to "kh", 'ग़' to "gh", 'ज़' to "z", 'ड़' to "r", 'ढ़' to "rh", 'फ़' to "f"
    )
    private val DEVANAGARI_MATRAS = mapOf(
        'ा' to "aa", 'ि' to "i", 'ी' to "ee", 'ु' to "u", 'ू' to "oo",
        'ृ' to "ri", 'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au", 'ॅ' to "e", 'ॉ' to "o"
    )
    private val DEVANAGARI_EXTRAS = mapOf(
        'ं' to "n", 'ँ' to "n", 'ः' to "h", '।' to "|"
    )

    // ---- Tamil (U+0B80..U+0BFF) ----
    private val TAMIL_VOWELS = mapOf(
        'அ' to "a", 'ஆ' to "aa", 'இ' to "i", 'ஈ' to "ee", 'உ' to "u", 'ஊ' to "oo",
        'எ' to "e", 'ஏ' to "ee", 'ஐ' to "ai", 'ஒ' to "o", 'ஓ' to "oo", 'ஔ' to "au"
    )
    private val TAMIL_CONSONANTS = mapOf(
        'க' to "k", 'ங' to "ng", 'ச' to "ch", 'ஞ' to "nj", 'ட' to "t", 'ண' to "n",
        'த' to "th", 'ந' to "n", 'ன' to "n", 'ப' to "p", 'ம' to "m", 'ய' to "y",
        'ர' to "r", 'ற' to "r", 'ல' to "l", 'ள' to "l", 'ழ' to "zh", 'வ' to "v",
        'ஜ' to "j", 'ஷ' to "sh", 'ஸ' to "s", 'ஹ' to "h"
    )
    private val TAMIL_MATRAS = mapOf(
        'ா' to "aa", 'ி' to "i", 'ீ' to "ee", 'ு' to "u", 'ூ' to "oo",
        'ெ' to "e", 'ே' to "ee", 'ை' to "ai", 'ொ' to "o", 'ோ' to "oo", 'ௌ' to "au"
    )
    private val TAMIL_EXTRAS = mapOf('ஃ' to "h")

    // ---- Korean Hangul Jamo tables (Revised Romanization) ----
    private val HANGUL_INITIALS = arrayOf(
        "g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h"
    )
    private val HANGUL_MEDIALS = arrayOf(
        "a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i"
    )
    private val HANGUL_FINALS = arrayOf(
        "", "k", "k", "k", "n", "n", "n", "t", "l", "l", "l", "l", "l", "l", "l", "l", "m", "p", "p", "t", "t", "ng", "t", "t", "k", "t", "p", "t"
    )

    // ---- Japanese Kana ----
    private val KANA_DIGRAPHS = mapOf(
        "きゃ" to "kya", "きゅ" to "kyu", "きょ" to "kyo",
        "しゃ" to "sha", "しゅ" to "shu", "しょ" to "sho",
        "ちゃ" to "cha", "ちゅ" to "chu", "ちょ" to "cho",
        "にゃ" to "nya", "にゅ" to "nyu", "にょ" to "nyo",
        "ひゃ" to "hya", "ひゅ" to "hyu", "ひょ" to "hyo",
        "みゃ" to "mya", "みゅ" to "myu", "みょ" to "myo",
        "りゃ" to "rya", "りゅ" to "ryu", "りょ" to "ryo",
        "ぎゃ" to "gya", "ぎゅ" to "gyu", "ぎょ" to "gyo",
        "じゃ" to "ja", "じゅ" to "ju", "じょ" to "jo",
        "びゃ" to "bya", "びゅ" to "byu", "びょ" to "byo",
        "ぴゃ" to "pya", "ぴゅ" to "pyu", "ぴょ" to "pyo"
    )
    private val KANA_MAP = mapOf(
        'あ' to "a", 'い' to "i", 'う' to "u", 'え' to "e", 'お' to "o",
        'か' to "ka", 'き' to "ki", 'く' to "ku", 'け' to "ke", 'こ' to "ko",
        'さ' to "sa", 'し' to "shi", 'す' to "su", 'せ' to "se", 'そ' to "so",
        'た' to "ta", 'ち' to "chi", 'つ' to "tsu", 'て' to "te", 'と' to "to",
        'な' to "na", 'に' to "ni", 'ぬ' to "nu", 'ね' to "ne", 'の' to "no",
        'は' to "ha", 'ひ' to "hi", 'ふ' to "fu", 'へ' to "he", 'ほ' to "ho",
        'ま' to "ma", 'み' to "mi", 'む' to "mu", 'め' to "me", 'も' to "mo",
        'や' to "ya", 'ゆ' to "yu", 'よ' to "yo",
        'ら' to "ra", 'り' to "ri", 'る' to "ru", 'れ' to "re", 'ろ' to "ro",
        'わ' to "wa", 'を' to "o", 'ん' to "n",
        'が' to "ga", 'ぎ' to "gi", 'ぐ' to "gu", 'げ' to "ge", 'ご' to "go",
        'ざ' to "za", 'じ' to "ji", 'ず' to "zu", 'ぜ' to "ze", 'ぞ' to "zo",
        'だ' to "da", 'ぢ' to "ji", 'づ' to "zu", 'で' to "de", 'ど' to "do",
        'ば' to "ba", 'び' to "bi", 'ぶ' to "bu", 'べ' to "be", 'ぼ' to "bo",
        'ぱ' to "pa", 'ぴ' to "pi", 'ぷ' to "pu", 'ぺ' to "pe", 'ぽ' to "po",
        'ぁ' to "a", 'ぃ' to "i", 'ぅ' to "u", 'ぇ' to "e", 'ぉ' to "o"
    )
}
