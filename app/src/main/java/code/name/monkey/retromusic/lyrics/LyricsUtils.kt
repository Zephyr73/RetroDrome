package code.name.monkey.retromusic.lyrics

import java.text.Normalizer

object LyricsUtils {

    private val BRACKET_NOISE_REGEX = Regex(
        """[\(\[【（]([^()\[\]【】（）]*\b(?:feat\.?|ft\.?|featuring|with|prod\.?|official|music\s*video|mv|lyric\s*video|lyrics?|audio|hd|hq|4k|remaster(?:ed)?|live|acoustic|instrumental|karaoke|ver\.?|version|edit|mix|remix|tv\s*size|short|full|sped\s*up|slowed(?:\s*down)?|reverb|cover|\d{4})[^()\[\]【】（）]*)[\)\]】）]""",
        RegexOption.IGNORE_CASE
    )
    private val DASH_NOISE_SUFFIX_REGEX = Regex(
        """\s+[-–—]\s+(?:\d{4}\s+)?(?:remaster(?:ed)?|live(?:\s+at\b.*)?|acoustic(?:\s+ver(?:sion)?)?|instrumental|karaoke|radio\s*edit|single\s*version|album\s*version|tv\s*size(?:\s+ver(?:sion)?)?|short\s*ver(?:sion)?|full\s*ver(?:sion)?|cover|sped\s*up|slowed(?:\s*\+\s*reverb)?|feat\.?\s+.*|ft\.?\s+.*)$""",
        RegexOption.IGNORE_CASE
    )
    private val FEAT_SUFFIX_REGEX = Regex(
        """\s+(?:feat\.?|ft\.?|featuring|with)\s+.+$""",
        RegexOption.IGNORE_CASE
    )
    private val AUDIO_EXT_REGEX = Regex(
        """\.(?:mp3|flac|m4a|ogg|opus|wav|aac|wma|alac)$""",
        RegexOption.IGNORE_CASE
    )
    private val ARTIST_SPLIT_REGEX = Regex(
        """\s*(?:,|&|;|/|\||×|·|、|\bfeat\.?\b|\bft\.?\b|\bfeaturing\b|\bwith\b|\band\b)\s*""",
        RegexOption.IGNORE_CASE
    )
    private val TITLE_ALT_SPLIT_REGEX = Regex("""\s*(?:/|｜)\s*""")
    private val PUNCT_REGEX = Regex("""[^\p{L}\p{N}\s]""")
    private val WHITESPACE_REGEX = Regex("""\s+""")

    fun cleanTitle(title: String): String {
        var result = Normalizer.normalize(title, Normalizer.Form.NFKC).trim()
        result = result.replace(AUDIO_EXT_REGEX, "")
        // Run twice in case multiple noise brackets appear back-to-back
        repeat(2) {
            result = result.replace(BRACKET_NOISE_REGEX, "")
        }
        result = result.replace(FEAT_SUFFIX_REGEX, "")
        result = result.replace(DASH_NOISE_SUFFIX_REGEX, "")
        result = result.replace(WHITESPACE_REGEX, " ").trim()
        return result.ifBlank { Normalizer.normalize(title, Normalizer.Form.NFKC).trim() }
    }

    fun cleanArtist(artist: String): String {
        val nfkc = Normalizer.normalize(artist, Normalizer.Form.NFKC).trim()
        if (isUnknownArtist(nfkc)) return ""
        val firstSegment = nfkc.split(ARTIST_SPLIT_REGEX).firstOrNull()?.trim().orEmpty()
        return firstSegment.replace(WHITESPACE_REGEX, " ").trim()
    }

    fun isUnknownArtist(artist: String): Boolean {
        val lower = artist.trim().lowercase()
        return lower.isEmpty() ||
            lower == "<unknown>" ||
            lower == "unknown" ||
            lower == "unknown artist" ||
            lower == "various artists"
    }

    fun normalizeForComparison(text: String): String {
        return Normalizer.normalize(text, Normalizer.Form.NFKC)
            .lowercase()
            .replace(PUNCT_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    fun isTitleMatch(candidateTitle: String, targetTitle: String): Boolean {
        val normTarget = normalizeForComparison(cleanTitle(targetTitle))
        if (normTarget.isEmpty()) return false

        val candidateSegments = candidateTitle
            .split(TITLE_ALT_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf(candidateTitle) }

        val targetSegments = targetTitle
            .split(TITLE_ALT_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf(targetTitle) }

        for (cSeg in candidateSegments) {
            val normC = normalizeForComparison(cleanTitle(cSeg))
            if (normC.isEmpty()) continue
            for (tSeg in targetSegments) {
                val normT = normalizeForComparison(cleanTitle(tSeg))
                if (normT.isEmpty()) continue
                if (normC == normT) return true

                val cIsAsian = RomajiConverter.needsTransliteration(cSeg)
                val tIsAsian = RomajiConverter.needsTransliteration(tSeg)
                if (cIsAsian != tIsAsian) {
                    val romajiC = if (cIsAsian) normalizeForComparison(RomajiConverter.transliterate(cleanTitle(cSeg))) else normC
                    val romajiT = if (tIsAsian) normalizeForComparison(RomajiConverter.transliterate(cleanTitle(tSeg))) else normT
                    if (romajiC.isNotEmpty() && romajiC == romajiT) return true
                    // Compare without spaces for compound Romaji spelling differences (e.g. "yozora ni" vs "yozorani")
                    val compactC = romajiC.replace(" ", "")
                    val compactT = romajiT.replace(" ", "")
                    if (compactC.length >= 3 && compactC == compactT) return true
                }
            }
        }
        return false
    }

    fun isArtistMatch(candidateArtist: String, targetArtist: String): Boolean {
        if (isUnknownArtist(candidateArtist) || isUnknownArtist(targetArtist)) return false

        val cArtists = extractArtistVariants(candidateArtist)
        val tArtists = extractArtistVariants(targetArtist)
        if (cArtists.isEmpty() || tArtists.isEmpty()) return false

        for (c in cArtists) {
            val normC = normalizeForComparison(c)
            if (normC.isEmpty()) continue
            val cIsAsian = RomajiConverter.needsTransliteration(c)
            val cWordSet = normC.split(" ").filter { it.isNotEmpty() }.toSet()

            for (t in tArtists) {
                val normT = normalizeForComparison(t)
                if (normT.isEmpty()) continue
                if (normC == normT) return true

                // Same artist written with first/last name swapped (requires 2+ multi-char words)
                val tWordSet = normT.split(" ").filter { it.isNotEmpty() }.toSet()
                if (cWordSet.size >= 2 && cWordSet == tWordSet) return true

                val tIsAsian = RomajiConverter.needsTransliteration(t)
                if (cIsAsian != tIsAsian) {
                    val romC = if (cIsAsian) normalizeForComparison(RomajiConverter.transliterate(c)) else normC
                    val romT = if (tIsAsian) normalizeForComparison(RomajiConverter.transliterate(t)) else normT
                    if (romC.isNotEmpty() && romC == romT) return true
                    val romCWords = romC.split(" ").filter { it.isNotEmpty() }.toSet()
                    val romTWords = romT.split(" ").filter { it.isNotEmpty() }.toSet()
                    if (romCWords.size >= 2 && romCWords == romTWords) return true
                }
            }
        }
        return false
    }

    private fun extractArtistVariants(artist: String): List<String> {
        val nfkc = Normalizer.normalize(artist, Normalizer.Form.NFKC).trim()
        val split = nfkc.split(ARTIST_SPLIT_REGEX).map { it.trim() }.filter { !isUnknownArtist(it) }
        return (listOf(nfkc) + split).distinct()
    }
}
