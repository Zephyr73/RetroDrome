package code.name.monkey.retromusic.lyrics

/** A single timestamped line of lyrics. */
data class TimedLine(val timeMs: Long, val text: String)

/** The source from which lyrics were resolved. */
enum class LyricsSource {
    LOCAL_LRC,
    EMBEDDED,
    LRCLIB,
    NETEASE,
    NAVIDROME,
    CACHE,
    MANUAL
}

/** Sealed result emitted by LyricsRepository. */
sealed class LyricsResult {
    open fun hasRomaji(): Boolean = false
    open fun hasTranslation(): Boolean = false

    data class Synced(
        val lines: List<TimedLine>,
        val source: LyricsSource,
        val rawLrc: String = "",
        val plainText: String = "",
        val romajiLrc: String? = null,
        val romajiLines: List<TimedLine>? = null,
        val translationLrc: String? = null,
        val translationLines: List<TimedLine>? = null
    ) : LyricsResult() {
        val lrcContent: String
            get() = rawLrc.ifEmpty { LrcParser.toLrc(lines) }

        val plainContent: String
            get() = plainText.ifEmpty { lines.joinToString("\n") { it.text } }

        override fun hasRomaji(): Boolean = !romajiLrc.isNullOrBlank()
        override fun hasTranslation(): Boolean = !translationLrc.isNullOrBlank()
    }

    data class Plain(
        val text: String,
        val source: LyricsSource,
        val romajiText: String? = null,
        val translationText: String? = null
    ) : LyricsResult() {
        override fun hasRomaji(): Boolean = !romajiText.isNullOrBlank()
        override fun hasTranslation(): Boolean = !translationText.isNullOrBlank()
    }

    data object None : LyricsResult()
}

data class LyricsCandidate(
    val library: LyricsSource,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationSec: Int = 0,
    val syncedLyrics: String? = null,
    val plainLyrics: String? = null,
    val romajiLyrics: String? = null,
    val translationLyrics: String? = null,
    val neteaseSongId: Long? = null,
    val score: Int = 0
) {
    val hasSynced: Boolean
        get() = LyricsScorer.hasMeaningfulLines(syncedLyrics)
}
