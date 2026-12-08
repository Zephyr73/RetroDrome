package code.name.monkey.retromusic.lyrics

import code.name.monkey.retromusic.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsScorerTest {

    private fun testSong(
        title: String = "夜に駆ける",
        artist: String = "YOASOBI",
        album: String = "THE BOOK",
        durationMs: Long = 261_000L
    ): Song = Song(
        id = 1L,
        title = title,
        trackNumber = 1,
        year = 2021,
        duration = durationMs,
        data = "/storage/emulated/0/Music/yoru.flac",
        dateModified = 0L,
        albumId = 1L,
        albumName = album,
        artistId = 1L,
        artistName = artist,
        composer = null,
        albumArtist = artist
    )

    @Test
    fun `artist match rejects unsafe partial substrings and unknown artists`() {
        assertFalse(LyricsUtils.isArtistMatch("Ken", "Kendrick Lamar"))
        assertFalse(LyricsUtils.isArtistMatch("Eve", "Steven Wilson"))
        assertFalse(LyricsUtils.isArtistMatch("<unknown>", "YOASOBI"))
        assertTrue(LyricsUtils.isArtistMatch("YOASOBI, Ayase", "YOASOBI"))
    }

    @Test
    fun `title match avoids merging distinct part subtitles while cleaning version noise`() {
        assertFalse(LyricsUtils.isTitleMatch("Overture - Part 1 - Finale", "Overture - Part 1 - Intro"))
        assertTrue(LyricsUtils.isTitleMatch("Idol (TV Size)", "Idol"))
        assertTrue(LyricsUtils.isTitleMatch("Yoru ni Kakeru", "夜に駆ける"))
    }

    @Test
    fun `deduplicate collapses identical deluxe and standard album entries keeping synced match`() {
        val song = testSong()
        val syncedLrc = "[00:10.00]沈むように溶けてゆくように\n[00:15.00]二人だけの空が広がる夜に"
        val plain = "沈むように溶けてゆくように\n二人だけの空が広がる夜に"

        val items = listOf(
            LyricsScorer.ScoreInput("lrclib", "夜に駆ける", "YOASOBI", "Greatest Hits", 261, null, plain),
            LyricsScorer.ScoreInput("lrclib", "夜に駆ける", "YOASOBI", "THE BOOK", 261, syncedLrc, plain),
            LyricsScorer.ScoreInput("netease", "夜に駆ける", "YOASOBI", "THE BOOK", 261, syncedLrc, plain)
        ).map { it to LyricsScorer.score(it, song) }

        val deduped = LyricsScorer.deduplicate(
            items = items,
            fingerprintSelector = { (input, _) -> LyricsScorer.contentFingerprint(input.syncedLyrics, input.plainLyrics) },
            scoreSelector = { (_, score) -> score },
            hasSyncedSelector = { (input, _) -> LyricsScorer.hasMeaningfulLines(input.syncedLyrics) }
        )

        assertEquals(1, deduped.size)
        assertTrue(LyricsScorer.hasMeaningfulLines(deduped.first().first.syncedLyrics))
    }
}
