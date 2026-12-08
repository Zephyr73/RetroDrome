package code.name.monkey.retromusic.db.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogKeyNormalizerTest {

    @Test
    fun `same album with different featuring and casing produces identical albumKey`() {
        val localKey = CatalogKeyNormalizer.albumKey(
            albumName = "THE BOOK (Deluxe Edition)",
            albumArtist = "YOASOBI",
            artistName = "YOASOBI"
        )
        val serverKey = CatalogKeyNormalizer.albumKey(
            albumName = "The Book",
            albumArtist = "YOASOBI feat. Ayase",
            artistName = "YOASOBI"
        )
        assertEquals(localKey, serverKey)
    }

    @Test
    fun `featuring artists on song do not split albumKey when albumArtist matches`() {
        val track1 = CatalogKeyNormalizer.albumKey(
            albumName = "STRAY SHEEP",
            albumArtist = "Kenshi Yonezu",
            artistName = "Kenshi Yonezu"
        )
        val track2 = CatalogKeyNormalizer.albumKey(
            albumName = "STRAY SHEEP",
            albumArtist = "Kenshi Yonezu",
            artistName = "Kenshi Yonezu feat. Masaki Suda"
        )
        assertEquals(track1, track2)
    }

    @Test
    fun `full-width Japanese punctuation and Latin width normalize identically`() {
        val halfWidth = CatalogKeyNormalizer.normalizeText("Hello!! (2024 Remaster)")
        val fullWidth = CatalogKeyNormalizer.normalizeText("Ｈｅｌｌｏ！！")
        assertEquals(halfWidth, fullWidth)
    }

    @Test
    fun `songMergeKey stays distinct for different songs on same album`() {
        val albumKey = CatalogKeyNormalizer.albumKey("First Album", "Artist", "Artist")
        val songA = CatalogKeyNormalizer.songMergeKey("Track One", albumKey)
        val songB = CatalogKeyNormalizer.songMergeKey("Track Two", albumKey)
        assertFalse(songA == songB)
    }

    @Test
    fun `disc and track encoding normalizes MediaStore 1000-offset format`() {
        assertEquals(Pair(2, 5), CatalogKeyNormalizer.normalizeDiscAndTrack(0, 2005))
        assertEquals(Pair(1, 12), CatalogKeyNormalizer.normalizeDiscAndTrack(1, 12))
    }

    @Test
    fun `unknown artist detection handles common placeholders`() {
        assertTrue(CatalogKeyNormalizer.isUnknownArtist("<unknown>"))
        assertTrue(CatalogKeyNormalizer.isUnknownArtist("Unknown Artist"))
        assertTrue(CatalogKeyNormalizer.isUnknownArtist("   "))
        assertFalse(CatalogKeyNormalizer.isUnknownArtist("Ado"))
    }
}
