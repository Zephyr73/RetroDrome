package code.name.monkey.retromusic.network.subsonic

import code.name.monkey.retromusic.model.Album
import code.name.monkey.retromusic.model.Artist
import code.name.monkey.retromusic.model.Genre
import code.name.monkey.retromusic.model.Playlist
import code.name.monkey.retromusic.model.Song
import code.name.monkey.retromusic.network.subsonic.model.SubsonicAlbum
import code.name.monkey.retromusic.network.subsonic.model.SubsonicArtist
import code.name.monkey.retromusic.network.subsonic.model.SubsonicGenre
import code.name.monkey.retromusic.network.subsonic.model.SubsonicPlaylist
import code.name.monkey.retromusic.network.subsonic.model.SubsonicSong
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

object SubsonicMapper {
    private const val SUBSONIC_ID_OFFSET = Long.MIN_VALUE / 2

    private val subsonicToRetroMap = ConcurrentHashMap<String, Long>()
    private val retroToSubsonicMap = ConcurrentHashMap<Long, String>()
    private val retroToSubsonicCoverMap = ConcurrentHashMap<Long, String>()
    private val retroToLocalSongMap = ConcurrentHashMap<Long, Long>()
    private val retroToLocalAlbumMap = ConcurrentHashMap<Long, Long>()
    private val retroToLocalArtistMap = ConcurrentHashMap<Long, Long>()
    private val mappedUnifiedAlbums = ConcurrentHashMap.newKeySet<Long>()
    private val mappedUnifiedSongs = ConcurrentHashMap.newKeySet<Long>()
    private val songCache = ConcurrentHashMap<Long, SubsonicSong>()

    fun clearCatalogMappings() {
        subsonicToRetroMap.clear()
        retroToSubsonicMap.clear()
        retroToSubsonicCoverMap.clear()
        retroToLocalSongMap.clear()
        retroToLocalAlbumMap.clear()
        retroToLocalArtistMap.clear()
        mappedUnifiedAlbums.clear()
        mappedUnifiedSongs.clear()
    }

    fun registerSongMappings(
        unifiedId: Long,
        localMediaStoreId: Long?,
        subsonicId: String?,
        subsonicCoverId: String? = null
    ) {
        mappedUnifiedSongs.add(unifiedId)
        if (!subsonicId.isNullOrBlank()) {
            registerMapping(unifiedId, subsonicId)
        }
        val cover = subsonicCoverId?.takeIf { it.isNotBlank() } ?: subsonicId?.takeIf { it.isNotBlank() }
        if (cover != null) {
            retroToSubsonicCoverMap[unifiedId] = cover
        }
        if (localMediaStoreId != null && localMediaStoreId > 0) {
            retroToLocalSongMap[unifiedId] = localMediaStoreId
        }
    }

    fun registerAlbumMappings(
        unifiedAlbumId: Long,
        localAlbumId: Long?,
        subsonicAlbumId: String?,
        subsonicCoverId: String? = null
    ) {
        mappedUnifiedAlbums.add(unifiedAlbumId)
        if (!subsonicAlbumId.isNullOrBlank()) {
            registerMapping(unifiedAlbumId, subsonicAlbumId)
        }
        val cover = subsonicCoverId?.takeIf { it.isNotBlank() } ?: subsonicAlbumId?.takeIf { it.isNotBlank() }
        if (cover != null) {
            retroToSubsonicCoverMap[unifiedAlbumId] = cover
        }
        if (localAlbumId != null && localAlbumId > 0) {
            retroToLocalAlbumMap[unifiedAlbumId] = localAlbumId
        }
    }

    fun registerArtistMappings(
        unifiedArtistId: Long,
        localArtistId: Long?,
        subsonicArtistId: String?,
        subsonicCoverId: String? = null
    ) {
        if (!subsonicArtistId.isNullOrBlank()) {
            registerMapping(unifiedArtistId, subsonicArtistId)
        }
        val cover = subsonicCoverId?.takeIf { it.isNotBlank() } ?: subsonicArtistId?.takeIf { it.isNotBlank() }
        if (cover != null) {
            retroToSubsonicCoverMap[unifiedArtistId] = cover
        }
        if (localArtistId != null && localArtistId > 0) {
            retroToLocalArtistMap[unifiedArtistId] = localArtistId
        }
    }

    fun registerMapping(retroId: Long, subsonicId: String) {
        if (subsonicId.isNotBlank()) {
            subsonicToRetroMap[subsonicId] = retroId
            retroToSubsonicMap[retroId] = subsonicId
        }
    }

    fun registerLocalMapping(retroId: Long, localMediaStoreId: Long) {
        if (localMediaStoreId > 0) {
            retroToLocalSongMap[retroId] = localMediaStoreId
        }
    }

    fun toLocalMediaStoreId(retroId: Long): Long? = retroToLocalSongMap[retroId]

    fun registerLocalAlbumMapping(retroId: Long, localAlbumId: Long) {
        mappedUnifiedAlbums.add(retroId)
        if (localAlbumId > 0) {
            retroToLocalAlbumMap[retroId] = localAlbumId
        }
    }

    fun toLocalAlbumId(retroId: Long): Long? = retroToLocalAlbumMap[retroId]

    /**
     * Returns true if [albumId] is a known unified-catalog ID.
     * Prevents callers from passing Room auto-increment IDs straight to MediaStore when no localAlbumId exists.
     */
    fun isUnifiedAlbumId(albumId: Long): Boolean = mappedUnifiedAlbums.contains(albumId)

    fun isUnifiedSongId(songId: Long): Boolean = mappedUnifiedSongs.contains(songId)

    fun registerLocalArtistMapping(retroId: Long, localArtistId: Long) {
        if (localArtistId > 0) {
            retroToLocalArtistMap[retroId] = localArtistId
        }
    }

    fun toLocalArtistId(retroId: Long): Long? = retroToLocalArtistMap[retroId]

    fun toSubsonicCoverId(retroId: Long): String? =
        retroToSubsonicCoverMap[retroId] ?: retroToSubsonicMap[retroId]

    fun toRetroId(subsonicId: String): Long {
        if (subsonicId.isBlank()) return -1L
        subsonicToRetroMap[subsonicId]?.let { return it }

        var hash = -3750763034362895579L
        for (b in subsonicId.toByteArray(Charsets.UTF_8)) {
            hash = hash xor (b.toLong() and 0xffL)
            hash *= 1099511628211L
        }
        val positiveHash = abs(hash)
        val retroId = SUBSONIC_ID_OFFSET + (positiveHash % (Long.MAX_VALUE / 4))

        subsonicToRetroMap[subsonicId] = retroId
        retroToSubsonicMap[retroId] = subsonicId
        return retroId
    }

    fun toSubsonicId(retroId: Long): String? {
        return retroToSubsonicMap[retroId]
    }

    fun isSubsonicId(id: Long): Boolean {
        return id < 0 || retroToSubsonicMap.containsKey(id)
    }

    fun hasLocalFile(song: Song): Boolean {
        if (song.data.isBlank() || song.data.startsWith("http://") || song.data.startsWith("https://")) {
            return false
        }
        return java.io.File(song.data).exists()
    }

    fun getCachedSong(retroId: Long): SubsonicSong? = songCache[retroId]

    suspend fun getSongDetails(retroId: Long): SubsonicSong? {
        songCache[retroId]?.let { return it }
        val subId = toSubsonicId(retroId) ?: return null
        return try {
            val api = SubsonicClientFactory.getApi() ?: return null
            val response = api.getSong(subId)
            val subSong = response.response.song
            if (subSong != null) {
                songCache[retroId] = subSong
            }
            subSong
        } catch (_: Exception) {
            null
        }
    }

    fun SubsonicSong.toSong(): Song {
        val sId = toRetroId(id)
        val aId = albumId?.let { toRetroId(it) } ?: toRetroId("album_${album ?: ""}")
        val resolvedArtist = effectiveArtist
        val resolvedAlbumArtist = effectiveAlbumArtist ?: resolvedArtist
        val artId = artistId?.let { toRetroId(it) } ?: toRetroId("artist_$resolvedArtist")
        val streamUrl = SubsonicClientFactory.buildStreamUrl(id)

        val coverId = coverArt?.takeIf { it.isNotBlank() } ?: id
        retroToSubsonicCoverMap[sId] = coverId
        if (!albumId.isNullOrBlank()) {
            retroToSubsonicCoverMap.putIfAbsent(aId, coverArt?.takeIf { it.isNotBlank() } ?: albumId)
        }
        songCache[sId] = this

        return Song(
            id = sId,
            title = title,
            trackNumber = track ?: 0,
            year = year ?: 0,
            duration = duration * 1000L,
            data = streamUrl,
            dateModified = parseIsoEpochSeconds(created),
            albumId = aId,
            albumName = album ?: "",
            artistId = artId,
            artistName = resolvedArtist,
            composer = null,
            albumArtist = resolvedAlbumArtist
        )
    }

    fun SubsonicAlbum.toAlbum(songs: List<Song> = emptyList()): Album {
        val aId = toRetroId(id)
        val resolvedArtist = effectiveArtist
        val artId = artistId?.let { toRetroId(it) } ?: toRetroId("artist_$resolvedArtist")
        val albumCoverId = coverArt?.takeIf { it.isNotBlank() } ?: id
        retroToSubsonicCoverMap[aId] = albumCoverId

        val effectiveSongs = if (songs.isNotEmpty()) {
            songs
        } else {
            val count = if (songCount > 0) songCount else 1
            (0 until count).map { i ->
                Song(
                    id = toRetroId("album_song_${id}_$i"),
                    title = displayTitle,
                    trackNumber = i + 1,
                    year = year ?: 0,
                    duration = if (duration > 0) (duration * 1000L) / count else 0L,
                    data = SubsonicClientFactory.buildStreamUrl(id),
                    dateModified = 0L,
                    albumId = aId,
                    albumName = displayTitle,
                    artistId = artId,
                    artistName = resolvedArtist,
                    composer = null,
                    albumArtist = resolvedArtist
                )
            }
        }
        return Album(id = aId, songs = effectiveSongs)
    }

    fun SubsonicArtist.toArtist(albums: List<Album> = emptyList()): Artist {
        val artId = toRetroId(id)
        val artistCover = coverArt?.takeIf { it.isNotBlank() } ?: id
        retroToSubsonicCoverMap[artId] = artistCover
        val artist = Artist(artId, albums)
        artist.name = name
        return artist
    }

    fun SubsonicPlaylist.toPlaylist(): Playlist {
        val pId = toRetroId(id)
        return Playlist(id = pId, name = name)
    }

    fun SubsonicGenre.toGenre(): Genre {
        val gId = toRetroId(value)
        return Genre(id = gId, name = value, songCount = songCount)
    }

    private fun parseIsoEpochSeconds(iso: String?): Long {
        if (iso.isNullOrBlank()) return 0L
        return try {
            val normalized = iso.replace("Z", "+0000")
                .replace(Regex("([+-]\\d{2}):(\\d{2})$"), "$1$2")
            val formats = arrayOf(
                "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
                "yyyy-MM-dd'T'HH:mm:ssZ",
                "yyyy-MM-dd'T'HH:mm:ss",
                "yyyy-MM-dd"
            )
            for (pattern in formats) {
                try {
                    val sdf = java.text.SimpleDateFormat(pattern, java.util.Locale.US).apply {
                        timeZone = java.util.TimeZone.getTimeZone("UTC")
                    }
                    val date = sdf.parse(normalized)
                    if (date != null) return date.time / 1000L
                } catch (_: Exception) {
                }
            }
            0L
        } catch (_: Exception) {
            0L
        }
    }
}
