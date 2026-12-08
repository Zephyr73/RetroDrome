package code.name.monkey.retromusic.db.catalog

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import code.name.monkey.retromusic.model.Song
import code.name.monkey.retromusic.network.subsonic.SubsonicClientFactory
import code.name.monkey.retromusic.network.subsonic.SubsonicMapper

@Entity(
    tableName = "unified_songs",
    indices = [
        Index(value = ["local_media_store_id"]),
        Index(value = ["subsonic_id"]),
        Index(value = ["album_id"]),
        Index(value = ["artist_id"]),
        Index(value = ["genre_id"]),
        Index(value = ["fingerprint"], unique = true),
        Index(value = ["title"])
    ]
)
data class UnifiedSongEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,

    @ColumnInfo(name = "title")
    val title: String,

    @ColumnInfo(name = "track_number")
    val trackNumber: Int = 0,

    @ColumnInfo(name = "disc_number")
    val discNumber: Int = 0,

    @ColumnInfo(name = "year")
    val year: Int = 0,

    @ColumnInfo(name = "duration")
    val duration: Long = 0L,

    @ColumnInfo(name = "local_path")
    val localPath: String? = null,

    @ColumnInfo(name = "date_modified")
    val dateModified: Long = 0L,

    @ColumnInfo(name = "album_id")
    val albumId: Long = 0L,

    @ColumnInfo(name = "album_name")
    val albumName: String = "",

    @ColumnInfo(name = "artist_id")
    val artistId: Long = 0L,

    @ColumnInfo(name = "artist_name")
    val artistName: String = "",

    @ColumnInfo(name = "composer")
    val composer: String? = null,

    @ColumnInfo(name = "album_artist")
    val albumArtist: String? = null,

    @ColumnInfo(name = "local_media_store_id")
    val localMediaStoreId: Long? = null,

    @ColumnInfo(name = "subsonic_id")
    val subsonicId: String? = null,

    @ColumnInfo(name = "subsonic_cover_art")
    val subsonicCoverArt: String? = null,

    @ColumnInfo(name = "source")
    val source: Int = SOURCE_LOCAL,

    @ColumnInfo(name = "genre_id")
    val genreId: Long = 0L,

    @ColumnInfo(name = "genre_name")
    val genreName: String? = null,

    @ColumnInfo(name = "fingerprint")
    val fingerprint: String = ""
) {
    fun toSong(): Song {
        SubsonicMapper.registerSongMappings(
            unifiedId = id,
            localMediaStoreId = localMediaStoreId,
            subsonicId = subsonicId,
            subsonicCoverId = subsonicCoverArt
        )

        val streamData = if (!localPath.isNullOrBlank()) {
            localPath
        } else if (!subsonicId.isNullOrBlank()) {
            SubsonicClientFactory.buildStreamUrl(subsonicId)
        } else {
            ""
        }

        return Song(
            id = id,
            title = title,
            trackNumber = trackNumber,
            year = year,
            duration = duration,
            data = streamData,
            dateModified = dateModified,
            albumId = albumId,
            albumName = albumName,
            artistId = artistId,
            artistName = artistName,
            composer = composer,
            albumArtist = albumArtist,
            localMediaStoreId = localMediaStoreId
        )
    }

    companion object {
        const val SOURCE_LOCAL = 1
        const val SOURCE_SERVER = 2
        const val SOURCE_BOTH = 3

        const val MASK_ALL = SOURCE_LOCAL or SOURCE_SERVER or SOURCE_BOTH
        const val MASK_LOCAL = SOURCE_LOCAL or SOURCE_BOTH
        const val MASK_SERVER = SOURCE_SERVER or SOURCE_BOTH

        fun normalizeString(str: String?): String = CatalogKeyNormalizer.normalizeText(str)

        fun createFingerprint(title: String?, artist: String?): String =
            CatalogKeyNormalizer.fallbackTrackKey(title, artist)
    }
}
