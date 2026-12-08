package code.name.monkey.retromusic.db.catalog

import android.content.Context
import code.name.monkey.retromusic.db.catalog.UnifiedSongEntity.Companion.SOURCE_BOTH
import code.name.monkey.retromusic.db.catalog.UnifiedSongEntity.Companion.SOURCE_LOCAL
import code.name.monkey.retromusic.db.catalog.UnifiedSongEntity.Companion.SOURCE_SERVER
import code.name.monkey.retromusic.model.Song
import code.name.monkey.retromusic.network.subsonic.SubsonicClientFactory
import code.name.monkey.retromusic.network.subsonic.SubsonicMapper
import code.name.monkey.retromusic.network.subsonic.SubsonicPreferences
import code.name.monkey.retromusic.repository.AlbumRepository
import code.name.monkey.retromusic.repository.ArtistRepository
import code.name.monkey.retromusic.repository.GenreRepository
import code.name.monkey.retromusic.repository.SongRepository
import code.name.monkey.retromusic.repository.SubsonicRepository
import code.name.monkey.retromusic.util.logD
import code.name.monkey.retromusic.util.logE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

class MusicCatalogSyncEngine(
    private val context: Context,
    private val dao: UnifiedMusicDao,
    private val subsonicRepo: SubsonicRepository
) {

    private val syncMutex = Mutex()

    @Volatile
    var isSyncing: Boolean = false
        private set

    @Volatile
    private var lastSyncTimestampMs: Long = 0L

    private sealed class ServerFetchResult {
        data class Success(
            val songs: List<ServerSongDraft>,
            val albumIds: Map<String, String>,
            val albumCovers: Map<String, String>,
            val artistIds: Map<String, String>,
            val artistCovers: Map<String, String>
        ) : ServerFetchResult()

        data object Disabled : ServerFetchResult()
        data object Error : ServerFetchResult()
    }

    private data class ServerSongDraft(
        val title: String,
        val trackNumber: Int,
        val discNumber: Int,
        val year: Int,
        val durationMs: Long,
        val dateModified: Long,
        val albumName: String,
        val artistName: String,
        val albumArtist: String?,
        val genreName: String?,
        val subsonicId: String,
        val subsonicAlbumId: String?,
        val subsonicArtistId: String?,
        val subsonicCoverArt: String?
    )

    private data class MergedSongDraft(
        val id: Long,
        val title: String,
        val trackNumber: Int,
        val discNumber: Int,
        val year: Int,
        val duration: Long,
        val localPath: String?,
        val dateModified: Long,
        val albumName: String,
        val artistName: String,
        val composer: String?,
        val albumArtist: String?,
        val localMediaStoreId: Long?,
        val localAlbumId: Long?,
        val localArtistId: Long?,
        val subsonicId: String?,
        val subsonicAlbumId: String?,
        val subsonicArtistId: String?,
        val subsonicCoverArt: String?,
        val source: Int,
        val genreName: String?,
        val albumKey: String,
        val artistKey: String,
        val mergeKey: String,
        val fallbackKey: String
    )

    suspend fun syncAll(
        songRepo: SongRepository,
        albumRepo: AlbumRepository,
        artistRepo: ArtistRepository,
        genreRepo: GenreRepository,
        forceServerSync: Boolean = false
    ) = syncCatalog(songRepo, albumRepo, artistRepo, genreRepo, forceServerSync)

    suspend fun syncIfStale(
        songRepo: SongRepository,
        albumRepo: AlbumRepository,
        artistRepo: ArtistRepository,
        genreRepo: GenreRepository,
        maxAgeMs: Long = DEFAULT_SYNC_INTERVAL_MS
    ) {
        val now = System.currentTimeMillis()
        if (now - lastSyncTimestampMs < maxAgeMs && dao.getSongCount() > 0) return
        syncCatalog(songRepo, albumRepo, artistRepo, genreRepo, forceServerSync = false)
    }

    suspend fun syncLocalCatalog(
        songRepo: SongRepository,
        albumRepo: AlbumRepository,
        artistRepo: ArtistRepository,
        genreRepo: GenreRepository
    ) = syncCatalog(songRepo, albumRepo, artistRepo, genreRepo, forceServerSync = false)

    suspend fun syncNavidromeCatalog() {
        // Legacy hook preserved; callers should invoke syncCatalog with repositories when available
        logD("MusicCatalogSyncEngine: Use syncCatalog(...) for full unified catalog reconciliation.")
    }

    suspend fun syncCatalog(
        songRepo: SongRepository,
        albumRepo: AlbumRepository,
        artistRepo: ArtistRepository,
        genreRepo: GenreRepository,
        forceServerSync: Boolean = false
    ) = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            isSyncing = true
            try {
                logD("MusicCatalogSyncEngine: Starting unified catalog sync...")

                val localSongs = try {
                    songRepo.songs()
                } catch (e: Exception) {
                    logE("MusicCatalogSyncEngine: Failed reading local songs: ${e.message}")
                    emptyList()
                }

                val localAlbumIds = HashMap<String, Long>()
                val localArtistIds = HashMap<String, Long>()
                for (song in localSongs) {
                    val albKey = CatalogKeyNormalizer.albumKey(song.albumName, song.albumArtist, song.artistName)
                    if (song.albumId > 0) localAlbumIds.putIfAbsent(albKey, song.albumId)
                    val artKey = CatalogKeyNormalizer.artistKey(
                        CatalogKeyNormalizer.effectiveAlbumArtist(song.albumArtist, song.artistName)
                    )
                    if (song.artistId > 0) localArtistIds.putIfAbsent(artKey, song.artistId)
                }
                try {
                    for (album in albumRepo.albums()) {
                        if (album.id > 0) {
                            val key = CatalogKeyNormalizer.albumKey(album.title, album.albumArtist, album.artistName)
                            localAlbumIds[key] = album.id
                        }
                    }
                    for (artist in artistRepo.artists()) {
                        if (artist.id > 0) {
                            val key = CatalogKeyNormalizer.artistKey(artist.name)
                            localArtistIds[key] = artist.id
                        }
                    }
                } catch (e: Exception) {
                    logE("MusicCatalogSyncEngine: Error reading local album/artist IDs: ${e.message}")
                }

                val existingSongs = dao.getAllSongs()
                val existingAlbums = dao.getAllAlbums()
                val existingArtists = dao.getAllArtists()

                val existingByLocalId = HashMap<Long, UnifiedSongEntity>()
                val existingBySubId = HashMap<String, UnifiedSongEntity>()
                val existingByFingerprint = HashMap<String, UnifiedSongEntity>()
                for (s in existingSongs) {
                    s.localMediaStoreId?.let { if (it > 0) existingByLocalId[it] = s }
                    s.subsonicId?.takeIf { it.isNotBlank() }?.let { existingBySubId[it] = s }
                    if (s.fingerprint.isNotBlank()) existingByFingerprint[s.fingerprint] = s
                }
                val existingAlbumsByKey = existingAlbums.associateBy { it.albumKey }
                val existingArtistsByKey = existingArtists.associateBy { it.artistKey }

                val serverResult = if (SubsonicPreferences.isActive || (forceServerSync && SubsonicPreferences.isConfigured)) {
                    fetchServerCatalog()
                } else {
                    ServerFetchResult.Disabled
                }

                val serverSongs: List<ServerSongDraft>
                val serverAlbumIds = HashMap<String, String>()
                val serverAlbumCovers = HashMap<String, String>()
                val serverArtistIds = HashMap<String, String>()
                val serverArtistCovers = HashMap<String, String>()

                when (serverResult) {
                    is ServerFetchResult.Success -> {
                        serverSongs = serverResult.songs
                        serverAlbumIds.putAll(serverResult.albumIds)
                        serverAlbumCovers.putAll(serverResult.albumCovers)
                        serverArtistIds.putAll(serverResult.artistIds)
                        serverArtistCovers.putAll(serverResult.artistCovers)
                    }
                    ServerFetchResult.Error -> {
                        // Offline/error resilience: preserve cached server songs while still refreshing local files
                        logD("MusicCatalogSyncEngine: Server unreachable; keeping cached server entries.")
                        serverSongs = existingSongs
                            .filter { !it.subsonicId.isNullOrBlank() }
                            .map { cached ->
                                val parentAlbum = existingAlbums.firstOrNull { it.id == cached.albumId }
                                val parentArtist = existingArtists.firstOrNull { it.id == cached.artistId }
                                parentAlbum?.subsonicAlbumId?.let { serverAlbumIds[parentAlbum.albumKey] = it }
                                parentAlbum?.subsonicCoverArt?.let { serverAlbumCovers[parentAlbum.albumKey] = it }
                                parentArtist?.subsonicArtistId?.let { serverArtistIds[parentArtist.artistKey] = it }
                                parentArtist?.subsonicCoverArt?.let { serverArtistCovers[parentArtist.artistKey] = it }
                                ServerSongDraft(
                                    title = cached.title,
                                    trackNumber = cached.trackNumber,
                                    discNumber = cached.discNumber,
                                    year = cached.year,
                                    durationMs = cached.duration,
                                    dateModified = cached.dateModified,
                                    albumName = cached.albumName,
                                    artistName = cached.artistName,
                                    albumArtist = cached.albumArtist,
                                    genreName = cached.genreName,
                                    subsonicId = cached.subsonicId!!,
                                    subsonicAlbumId = parentAlbum?.subsonicAlbumId,
                                    subsonicArtistId = parentArtist?.subsonicArtistId,
                                    subsonicCoverArt = cached.subsonicCoverArt
                                )
                            }
                    }
                    ServerFetchResult.Disabled -> {
                        serverSongs = emptyList()
                    }
                }

                // 1. Seed merged drafts from local songs
                val drafts = ArrayList<MergedSongDraft>(localSongs.size + serverSongs.size)
                val byMergeKey = HashMap<String, MutableList<Int>>()
                val byFallbackKey = HashMap<String, MutableList<Int>>()
                val matchedLocalIndices = HashSet<Int>()

                for (local in localSongs) {
                    val (disc, track) = CatalogKeyNormalizer.normalizeDiscAndTrack(0, local.trackNumber)
                    val effAlbumArtist = CatalogKeyNormalizer.effectiveAlbumArtist(local.albumArtist, local.artistName)
                        .ifBlank { null }
                    val albKey = CatalogKeyNormalizer.albumKey(local.albumName, effAlbumArtist, local.artistName)
                    val artKey = CatalogKeyNormalizer.artistKey(effAlbumArtist ?: local.artistName)
                    val mKey = CatalogKeyNormalizer.songMergeKey(local.title, albKey)
                    val fKey = CatalogKeyNormalizer.fallbackTrackKey(local.title, local.artistName)
                    val preservedId = existingByLocalId[local.id]?.id
                        ?: existingByFingerprint[mKey]?.id
                        ?: 0L

                    val idx = drafts.size
                    drafts.add(
                        MergedSongDraft(
                            id = preservedId,
                            title = local.title,
                            trackNumber = track,
                            discNumber = disc,
                            year = local.year,
                            duration = local.duration,
                            localPath = local.data,
                            dateModified = local.dateModified,
                            albumName = local.albumName,
                            artistName = local.artistName,
                            composer = local.composer,
                            albumArtist = effAlbumArtist,
                            localMediaStoreId = local.id,
                            localAlbumId = local.albumId.takeIf { it > 0 },
                            localArtistId = local.artistId.takeIf { it > 0 },
                            subsonicId = null,
                            subsonicAlbumId = null,
                            subsonicArtistId = null,
                            subsonicCoverArt = null,
                            source = SOURCE_LOCAL,
                            genreName = null,
                            albumKey = albKey,
                            artistKey = artKey,
                            mergeKey = mKey,
                            fallbackKey = fKey
                        )
                    )
                    byMergeKey.getOrPut(mKey) { mutableListOf() }.add(idx)
                    byFallbackKey.getOrPut(fKey) { mutableListOf() }.add(idx)
                }

                // 2. Merge or append server songs without duplicates
                val seenSubsonicIds = HashSet<String>()
                for (remote in serverSongs) {
                    if (!seenSubsonicIds.add(remote.subsonicId)) continue

                    val (disc, track) = CatalogKeyNormalizer.normalizeDiscAndTrack(remote.discNumber, remote.trackNumber)
                    val effAlbumArtist = CatalogKeyNormalizer.effectiveAlbumArtist(remote.albumArtist, remote.artistName)
                        .ifBlank { null }
                    val albKey = CatalogKeyNormalizer.albumKey(remote.albumName, effAlbumArtist, remote.artistName)
                    val artKey = CatalogKeyNormalizer.artistKey(effAlbumArtist ?: remote.artistName)
                    val mKey = CatalogKeyNormalizer.songMergeKey(remote.title, albKey)
                    val fKey = CatalogKeyNormalizer.fallbackTrackKey(remote.title, remote.artistName)

                    val matchIndex = findBestLocalMatch(
                        drafts = drafts,
                        matchedIndices = matchedLocalIndices,
                        sameAlbumCandidates = byMergeKey[mKey],
                        fallbackCandidates = byFallbackKey[fKey],
                        remoteTrack = track,
                        remoteDuration = remote.durationMs
                    )

                    if (matchIndex != null) {
                        matchedLocalIndices.add(matchIndex)
                        val localDraft = drafts[matchIndex]
                        drafts[matchIndex] = localDraft.copy(
                            subsonicId = remote.subsonicId,
                            subsonicAlbumId = remote.subsonicAlbumId,
                            subsonicArtistId = remote.subsonicArtistId,
                            subsonicCoverArt = remote.subsonicCoverArt,
                            source = SOURCE_BOTH,
                            genreName = localDraft.genreName ?: remote.genreName,
                            year = if (localDraft.year > 0) localDraft.year else remote.year,
                            albumArtist = localDraft.albumArtist ?: effAlbumArtist
                        )
                    } else {
                        val preservedId = existingBySubId[remote.subsonicId]?.id
                            ?: existingByFingerprint[mKey]?.takeIf { it.source == SOURCE_SERVER }?.id
                            ?: 0L
                        drafts.add(
                            MergedSongDraft(
                                id = preservedId,
                                title = remote.title,
                                trackNumber = track,
                                discNumber = disc,
                                year = remote.year,
                                duration = remote.durationMs,
                                localPath = null,
                                dateModified = remote.dateModified,
                                albumName = remote.albumName,
                                artistName = remote.artistName,
                                composer = null,
                                albumArtist = effAlbumArtist,
                                localMediaStoreId = null,
                                localAlbumId = null,
                                localArtistId = null,
                                subsonicId = remote.subsonicId,
                                subsonicAlbumId = remote.subsonicAlbumId,
                                subsonicArtistId = remote.subsonicArtistId,
                                subsonicCoverArt = remote.subsonicCoverArt,
                                source = SOURCE_SERVER,
                                genreName = remote.genreName,
                                albumKey = albKey,
                                artistKey = artKey,
                                mergeKey = mKey,
                                fallbackKey = fKey
                            )
                        )
                    }
                }

                // 3. Build unified Artists
                val albumsGroupedByKey = drafts.groupBy { it.albumKey }
                val artistsGroupedByKey = albumsGroupedByKey.values.groupBy { it.first().artistKey }

                val artistEntities = ArrayList<UnifiedArtistEntity>(artistsGroupedByKey.size)
                for ((artKey, artistAlbumGroups) in artistsGroupedByKey) {
                    val allArtistSongs = artistAlbumGroups.flatten()
                    val sample = allArtistSongs.first()
                    val existing = existingArtistsByKey[artKey]

                    val hasLocal = allArtistSongs.any { it.source == SOURCE_LOCAL || it.source == SOURCE_BOTH }
                    val hasServer = allArtistSongs.any { it.source == SOURCE_SERVER || it.source == SOURCE_BOTH }
                    val source = combineSource(hasLocal, hasServer)

                    val resolvedLocalArtistId = localArtistIds[artKey]
                        ?: allArtistSongs.firstNotNullOfOrNull { it.localArtistId }
                        ?: existing?.localArtistId
                    val resolvedSubArtistId = serverArtistIds[artKey]
                        ?: allArtistSongs.firstNotNullOfOrNull { it.subsonicArtistId }
                        ?: existing?.subsonicArtistId
                    val resolvedSubCover = serverArtistCovers[artKey]
                        ?: serverAlbumCovers[sample.albumKey]
                        ?: allArtistSongs.firstNotNullOfOrNull { it.subsonicCoverArt }
                        ?: existing?.subsonicCoverArt

                    val displayName = sample.albumArtist?.takeIf { !CatalogKeyNormalizer.isUnknownArtist(it) }
                        ?: sample.artistName.ifBlank { "Unknown Artist" }

                    artistEntities.add(
                        UnifiedArtistEntity(
                            id = existing?.id ?: 0L,
                            name = displayName,
                            songCount = allArtistSongs.size,
                            albumCount = artistAlbumGroups.size,
                            localArtistId = resolvedLocalArtistId,
                            subsonicArtistId = resolvedSubArtistId,
                            subsonicCoverArt = resolvedSubCover,
                            coverArtUrl = resolvedSubCover?.let { SubsonicClientFactory.buildCoverArtBaseUrl(it) },
                            source = source,
                            artistKey = artKey
                        )
                    )
                }

                // 4. Build unified Genres (local MediaStore genres + remote genres)
                val localGenres = try {
                    genreRepo.genres()
                } catch (e: Exception) {
                    logE("MusicCatalogSyncEngine: Error syncing genres: ${e.message}")
                    emptyList()
                }
                val genreMap = LinkedHashMap<String, UnifiedGenreEntity>()
                for (g in localGenres) {
                    genreMap[g.name.trim().lowercase()] = UnifiedGenreEntity(
                        id = g.id,
                        name = g.name,
                        songCount = g.songCount
                    )
                }
                val remoteGenreCounts = HashMap<String, Int>()
                for (d in drafts) {
                    if (d.source == SOURCE_SERVER) {
                        val gName = d.genreName?.trim()?.takeIf { it.isNotBlank() } ?: continue
                        remoteGenreCounts[gName] = (remoteGenreCounts[gName] ?: 0) + 1
                    }
                }
                for ((gName, count) in remoteGenreCounts) {
                    val key = gName.lowercase()
                    val existing = genreMap[key]
                    if (existing != null) {
                        genreMap[key] = existing.copy(songCount = existing.songCount + count)
                    } else {
                        genreMap[key] = UnifiedGenreEntity(id = 0L, name = gName, songCount = count)
                    }
                }

                // 5. Commit atomically in a single Room @Transaction
                val usedFingerprints = HashSet<String>(drafts.size)
                val usedIds = HashSet<Long>(drafts.size)

                dao.replaceCatalog(
                    artists = artistEntities,
                    albumsBuilder = { savedArtists ->
                        val albumEntities = ArrayList<UnifiedAlbumEntity>(albumsGroupedByKey.size)
                        for ((albKey, songs) in albumsGroupedByKey) {
                            val sample = songs.first()
                            val existing = existingAlbumsByKey[albKey]
                            val parentArtist = savedArtists[sample.artistKey]

                            val hasLocal = songs.any { it.source == SOURCE_LOCAL || it.source == SOURCE_BOTH }
                            val hasServer = songs.any { it.source == SOURCE_SERVER || it.source == SOURCE_BOTH }
                            val source = combineSource(hasLocal, hasServer)

                            val resolvedLocalAlbumId = localAlbumIds[albKey]
                                ?: songs.firstNotNullOfOrNull { it.localAlbumId }
                                ?: existing?.localAlbumId
                            val resolvedSubAlbumId = serverAlbumIds[albKey]
                                ?: songs.firstNotNullOfOrNull { it.subsonicAlbumId }
                                ?: existing?.subsonicAlbumId
                            val resolvedSubCover = serverAlbumCovers[albKey]
                                ?: songs.firstNotNullOfOrNull { it.subsonicCoverArt }
                                ?: resolvedSubAlbumId
                                ?: existing?.subsonicCoverArt

                            albumEntities.add(
                                UnifiedAlbumEntity(
                                    id = existing?.id ?: 0L,
                                    title = sample.albumName.ifBlank { "Unknown Album" },
                                    artistId = parentArtist?.id ?: 0L,
                                    artistName = sample.albumArtist?.takeIf { !CatalogKeyNormalizer.isUnknownArtist(it) }
                                        ?: sample.artistName,
                                    albumArtist = sample.albumArtist,
                                    year = songs.maxOfOrNull { it.year } ?: 0,
                                    songCount = songs.size,
                                    dateModified = songs.maxOfOrNull { it.dateModified } ?: 0L,
                                    localAlbumId = resolvedLocalAlbumId,
                                    subsonicAlbumId = resolvedSubAlbumId,
                                    subsonicCoverArt = resolvedSubCover,
                                    coverArtUrl = resolvedSubCover?.let { SubsonicClientFactory.buildCoverArtBaseUrl(it) },
                                    source = source,
                                    albumKey = albKey
                                )
                            )
                        }
                        albumEntities
                    },
                    songsBuilder = { savedArtists, savedAlbums ->
                        val songEntities = ArrayList<UnifiedSongEntity>(drafts.size)
                        for ((idx, draft) in drafts.withIndex()) {
                            val parentAlbum = savedAlbums[draft.albumKey]
                            val parentArtist = savedArtists[draft.artistKey]

                            var uniqueFp = draft.mergeKey
                            if (!usedFingerprints.add(uniqueFp)) {
                                uniqueFp = "${draft.mergeKey}|||${draft.discNumber}:${draft.trackNumber}"
                                if (!usedFingerprints.add(uniqueFp)) {
                                    uniqueFp = "${draft.mergeKey}|||$idx"
                                    usedFingerprints.add(uniqueFp)
                                }
                            }

                            val safeId = if (draft.id > 0L && usedIds.add(draft.id)) draft.id else 0L

                            songEntities.add(
                                UnifiedSongEntity(
                                    id = safeId,
                                    title = draft.title,
                                    trackNumber = draft.trackNumber,
                                    discNumber = draft.discNumber,
                                    year = draft.year,
                                    duration = draft.duration,
                                    localPath = draft.localPath,
                                    dateModified = draft.dateModified,
                                    albumId = parentAlbum?.id ?: 0L,
                                    albumName = draft.albumName,
                                    artistId = parentArtist?.id ?: 0L,
                                    artistName = draft.artistName,
                                    composer = draft.composer,
                                    albumArtist = draft.albumArtist,
                                    localMediaStoreId = draft.localMediaStoreId,
                                    subsonicId = draft.subsonicId,
                                    subsonicCoverArt = draft.subsonicCoverArt,
                                    source = draft.source,
                                    genreName = draft.genreName,
                                    fingerprint = uniqueFp
                                )
                            )
                        }
                        songEntities
                    },
                    genres = genreMap.values.toList()
                )

                warmMappingsFromDao()
                lastSyncTimestampMs = System.currentTimeMillis()
                logD("MusicCatalogSyncEngine: Sync completed (${drafts.size} unified songs, ${albumsGroupedByKey.size} albums, ${artistsGroupedByKey.size} artists).")
            } catch (e: Exception) {
                logE("MusicCatalogSyncEngine: Sync failed: ${e.message}")
            } finally {
                isSyncing = false
            }
        }
    }

    suspend fun warmMappingsFromDao() = withContext(Dispatchers.IO) {
        SubsonicMapper.clearCatalogMappings()
        for (song in dao.getAllSongs()) {
            SubsonicMapper.registerSongMappings(
                unifiedId = song.id,
                localMediaStoreId = song.localMediaStoreId,
                subsonicId = song.subsonicId,
                subsonicCoverId = song.subsonicCoverArt
            )
        }
        for (album in dao.getAllAlbums()) {
            SubsonicMapper.registerAlbumMappings(
                unifiedAlbumId = album.id,
                localAlbumId = album.localAlbumId,
                subsonicAlbumId = album.subsonicAlbumId,
                subsonicCoverId = album.subsonicCoverArt
            )
        }
        for (artist in dao.getAllArtists()) {
            SubsonicMapper.registerArtistMappings(
                unifiedArtistId = artist.id,
                localArtistId = artist.localArtistId,
                subsonicArtistId = artist.subsonicArtistId,
                subsonicCoverId = artist.subsonicCoverArt
            )
        }
    }

    private suspend fun fetchServerCatalog(): ServerFetchResult {
        val api = SubsonicClientFactory.getApi() ?: return ServerFetchResult.Error
        return try {
            // Paginate getAlbumList2 completely
            val pageSize = 500
            var offset = 0
            val albumSummaries = mutableListOf<code.name.monkey.retromusic.network.subsonic.model.SubsonicAlbum>()
            val seenAlbumIds = HashSet<String>()

            while (offset < 50_000) {
                val resp = api.getAlbumList2(type = "alphabeticalByName", size = pageSize, offset = offset)
                if (!resp.response.isOk) {
                    return ServerFetchResult.Error
                }
                val page = resp.response.albumList2?.album ?: break
                if (page.isEmpty()) break
                var added = 0
                for (item in page) {
                    if (seenAlbumIds.add(item.id)) {
                        albumSummaries.add(item)
                        added++
                    }
                }
                if (page.size < pageSize || added == 0) break
                offset += page.size
            }

            // Optional artist cover map
            val artistIds = ConcurrentHashMap<String, String>()
            val artistCovers = ConcurrentHashMap<String, String>()
            try {
                val artistsResp = api.getArtists()
                artistsResp.response.artists?.index?.forEach { idx ->
                    idx.artist?.forEach { subArt ->
                        val aKey = CatalogKeyNormalizer.artistKey(subArt.name)
                        artistIds[aKey] = subArt.id
                        subArt.coverArt?.takeIf { it.isNotBlank() }?.let { artistCovers[aKey] = it }
                    }
                }
            } catch (_: Exception) {
                // Artist index is optional; album metadata still builds artists
            }

            val albumIds = ConcurrentHashMap<String, String>()
            val albumCovers = ConcurrentHashMap<String, String>()
            val collectedSongs = coroutineScope {
                val semaphore = Semaphore(8)
                albumSummaries.map { summary ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val fullAlbum = try {
                                api.getAlbum(summary.id).response.album
                            } catch (_: Exception) {
                                null
                            } ?: return@async emptyList()

                            val albArtist = fullAlbum.effectiveArtist
                            val albTitle = fullAlbum.displayTitle
                            val albKey = CatalogKeyNormalizer.albumKey(albTitle, albArtist, albArtist)
                            albumIds[albKey] = fullAlbum.id
                            val albCover = fullAlbum.coverArt?.takeIf { it.isNotBlank() }
                                ?: summary.coverArt?.takeIf { it.isNotBlank() }
                                ?: fullAlbum.id
                            albumCovers[albKey] = albCover

                            val artKey = CatalogKeyNormalizer.artistKey(albArtist)
                            fullAlbum.artistId?.takeIf { it.isNotBlank() }?.let {
                                artistIds.putIfAbsent(artKey, it)
                            }

                            fullAlbum.songs.orEmpty().map { s ->
                                val songArtist = s.effectiveArtist.ifBlank { albArtist }
                                val songAlbumArtist = s.effectiveAlbumArtist ?: albArtist.takeIf { it.isNotBlank() }
                                val songAlbumName = s.album?.takeIf { it.isNotBlank() } ?: albTitle
                                val songCover = s.coverArt?.takeIf { it.isNotBlank() } ?: albCover
                                ServerSongDraft(
                                    title = s.title,
                                    trackNumber = s.track ?: 0,
                                    discNumber = s.discNumber ?: 0,
                                    year = s.year ?: fullAlbum.year ?: 0,
                                    durationMs = s.duration * 1000L,
                                    dateModified = parseCreatedEpoch(s.created),
                                    albumName = songAlbumName,
                                    artistName = songArtist,
                                    albumArtist = songAlbumArtist,
                                    genreName = s.genre ?: fullAlbum.genre,
                                    subsonicId = s.id,
                                    subsonicAlbumId = s.albumId ?: fullAlbum.id,
                                    subsonicArtistId = s.artistId ?: fullAlbum.artistId,
                                    subsonicCoverArt = songCover
                                )
                            }
                        }
                    }
                }.awaitAll().flatten()
            }

            ServerFetchResult.Success(
                songs = collectedSongs,
                albumIds = albumIds,
                albumCovers = albumCovers,
                artistIds = artistIds,
                artistCovers = artistCovers
            )
        } catch (e: Exception) {
            logE("MusicCatalogSyncEngine: fetchServerCatalog error: ${e.message}")
            ServerFetchResult.Error
        }
    }

    private fun findBestLocalMatch(
        drafts: List<MergedSongDraft>,
        matchedIndices: Set<Int>,
        sameAlbumCandidates: List<Int>?,
        fallbackCandidates: List<Int>?,
        remoteTrack: Int,
        remoteDuration: Long
    ): Int? {
        if (!sameAlbumCandidates.isNullOrEmpty()) {
            val available = sameAlbumCandidates.filter { it !in matchedIndices }
            if (available.size == 1) return available[0]
            if (available.size > 1) {
                return available.minByOrNull { idx ->
                    val d = drafts[idx]
                    val trackPenalty = if (remoteTrack > 0 && d.trackNumber == remoteTrack) 0L else 10_000L
                    trackPenalty + abs(d.duration - remoteDuration)
                }
            }
        }

        if (!fallbackCandidates.isNullOrEmpty()) {
            return fallbackCandidates
                .filter { it !in matchedIndices }
                .firstOrNull { idx ->
                    val d = drafts[idx]
                    val durationClose = remoteDuration > 0 && d.duration > 0 && abs(d.duration - remoteDuration) <= 4000L
                    val trackSame = remoteTrack > 0 && d.trackNumber == remoteTrack
                    durationClose || trackSame
                }
        }
        return null
    }

    private fun combineSource(hasLocal: Boolean, hasServer: Boolean): Int {
        return when {
            hasLocal && hasServer -> SOURCE_BOTH
            hasServer -> SOURCE_SERVER
            else -> SOURCE_LOCAL
        }
    }

    private fun parseCreatedEpoch(iso: String?): Long {
        if (iso.isNullOrBlank()) return 0L
        return try {
            val normalized = iso.replace("Z", "+0000")
                .replace(Regex("([+-]\\d{2}):(\\d{2})$"), "$1$2")
            val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }
            sdf.parse(normalized.substringBefore('.'))?.time?.div(1000L) ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    companion object {
        private const val DEFAULT_SYNC_INTERVAL_MS = 5 * 60 * 1000L
    }
}
