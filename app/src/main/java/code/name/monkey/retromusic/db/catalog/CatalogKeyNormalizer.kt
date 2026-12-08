package code.name.monkey.retromusic.db.catalog

import java.text.Normalizer
import java.util.Locale

/**
 * Deterministic key normalization for merging local MediaStore and remote Subsonic/Navidrome items.
 */
object CatalogKeyNormalizer {

    private val BRACKETED_NOISE_REGEX = Regex(
        """\s*[\(\[][^\)\]]*(?:\bfeat\.?|\bft\.?|\bfeaturing|\bremaster(?:ed)?|\bdeluxe|\bedition|\bbonus\s+track|\bexplicit|\bclean|\bofficial|\bdisc\s*\d+|\bcd\s*\d+)[^\)\]]*[\)\]]""",
        RegexOption.IGNORE_CASE
    )

    private val TRAILING_FEAT_REGEX = Regex(
        """\s+(?:feat\.?|ft\.?|featuring)\s+.*$""",
        RegexOption.IGNORE_CASE
    )

    private val NON_ALNUM_REGEX = Regex("""[^\p{L}\p{N}]+""")
    private val MULTI_SPACE_REGEX = Regex("""\s+""")

    fun normalizeText(input: String?): String {
        if (input.isNullOrBlank()) return ""
        var s = Normalizer.normalize(input, Normalizer.Form.NFKC)
            .trim()
            .lowercase(Locale.ROOT)
        s = BRACKETED_NOISE_REGEX.replace(s, "")
        s = NON_ALNUM_REGEX.replace(s, " ")
        return MULTI_SPACE_REGEX.replace(s, " ").trim()
    }

    fun stripFeaturing(artist: String?): String {
        if (artist.isNullOrBlank()) return ""
        var s = Normalizer.normalize(artist, Normalizer.Form.NFKC).trim()
        s = BRACKETED_NOISE_REGEX.replace(s, "")
        s = TRAILING_FEAT_REGEX.replace(s, "")
        return s.trim()
    }

    fun isUnknownArtist(name: String?): Boolean {
        if (name.isNullOrBlank()) return true
        val lower = name.trim().lowercase(Locale.ROOT)
        return lower == "unknown" ||
            lower == "<unknown>" ||
            lower == "unknown artist" ||
            lower == "<unknown artist>" ||
            lower == "-"
    }

    fun isUnknownAlbum(name: String?): Boolean {
        if (name.isNullOrBlank()) return true
        val lower = name.trim().lowercase(Locale.ROOT)
        return lower == "unknown" ||
            lower == "<unknown>" ||
            lower == "unknown album" ||
            lower == "<unknown album>" ||
            lower == "-"
    }

    fun artistKey(name: String?): String {
        if (isUnknownArtist(name)) return "unknown_artist"
        val normalized = normalizeText(stripFeaturing(name))
        return normalized.ifBlank { "unknown_artist" }
    }

    fun effectiveAlbumArtist(albumArtist: String?, artistName: String?): String {
        val candidate = albumArtist?.takeIf { !isUnknownArtist(it) }
            ?: artistName?.takeIf { !isUnknownArtist(it) }
            ?: ""
        return stripFeaturing(candidate).ifBlank { candidate.trim() }
    }

    fun albumKey(albumName: String?, albumArtist: String?, artistName: String?): String {
        val art = artistKey(effectiveAlbumArtist(albumArtist, artistName))
        val alb = if (isUnknownAlbum(albumName)) "unknown_album" else normalizeText(albumName).ifBlank { "unknown_album" }
        return "$art|||$alb"
    }

    fun songMergeKey(title: String?, albumKey: String): String {
        val t = normalizeText(title).ifBlank { "unknown_song" }
        return "$albumKey|||$t"
    }

    fun fallbackTrackKey(title: String?, artistName: String?): String {
        val a = artistKey(artistName)
        val t = normalizeText(title).ifBlank { "unknown_song" }
        return "$a|||$t"
    }

    fun normalizeDiscAndTrack(discNumber: Int, trackNumber: Int): Pair<Int, Int> {
        return if (discNumber <= 0 && trackNumber >= 1000) {
            Pair(trackNumber / 1000, trackNumber % 1000)
        } else {
            Pair(discNumber.coerceAtLeast(0), trackNumber.coerceAtLeast(0))
        }
    }
}
