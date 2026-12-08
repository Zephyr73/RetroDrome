package code.name.monkey.retromusic.lyrics

import code.name.monkey.retromusic.model.Song
import kotlin.math.abs

/**
 * Unified scoring and deduplication helper for online/server lyrics candidates.
 */
object LyricsScorer {

    private val LRC_TAG_LINE_REGEX = Regex("""^\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?\]""")
    private val LRC_META_REGEX = Regex("""^\[(?:ar|ti|al|by|offset|re|ve|length):.*\]$""", RegexOption.IGNORE_CASE)
    private val WHITESPACE_REGEX = Regex("""\s+""")

    data class ScoreInput(
        val library: String,
        val trackName: String,
        val artistName: String,
        val albumName: String? = null,
        val durationSec: Int = 0,
        val syncedLyrics: String? = null,
        val plainLyrics: String? = null,
        val translationLyrics: String? = null
    )

    fun score(candidate: ScoreInput, song: Song): Int {
        var points = 0

        val cTitleNorm = LyricsUtils.normalizeForComparison(LyricsUtils.cleanTitle(candidate.trackName))
        val sTitleNorm = LyricsUtils.normalizeForComparison(LyricsUtils.cleanTitle(song.title))
        points += when {
            cTitleNorm.isNotEmpty() && cTitleNorm == sTitleNorm -> 55
            LyricsUtils.isTitleMatch(candidate.trackName, song.title) -> 40
            else -> -120
        }

        val targetHasArtist = !LyricsUtils.isUnknownArtist(song.artistName)
        if (targetHasArtist) {
            val cArtistNorm = LyricsUtils.normalizeForComparison(LyricsUtils.cleanArtist(candidate.artistName))
            val sArtistNorm = LyricsUtils.normalizeForComparison(LyricsUtils.cleanArtist(song.artistName))
            points += when {
                cArtistNorm.isNotEmpty() && cArtistNorm == sArtistNorm -> 45
                LyricsUtils.isArtistMatch(candidate.artistName, song.artistName) -> 30
                else -> -90
            }
        }

        val sAlbumNorm = LyricsUtils.normalizeForComparison(song.albumName)
        val cAlbumNorm = LyricsUtils.normalizeForComparison(candidate.albumName.orEmpty())
        if (sAlbumNorm.isNotEmpty() && cAlbumNorm.isNotEmpty() && cAlbumNorm == sAlbumNorm) {
            points += 15
        }

        if (song.duration > 0L && candidate.durationSec > 0) {
            val songSec = (song.duration / 1000L).toInt()
            val diff = abs(candidate.durationSec - songSec)
            points += when {
                diff <= 2 -> 25
                diff <= 5 -> 15
                diff <= 10 -> 5
                diff > 20 -> -60
                else -> -15
            }
        }

        val hasRealSynced = hasMeaningfulLines(candidate.syncedLyrics)
        val hasRealPlain = !candidate.plainLyrics.isNullOrBlank()
        when {
            hasRealSynced -> points += 40
            hasRealPlain -> points += 8
            else -> points -= 150
        }

        if (!candidate.translationLyrics.isNullOrBlank()) {
            points += 5
        }

        // Prefer native script lyrics over pre-romanized Romaji uploads so users can toggle cleanly
        val lyricSample = candidate.syncedLyrics ?: candidate.plainLyrics
        if (isLikelyRomaji(candidate.trackName, song) || isLikelyRomaji(lyricSample, song)) {
            points -= 25
        }

        return points
    }

    fun hasMeaningfulLines(lrc: String?): Boolean {
        if (lrc.isNullOrBlank()) return false
        return LrcParser.parse(lrc)?.any { it.text.isNotBlank() } == true
    }

    fun isLikelyRomaji(text: String?, song: Song): Boolean {
        if (text.isNullOrBlank()) return false
        val songNeedsJapanese = RomajiConverter.needsTransliteration(song.title) ||
            RomajiConverter.needsTransliteration(song.artistName)
        if (!songNeedsJapanese) return false
        if (RomajiConverter.needsTransliteration(text)) return false
        // Sample non-timestamp content
        val stripped = stripTimestampsAndMeta(text)
        return stripped.any { it in 'a'..'z' || it in 'A'..'Z' }
    }

    /**
     * Generates a normalized fingerprint of lyrics text (ignoring timestamps, LRC metadata tags,
     * and punctuation/whitespace noise) so identical lyrics from deluxe/re-release albums collapse.
     */
    fun contentFingerprint(syncedLyrics: String?, plainLyrics: String?): String {
        val raw = syncedLyrics?.takeIf { it.isNotBlank() }
            ?: plainLyrics?.takeIf { it.isNotBlank() }
            ?: return ""
        val cleaned = raw.lines()
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !LRC_META_REGEX.matches(it) }
            .map { line -> line.replace(Regex("""^\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?\]\s*"""), "").trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .lowercase()
            .replace(WHITESPACE_REGEX, " ")
            .trim()
        return cleaned.hashCode().toString() + ":" + cleaned.length
    }

    fun stripTimestampsAndMeta(lrc: String): String {
        return lrc.lines()
            .filter { !LRC_META_REGEX.matches(it.trim()) }
            .joinToString("\n") { line ->
                line.trim().replace(Regex("""^(?:\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?\]\s*)+"""), "")
            }
            .trim()
    }

    fun <T> deduplicate(
        items: List<T>,
        fingerprintSelector: (T) -> String,
        scoreSelector: (T) -> Int,
        hasSyncedSelector: (T) -> Boolean
    ): List<T> {
        if (items.isEmpty()) return emptyList()
        val bestByFingerprint = linkedMapOf<String, T>()
        for (item in items) {
            val fp = fingerprintSelector(item)
            if (fp.isEmpty()) continue
            val existing = bestByFingerprint[fp]
            if (existing == null) {
                bestByFingerprint[fp] = item
            } else {
                val replace = when {
                    hasSyncedSelector(item) && !hasSyncedSelector(existing) -> true
                    !hasSyncedSelector(item) && hasSyncedSelector(existing) -> false
                    else -> scoreSelector(item) > scoreSelector(existing)
                }
                if (replace) {
                    bestByFingerprint[fp] = item
                }
            }
        }
        return bestByFingerprint.values.sortedByDescending { scoreSelector(it) }
    }
}
