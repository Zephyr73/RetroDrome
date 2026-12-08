package code.name.monkey.retromusic.lyrics

import com.atilika.kuromoji.ipadic.Token
import com.atilika.kuromoji.ipadic.Tokenizer
import dev.esnault.wanakana.core.Wanakana
import java.text.Normalizer

/**
 * Converts Japanese lyrics (Kanji, Hiragana, Katakana) to Hepburn Romaji using
 * Kuromoji morphological analysis and WanaKana kana transliteration.
 */
object RomajiConverter {

    @Volatile
    private var tokenizer: Tokenizer? = null
    private val tokenizerLock = Any()

    private val LEADING_LRC_TAGS_REGEX = Regex("""^((?:\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?\]\s*)+)(.*)$""")
    private val LRC_METADATA_REGEX = Regex("""^\[(?:ar|ti|al|by|offset|re|ve|length):.*\]$""", RegexOption.IGNORE_CASE)
    private val NON_JOINING_PUNCT = setOf('「', '『', '（', '(', '[', '{', '"', '\'')
    private val CLOSING_OR_JOIN_PUNCT = setOf(
        '」', '』', '）', ')', ']', '}', '。', '、', '，', '．', '！', '？',
        '!', '?', ',', '.', ':', ';', '…', '〜', '~'
    )

    fun prewarm() {
        getTokenizer()
    }

    fun needsTransliteration(text: String): Boolean {
        if (text.isBlank()) return false
        var hasKana = false
        var hasKanji = false
        var hasHangul = false
        for (ch in text) {
            when {
                isKana(ch) -> hasKana = true
                isKanji(ch) -> hasKanji = true
                ch in '\uAC00'..'\uD7AF' -> hasHangul = true
            }
        }
        if (hasKana) return true
        // Multi-line CJK text with zero kana is typically Chinese rather than Japanese lyrics;
        // still allow short titles (e.g. "紅蓮華") to be transliterated.
        return hasKanji && !hasHangul && text.trim().length <= 24
    }

    fun transliterate(text: String): String {
        if (text.isBlank()) return text
        return text.lines().joinToString("\n") { line ->
            if (line.isBlank()) "" else transliterateSingleLine(line)
        }
    }

    fun transliterateLrc(lrcContent: String): String {
        if (lrcContent.isBlank()) return lrcContent
        return lrcContent.lines().joinToString("\n") { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || LRC_METADATA_REGEX.matches(trimmed)) {
                line
            } else {
                val match = LEADING_LRC_TAGS_REGEX.matchEntire(line)
                if (match != null) {
                    val tags = match.groupValues[1]
                    val body = match.groupValues[2]
                    if (body.isBlank()) line else "$tags${transliterateSingleLine(body)}"
                } else {
                    transliterateSingleLine(line)
                }
            }
        }
    }

    private fun transliterateSingleLine(line: String): String {
        if (!line.any { isKana(it) || isKanji(it) }) {
            return line
        }

        val normalized = Normalizer.normalize(line, Normalizer.Form.NFKC)
        val analyzer = getTokenizer() ?: return Wanakana.toRomaji(normalized).trim()
        val tokens = analyzer.tokenize(normalized)
        if (tokens.isEmpty()) return line

        val out = StringBuilder()
        var i = 0
        var prevToken: Token? = null
        var prevEndedNoSpace = true

        while (i < tokens.size) {
            val token = tokens[i]
            val surface = token.surface

            if (surface.isBlank()) {
                if (out.isNotEmpty() && !out.endsWith(" ")) {
                    out.append(' ')
                }
                prevToken = null
                prevEndedNoSpace = true
                i++
                continue
            }

            if (!containsJapanese(surface)) {
                val isClosingPunct = surface.all { it in CLOSING_OR_JOIN_PUNCT }
                if (!prevEndedNoSpace && !isClosingPunct && prevToken != null) {
                    out.append(' ')
                }
                out.append(surface)
                prevEndedNoSpace = surface.last() in NON_JOINING_PUNCT
                prevToken = if (isClosingPunct || surface.last() in NON_JOINING_PUNCT) null else token
                i++
                continue
            }

            // Merge sokuon ("っ" / "ッ") at end of a reading with the following word token so WanaKana doubles the consonant properly.
            var combinedReading = tokenReadingForRomaji(token)
            var consumedUntil = i
            while (
                (combinedReading.endsWith("ッ") || combinedReading.endsWith("っ")) &&
                consumedUntil + 1 < tokens.size &&
                tokens[consumedUntil + 1].surface.isNotBlank() &&
                containsJapanese(tokens[consumedUntil + 1].surface)
            ) {
                consumedUntil++
                combinedReading += tokenReadingForRomaji(tokens[consumedUntil])
            }

            val romajiPart = Wanakana.toRomaji(combinedReading)
            val isJoiner = shouldAttachToPrevious(token, prevToken)

            if (out.isNotEmpty() && !out.endsWith(" ") && !prevEndedNoSpace && !isJoiner) {
                out.append(' ')
            }
            out.append(romajiPart)

            val lastToken = tokens[consumedUntil]
            prevToken = lastToken
            prevEndedNoSpace = lastToken.surface.lastOrNull() in NON_JOINING_PUNCT
            i = consumedUntil + 1
        }

        return out.toString()
            .replace(Regex(""" +([,.!?)\]」』）])"""), "$1")
            .replace(Regex(""" {2,}"""), " ")
            .trim()
    }

    private fun tokenReadingForRomaji(token: Token): String {
        val pos1 = token.partOfSpeechLevel1
        val surface = token.surface
        if (pos1 == "助詞") {
            when (surface) {
                "は" -> return "ワ"
                "へ" -> return "エ"
            }
        }
        val reading = token.reading
        if (!reading.isNullOrBlank() && reading != "*") {
            return reading
        }
        return surface
    }

    private fun shouldAttachToPrevious(current: Token, previous: Token?): Boolean {
        if (previous == null) return true
        if (current.partOfSpeechLevel1 == "記号") {
            return current.surface.all { it in CLOSING_OR_JOIN_PUNCT }
        }
        if (previous.partOfSpeechLevel1 == "接頭詞") return true
        if (current.partOfSpeechLevel1 == "助動詞") return true
        if (current.partOfSpeechLevel2 == "接尾") return true
        if (current.partOfSpeechLevel1 == "助詞" && current.partOfSpeechLevel2 == "接続助詞") return true
        if (current.surface.all { it == 'っ' || it == 'ッ' || it == 'ー' }) return true
        return false
    }

    private fun containsJapanese(text: String): Boolean = text.any { isKana(it) || isKanji(it) }

    private fun isKana(ch: Char): Boolean =
        ch in '\u3040'..'\u309F' || // Hiragana
            ch in '\u30A0'..'\u30FF' || // Katakana
            ch in '\uFF66'..'\uFF9F' || // Half-width Katakana
            ch == 'ー'

    private fun isKanji(ch: Char): Boolean =
        ch in '\u4E00'..'\u9FFF' ||
            ch in '\u3400'..'\u4DBF'

    private fun getTokenizer(): Tokenizer? {
        tokenizer?.let { return it }
        return synchronized(tokenizerLock) {
            tokenizer ?: runCatching { Tokenizer() }.getOrNull()?.also { tokenizer = it }
        }
    }
}
