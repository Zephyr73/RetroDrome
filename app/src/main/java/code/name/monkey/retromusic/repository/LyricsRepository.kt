package code.name.monkey.retromusic.repository

import android.util.Log
import code.name.monkey.retromusic.db.lyrics.CachedLyricsDao
import code.name.monkey.retromusic.db.lyrics.CachedLyricsEntity
import code.name.monkey.retromusic.lyrics.LrcParser
import code.name.monkey.retromusic.lyrics.LyricsCandidate
import code.name.monkey.retromusic.lyrics.LyricsResult
import code.name.monkey.retromusic.lyrics.LyricsScorer
import code.name.monkey.retromusic.lyrics.LyricsSource
import code.name.monkey.retromusic.lyrics.LyricsUtils
import code.name.monkey.retromusic.lyrics.RomajiConverter
import code.name.monkey.retromusic.lyrics.TimedLine
import code.name.monkey.retromusic.model.Song
import code.name.monkey.retromusic.network.LrclibResponse
import code.name.monkey.retromusic.network.LrclibService
import code.name.monkey.retromusic.network.NeteaseService
import code.name.monkey.retromusic.network.subsonic.SubsonicClientFactory
import code.name.monkey.retromusic.network.subsonic.SubsonicMapper
import code.name.monkey.retromusic.network.subsonic.SubsonicPreferences
import code.name.monkey.retromusic.util.LyricUtil
import code.name.monkey.retromusic.util.PreferenceUtil
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File
import java.util.Locale

/**
 * Resolves lyrics across user selections, local files, Navidrome, LRCLIB, and NetEase
 * with a single canonical Room cache and deduplicated candidate search.
 */
class LyricsRepository(
    private val lrclibService: LrclibService,
    private val neteaseService: NeteaseService,
    private val cachedLyricsDao: CachedLyricsDao
) {

    companion object {
        private const val TAG = "LyricsRepository"
        private const val CACHE_TTL_MS = 14L * 24 * 60 * 60 * 1000
        private const val AUTO_SCORE_THRESHOLD_LRCLIB = 60
        private const val AUTO_SCORE_THRESHOLD_NETEASE = 65
        private const val MANUAL_SOURCE_PREFIX = "manual:"
    }

    private val gson = Gson()
    @Volatile
    private var evictedThisSession = false

    fun cleanTitle(title: String): String = LyricsUtils.cleanTitle(title)

    fun cleanArtist(artist: String): String = LyricsUtils.cleanArtist(artist)

    fun canonicalSongKey(song: Song): String {
        val artist = LyricsUtils.normalizeForComparison(cleanArtist(song.artistName))
        val title = LyricsUtils.normalizeForComparison(cleanTitle(song.title))
        if (title.isBlank() && artist.isBlank()) return "song_id:${song.id}"
        if (artist.isBlank()) {
            val album = LyricsUtils.normalizeForComparison(song.albumName)
            return if (album.isNotBlank()) "unknown:$album|||$title" else "song_id:${song.id}|||$title"
        }
        return "$artist|||$title"
    }

    private fun legacyKeys(song: Song): List<String> {
        val cleanA = cleanArtist(song.artistName).lowercase(Locale.ROOT)
        val cleanT = cleanTitle(song.title).lowercase(Locale.ROOT)
        val rawA = song.artistName.trim().lowercase(Locale.ROOT)
        val rawT = song.title.trim().lowercase(Locale.ROOT)
        return listOf("$cleanA|||$cleanT", "$rawA|||$rawT").distinct()
    }

    suspend fun getLyrics(song: Song): LyricsResult = withContext(Dispatchers.IO) {
        evictStaleCacheOnce()
        val key = canonicalSongKey(song)

        // 1. User's explicit/manual selection takes highest precedence
        tryManualSelection(song, key)?.let { return@withContext it }

        val isRemoteStream = song.data.startsWith("http://", ignoreCase = true) ||
            song.data.startsWith("https://", ignoreCase = true)

        // 2. Local .lrc sidecar & embedded synchronized tags
        if (!isRemoteStream) {
            tryLocalLrc(song)?.let { return@withContext it }
            tryEmbeddedSynced(song)?.let { return@withContext it }
        }

        // 3. Cached automatic result (not expired)
        tryCachedAutomatic(key)?.let { return@withContext it }

        // 4. Online / Navidrome server lyrics (prefer synced over plain)
        var navidromePlainFallback: LyricsResult.Plain? = null
        if (PreferenceUtil.isNavidromeLyricsEnabled && SubsonicPreferences.isActive) {
            when (val naviResult = tryNavidrome(song)) {
                is LyricsResult.Synced -> {
                    cacheAutomaticResult(key, naviResult, "navidrome")
                    return@withContext naviResult
                }
                is LyricsResult.Plain -> navidromePlainFallback = naviResult
                LyricsResult.None -> Unit
            }
        }

        if (PreferenceUtil.isLrclibEnabled) {
            tryLrclib(song)?.let { lrclibResult ->
                if (lrclibResult is LyricsResult.Synced || navidromePlainFallback == null) {
                    cacheAutomaticResult(key, lrclibResult, "lrclib")
                    return@withContext lrclibResult
                }
            }
        }

        if (PreferenceUtil.isNeteaseLyricsEnabled) {
            tryNetease(song)?.let { neteaseResult ->
                if (neteaseResult is LyricsResult.Synced || navidromePlainFallback == null) {
                    cacheAutomaticResult(key, neteaseResult, "netease")
                    return@withContext neteaseResult
                }
            }
        }

        if (navidromePlainFallback != null) {
            cacheAutomaticResult(key, navidromePlainFallback, "navidrome")
            return@withContext navidromePlainFallback
        }

        // 5. Embedded plain lyrics fallback
        if (!isRemoteStream) {
            tryEmbeddedPlain(song)?.let { return@withContext it }
        }

        LyricsResult.None
    }

    suspend fun searchCandidates(
        query: String,
        song: Song,
        libraryFilter: LyricsSource? = null
    ): List<LyricsCandidate> = withContext(Dispatchers.IO) {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty() && libraryFilter != LyricsSource.NAVIDROME) {
            return@withContext emptyList()
        }

        coroutineScope {
            val lrclibJob = if (libraryFilter == null || libraryFilter == LyricsSource.LRCLIB) {
                async { searchLrclibCandidates(trimmedQuery, song) }
            } else null

            val neteaseJob = if (libraryFilter == null || libraryFilter == LyricsSource.NETEASE) {
                async { searchNeteaseCandidates(trimmedQuery, song) }
            } else null

            val navidromeJob = if (
                (libraryFilter == null || libraryFilter == LyricsSource.NAVIDROME) &&
                SubsonicPreferences.isActive
            ) {
                async { fetchNavidromeCandidate(song) }
            } else null

            val combined = buildList {
                navidromeJob?.await()?.let { add(it) }
                lrclibJob?.await()?.let { addAll(it) }
                neteaseJob?.await()?.let { addAll(it) }
            }

            deduplicateAndRank(combined)
        }
    }

    suspend fun selectCandidate(song: Song, candidate: LyricsCandidate): LyricsResult = withContext(Dispatchers.IO) {
        val resolvedCandidate = if (
            candidate.library == LyricsSource.NETEASE &&
            candidate.syncedLyrics.isNullOrBlank() &&
            candidate.plainLyrics.isNullOrBlank() &&
            candidate.neteaseSongId != null
        ) {
            fetchNeteaseCandidateLyrics(candidate) ?: candidate
        } else {
            candidate
        }

        val synced = resolvedCandidate.syncedLyrics?.takeIf { it.isNotBlank() }
        val plain = resolvedCandidate.plainLyrics?.takeIf { it.isNotBlank() }
        val romaji = resolvedCandidate.romajiLyrics?.takeIf { it.isNotBlank() }
        val translation = resolvedCandidate.translationLyrics?.takeIf { it.isNotBlank() }

        val result = buildResult(
            syncedLyrics = synced,
            plainLyrics = plain,
            translationLyrics = translation,
            source = resolvedCandidate.library,
            cachedRomaji = romaji
        )

        saveManualLyricsInternal(
            song = song,
            syncedLyrics = synced,
            plainLyrics = plain,
            translationLyrics = translation,
            library = resolvedCandidate.library,
            providedRomaji = romaji
        )
        result
    }

    suspend fun saveManualLyrics(
        song: Song,
        syncedLyrics: String?,
        plainLyrics: String?,
        translationLyrics: String? = null,
        library: LyricsSource = LyricsSource.MANUAL
    ): LyricsResult = withContext(Dispatchers.IO) {
        saveManualLyricsInternal(song, syncedLyrics, plainLyrics, translationLyrics, library)
        buildResult(syncedLyrics, plainLyrics, translationLyrics, library)
    }

    suspend fun hasManualLyrics(song: Song): Boolean = withContext(Dispatchers.IO) {
        val key = canonicalSongKey(song)
        val primary = cachedLyricsDao.get(key)
        if (primary != null && (primary.isManualSelection || primary.source.startsWith("manual"))) {
            return@withContext true
        }
        legacyKeys(song).any { legKey ->
            val leg = cachedLyricsDao.get(legKey)
            leg != null && (leg.isManualSelection || leg.source.startsWith("manual"))
        }
    }

    suspend fun clearManualLyrics(song: Song) = withContext(Dispatchers.IO) {
        cachedLyricsDao.delete(canonicalSongKey(song))
        legacyKeys(song).forEach { cachedLyricsDao.delete(it) }
    }

    suspend fun updateRomajiCache(song: Song, romajiLrc: String?, romajiPlain: String?) = withContext(Dispatchers.IO) {
        val key = canonicalSongKey(song)
        val existing = cachedLyricsDao.get(key) ?: return@withContext
        val updatedRomaji = romajiLrc ?: romajiPlain ?: return@withContext
        cachedLyricsDao.upsert(existing.copy(romajiLyrics = updatedRomaji))
    }

    suspend fun getLyricsOffset(song: Song): Long = withContext(Dispatchers.IO) {
        val key = canonicalSongKey(song)
        val cached = cachedLyricsDao.get(key)
        if (cached != null && cached.offsetMs != 0L) {
            return@withContext cached.offsetMs
        }
        PreferenceUtil.getLyricsOffsetForKey(key, song.id)
    }

    suspend fun setLyricsOffset(song: Song, offsetMs: Long) = withContext(Dispatchers.IO) {
        val key = canonicalSongKey(song)
        PreferenceUtil.setLyricsOffsetForKey(key, song.id, offsetMs)
        cachedLyricsDao.updateOffset(key, offsetMs)
    }

    suspend fun fetchFromUrl(url: String): LyricsResult? = withContext(Dispatchers.IO) {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isEmpty()) return@withContext null
        try {
            val request = Request.Builder().url(trimmedUrl).build()
            SubsonicClientFactory.getOkHttpClient().newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string() ?: return@withContext null
                val trimmedBody = body.trim()
                if (trimmedBody.isEmpty()) return@withContext null

                if (trimmedBody.startsWith("{")) {
                    val lrclibResp = runCatching {
                        gson.fromJson(trimmedBody, LrclibResponse::class.java)
                    }.getOrNull()
                    if (lrclibResp != null) {
                        val synced = lrclibResp.syncedLyrics
                        if (!synced.isNullOrBlank()) {
                            val lines = LrcParser.parse(synced)
                            if (lines != null) {
                                return@withContext LyricsResult.Synced(
                                    lines = lines,
                                    source = LyricsSource.MANUAL,
                                    rawLrc = synced,
                                    plainText = lrclibResp.plainLyrics.orEmpty()
                                )
                            }
                        }
                        if (!lrclibResp.plainLyrics.isNullOrBlank()) {
                            return@withContext LyricsResult.Plain(lrclibResp.plainLyrics, LyricsSource.MANUAL)
                        }
                    }
                }

                if (LrcParser.isLrc(trimmedBody)) {
                    val lines = LrcParser.parse(trimmedBody)
                    if (lines != null) {
                        return@withContext LyricsResult.Synced(
                            lines = lines,
                            source = LyricsSource.MANUAL,
                            rawLrc = trimmedBody
                        )
                    }
                }
                LyricsResult.Plain(trimmedBody, LyricsSource.MANUAL)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching lyrics from URL: $trimmedUrl", e)
            null
        }
    }

    private suspend fun saveManualLyricsInternal(
        song: Song,
        syncedLyrics: String?,
        plainLyrics: String?,
        translationLyrics: String?,
        library: LyricsSource,
        providedRomaji: String? = null
    ) {
        val key = canonicalSongKey(song)
        val existingOffset = getLyricsOffset(song)
        val rawForRomaji = syncedLyrics?.takeIf { it.isNotBlank() } ?: plainLyrics.orEmpty()
        val romaji = providedRomaji?.takeIf { it.isNotBlank() } ?: when {
            syncedLyrics != null && RomajiConverter.needsTransliteration(syncedLyrics) ->
                RomajiConverter.transliterateLrc(syncedLyrics)
            plainLyrics != null && RomajiConverter.needsTransliteration(plainLyrics) ->
                RomajiConverter.transliterate(plainLyrics)
            rawForRomaji.isNotBlank() && RomajiConverter.needsTransliteration(rawForRomaji) ->
                RomajiConverter.transliterate(rawForRomaji)
            else -> null
        }

        // Remove any legacy keys before saving under canonical key
        legacyKeys(song).filter { it != key }.forEach { cachedLyricsDao.delete(it) }

        cachedLyricsDao.upsert(
            CachedLyricsEntity(
                songKey = key,
                syncedLyrics = syncedLyrics,
                plainLyrics = plainLyrics,
                romajiLyrics = romaji,
                translationLyrics = translationLyrics,
                source = "$MANUAL_SOURCE_PREFIX${library.name.lowercase(Locale.ROOT)}",
                fetchedAt = System.currentTimeMillis(),
                offsetMs = existingOffset,
                isManualSelection = true
            )
        )
    }

    private suspend fun evictStaleCacheOnce() {
        if (evictedThisSession) return
        evictedThisSession = true
        runCatching {
            cachedLyricsDao.evictNonManualOlderThan(System.currentTimeMillis() - CACHE_TTL_MS)
        }
    }

    private suspend fun tryManualSelection(song: Song, canonicalKey: String): LyricsResult? {
        val direct = cachedLyricsDao.get(canonicalKey)
        if (direct != null && (direct.isManualSelection || direct.source.startsWith("manual"))) {
            return entityToResult(direct, decodeManualSource(direct.source))
        }

        // One-time transparent migration from legacy manual key
        for (legKey in legacyKeys(song)) {
            if (legKey == canonicalKey) continue
            val legacy = cachedLyricsDao.get(legKey)
            if (legacy != null && (legacy.isManualSelection || legacy.source.startsWith("manual"))) {
                val migrated = legacy.copy(songKey = canonicalKey, isManualSelection = true)
                cachedLyricsDao.upsert(migrated)
                cachedLyricsDao.delete(legKey)
                return entityToResult(migrated, decodeManualSource(migrated.source))
            }
        }
        return null
    }

    private suspend fun tryCachedAutomatic(canonicalKey: String): LyricsResult? {
        val cached = cachedLyricsDao.get(canonicalKey) ?: return null
        if (cached.isManualSelection || cached.source.startsWith("manual")) {
            return entityToResult(cached, decodeManualSource(cached.source))
        }
        if (System.currentTimeMillis() - cached.fetchedAt > CACHE_TTL_MS) {
            cachedLyricsDao.delete(canonicalKey)
            return null
        }
        return entityToResult(cached, decodeAutomaticSource(cached.source))
    }

    private suspend fun cacheAutomaticResult(canonicalKey: String, result: LyricsResult, sourceName: String) {
        val existing = cachedLyricsDao.get(canonicalKey)
        if (existing != null && (existing.isManualSelection || existing.source.startsWith("manual"))) {
            return
        }
        val offset = existing?.offsetMs ?: 0L
        when (result) {
            is LyricsResult.Synced -> cachedLyricsDao.upsert(
                CachedLyricsEntity(
                    songKey = canonicalKey,
                    syncedLyrics = result.lrcContent,
                    plainLyrics = result.plainContent.takeIf { it.isNotBlank() },
                    romajiLyrics = result.romajiLrc,
                    translationLyrics = result.translationLrc,
                    source = sourceName,
                    fetchedAt = System.currentTimeMillis(),
                    offsetMs = offset,
                    isManualSelection = false
                )
            )
            is LyricsResult.Plain -> cachedLyricsDao.upsert(
                CachedLyricsEntity(
                    songKey = canonicalKey,
                    syncedLyrics = null,
                    plainLyrics = result.text,
                    romajiLyrics = result.romajiText,
                    translationLyrics = result.translationText,
                    source = sourceName,
                    fetchedAt = System.currentTimeMillis(),
                    offsetMs = offset,
                    isManualSelection = false
                )
            )
            LyricsResult.None -> Unit
        }
    }

    private fun entityToResult(entity: CachedLyricsEntity, source: LyricsSource): LyricsResult? {
        return buildResult(
            syncedLyrics = entity.syncedLyrics,
            plainLyrics = entity.plainLyrics,
            translationLyrics = entity.translationLyrics,
            source = source,
            cachedRomaji = entity.romajiLyrics
        )
    }

    private fun buildResult(
        syncedLyrics: String?,
        plainLyrics: String?,
        translationLyrics: String?,
        source: LyricsSource,
        cachedRomaji: String? = null
    ): LyricsResult {
        if (!syncedLyrics.isNullOrBlank()) {
            val lines = LrcParser.parse(syncedLyrics)
            if (!lines.isNullOrEmpty()) {
                val romajiLines = cachedRomaji?.let { LrcParser.parse(it) }
                val translationLines = translationLyrics?.let { LrcParser.parse(it) }
                return LyricsResult.Synced(
                    lines = lines,
                    source = source,
                    rawLrc = syncedLyrics,
                    plainText = plainLyrics.orEmpty(),
                    romajiLrc = cachedRomaji,
                    romajiLines = romajiLines,
                    translationLrc = translationLyrics,
                    translationLines = translationLines
                )
            }
        }
        if (!plainLyrics.isNullOrBlank()) {
            return LyricsResult.Plain(
                text = plainLyrics,
                source = source,
                romajiText = cachedRomaji,
                translationText = translationLyrics
            )
        }
        return LyricsResult.None
    }

    private fun decodeManualSource(stored: String): LyricsSource {
        return when (stored.removePrefix(MANUAL_SOURCE_PREFIX)) {
            "lrclib" -> LyricsSource.LRCLIB
            "netease" -> LyricsSource.NETEASE
            "navidrome" -> LyricsSource.NAVIDROME
            else -> LyricsSource.MANUAL
        }
    }

    private fun decodeAutomaticSource(stored: String): LyricsSource {
        return when (stored.lowercase(Locale.ROOT)) {
            "lrclib" -> LyricsSource.LRCLIB
            "netease" -> LyricsSource.NETEASE
            "navidrome" -> LyricsSource.NAVIDROME
            else -> LyricsSource.CACHE
        }
    }

    private fun tryLocalLrc(song: Song): LyricsResult? {
        return try {
            val file = LyricUtil.getSyncedLyricsFile(song) ?: return null
            if (!file.exists()) return null
            val content = LyricUtil.getStringFromLrc(file)
            if (content.isBlank()) return null
            val lines = LrcParser.parse(content)
            if (!lines.isNullOrEmpty()) {
                LyricsResult.Synced(lines, LyricsSource.LOCAL_LRC, content)
            } else {
                LyricsResult.Plain(content.trim(), LyricsSource.LOCAL_LRC)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading local .lrc file", e)
            null
        }
    }

    private fun tryEmbeddedSynced(song: Song): LyricsResult? {
        return try {
            if (song.data.isBlank()) return null
            val embedded = LyricUtil.getEmbeddedSyncedLyrics(song.data) ?: return null
            if (embedded.isBlank()) return null
            val lines = LrcParser.parse(embedded)
            if (!lines.isNullOrEmpty()) {
                LyricsResult.Synced(lines, LyricsSource.EMBEDDED, embedded)
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading embedded synced lyrics", e)
            null
        }
    }

    private fun tryEmbeddedPlain(song: Song): LyricsResult? {
        return try {
            val file = File(song.data)
            if (!file.exists() || !file.isFile) return null
            val lyrics = AudioFileIO.read(file).tagOrCreateDefault?.getFirst(FieldKey.LYRICS)
            if (!lyrics.isNullOrBlank()) {
                LyricsResult.Plain(lyrics.trim(), LyricsSource.EMBEDDED)
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading embedded plain lyrics", e)
            null
        }
    }

    private suspend fun tryNavidrome(song: Song): LyricsResult {
        val candidate = fetchNavidromeCandidate(song) ?: return LyricsResult.None
        return buildResult(candidate.syncedLyrics, candidate.plainLyrics, null, LyricsSource.NAVIDROME)
    }

    private suspend fun fetchNavidromeCandidate(song: Song): LyricsCandidate? {
        val subId = SubsonicMapper.toSubsonicId(song.id) ?: return null
        return try {
            val api = SubsonicClientFactory.getApi() ?: return null
            val wrapper = api.getLyricsBySongId(subId)
            if (!wrapper.response.isOk) return null
            val structured = wrapper.response.lyricsList?.structuredLyrics ?: return null
            if (structured.isEmpty()) return null

            val best = structured.maxByOrNull { it.synced } ?: return null
            val lines = best.line ?: return null
            if (lines.isEmpty()) return null

            if (best.synced) {
                val timedLines = lines.mapNotNull { line ->
                    val startMs = line.start ?: return@mapNotNull null
                    TimedLine(startMs, line.value.orEmpty())
                }.sortedBy { it.timeMs }
                if (timedLines.isNotEmpty()) {
                    val rawLrc = LrcParser.toLrc(timedLines)
                    val plain = timedLines.joinToString("\n") { it.text }
                    return LyricsCandidate(
                        library = LyricsSource.NAVIDROME,
                        title = song.title,
                        artist = song.artistName,
                        album = song.albumName,
                        durationSec = (song.duration / 1000L).toInt(),
                        syncedLyrics = rawLrc,
                        plainLyrics = plain,
                        score = 200
                    )
                }
            }

            val text = lines.joinToString("\n") { it.value.orEmpty() }.trim()
            if (text.isBlank()) return null
            LyricsCandidate(
                library = LyricsSource.NAVIDROME,
                title = song.title,
                artist = song.artistName,
                album = song.albumName,
                durationSec = (song.duration / 1000L).toInt(),
                plainLyrics = text,
                score = 120
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Navidrome lyrics fetch failed for subId=$subId", e)
            null
        }
    }

    private suspend fun tryLrclib(song: Song): LyricsResult? {
        val cTitle = cleanTitle(song.title)
        val cArtist = cleanArtist(song.artistName)
        if (cTitle.isBlank()) return null

        val durationSec = if (song.duration > 0) (song.duration / 1000).toInt() else null

        // Fast exact match if artist is known
        if (cArtist.isNotBlank()) {
            try {
                val exact = lrclibService.getLyrics(
                    trackName = cTitle,
                    artistName = cArtist,
                    albumName = song.albumName.takeIf { !it.isNullOrBlank() },
                    duration = durationSec
                )
                if (!exact.instrumental && (!exact.syncedLyrics.isNullOrBlank() || !exact.plainLyrics.isNullOrBlank())) {
                    val candidate = toLrclibCandidate(exact, song)
                    if (isStrongAutoMatch(candidate, song, AUTO_SCORE_THRESHOLD_LRCLIB)) {
                        return buildResult(candidate.syncedLyrics, candidate.plainLyrics, null, LyricsSource.LRCLIB)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 404 or network issue -> fall through to search
            }
        }

        val query = if (cArtist.isNotBlank()) "$cTitle $cArtist" else cTitle
        val candidates = searchLrclibCandidates(query, song)
        val best = candidates.firstOrNull { isStrongAutoMatch(it, song, AUTO_SCORE_THRESHOLD_LRCLIB) }
            ?: return null
        return buildResult(best.syncedLyrics, best.plainLyrics, null, LyricsSource.LRCLIB)
    }

    private suspend fun tryNetease(song: Song): LyricsResult? {
        val cTitle = cleanTitle(song.title)
        val cArtist = cleanArtist(song.artistName)
        if (cTitle.isBlank()) return null

        val query = if (cArtist.isNotBlank()) "$cTitle $cArtist" else cTitle
        val candidates = searchNeteaseCandidates(query, song)
        val best = candidates.firstOrNull { isStrongAutoMatch(it, song, AUTO_SCORE_THRESHOLD_NETEASE) }
            ?: return null
        return buildResult(
            syncedLyrics = best.syncedLyrics,
            plainLyrics = best.plainLyrics,
            translationLyrics = best.translationLyrics,
            source = LyricsSource.NETEASE,
            cachedRomaji = best.romajiLyrics
        )
    }

    private fun isStrongAutoMatch(candidate: LyricsCandidate, song: Song, threshold: Int): Boolean {
        if (candidate.score < threshold) return false
        if (!LyricsUtils.isTitleMatch(candidate.title, song.title)) return false
        val hasTargetArtist = !LyricsUtils.isUnknownArtist(song.artistName)
        if (hasTargetArtist && !LyricsUtils.isArtistMatch(candidate.artist, song.artistName)) {
            return false
        }
        return !candidate.syncedLyrics.isNullOrBlank() || !candidate.plainLyrics.isNullOrBlank()
    }

    private suspend fun searchLrclibCandidates(query: String, song: Song): List<LyricsCandidate> {
        return try {
            val responses = lrclibService.searchLyrics(query = query)
            responses
                .filter { !it.instrumental && (!it.syncedLyrics.isNullOrBlank() || !it.plainLyrics.isNullOrBlank()) }
                .map { toLrclibCandidate(it, song) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "LRCLIB search failed for query=$query", e)
            emptyList()
        }
    }

    private fun toLrclibCandidate(resp: LrclibResponse, song: Song): LyricsCandidate {
        val title = resp.trackName.orEmpty()
        val artist = resp.artistName.orEmpty()
        val durationSec = resp.duration?.toInt() ?: 0
        val score = LyricsScorer.score(
            LyricsScorer.ScoreInput(
                library = "LRCLIB",
                trackName = title,
                artistName = artist,
                albumName = resp.albumName,
                durationSec = durationSec,
                syncedLyrics = resp.syncedLyrics,
                plainLyrics = resp.plainLyrics
            ),
            song
        )
        return LyricsCandidate(
            library = LyricsSource.LRCLIB,
            title = title,
            artist = artist,
            album = resp.albumName,
            durationSec = durationSec,
            syncedLyrics = resp.syncedLyrics,
            plainLyrics = resp.plainLyrics,
            score = score
        )
    }

    private suspend fun searchNeteaseCandidates(query: String, song: Song): List<LyricsCandidate> {
        return try {
            val searchResp = neteaseService.searchSongs(query = query, limit = 10)
            val rawSongs = searchResp.result?.songs.orEmpty()
            if (rawSongs.isEmpty()) return emptyList()

            // Collapse obvious deluxe/re-release track duplicates before hitting lyric detail endpoint
            val distinctSongs = linkedMapOf<String, code.name.monkey.retromusic.network.NeteaseSong>()
            for (item in rawSongs) {
                val normTitle = LyricsUtils.normalizeForComparison(cleanTitle(item.name.orEmpty()))
                val normArtist = LyricsUtils.normalizeForComparison(cleanArtist(item.artistName))
                val bucketSec = ((item.dt ?: 0L) / 2000L)
                val dedupeKey = "$normTitle|||$normArtist|||$bucketSec"
                val existing = distinctSongs[dedupeKey]
                if (existing == null || item.albumName.equals(song.albumName, ignoreCase = true)) {
                    distinctSongs[dedupeKey] = item
                }
            }

            // Rank preliminary metadata matches and fetch lyric bodies in parallel for top 8
            val preliminary = distinctSongs.values.sortedByDescending { item ->
                LyricsScorer.score(
                    LyricsScorer.ScoreInput(
                        library = "NetEase",
                        trackName = item.name.orEmpty(),
                        artistName = item.artistName,
                        albumName = item.albumName,
                        durationSec = ((item.dt ?: 0L) / 1000L).toInt(),
                        plainLyrics = "placeholder"
                    ),
                    song
                )
            }.take(8)

            coroutineScope {
                preliminary.map { netSong ->
                    async {
                        val base = LyricsCandidate(
                            library = LyricsSource.NETEASE,
                            title = netSong.name.orEmpty(),
                            artist = netSong.artistName,
                            album = netSong.albumName.takeIf { it.isNotBlank() },
                            durationSec = ((netSong.dt ?: 0L) / 1000L).toInt(),
                            neteaseSongId = netSong.id
                        )
                        val fetched = fetchNeteaseCandidateLyrics(base) ?: return@async null
                        val finalScore = LyricsScorer.score(
                            LyricsScorer.ScoreInput(
                                library = "NetEase",
                                trackName = fetched.title,
                                artistName = fetched.artist,
                                albumName = fetched.album,
                                durationSec = fetched.durationSec,
                                syncedLyrics = fetched.syncedLyrics,
                                plainLyrics = fetched.plainLyrics,
                                translationLyrics = fetched.translationLyrics
                            ),
                            song
                        )
                        fetched.copy(score = finalScore)
                    }
                }.awaitAll().filterNotNull()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "NetEase search failed for query=$query", e)
            emptyList()
        }
    }

    private suspend fun fetchNeteaseCandidateLyrics(base: LyricsCandidate): LyricsCandidate? {
        val songId = base.neteaseSongId ?: return null
        return try {
            val resp = neteaseService.getLyrics(songId)
            val rawLrc = resp.lrc?.lyric?.trim()
            if (rawLrc.isNullOrBlank()) return null
            val romalrc = resp.romalrc?.lyric?.trim()?.takeIf { it.isNotBlank() }
            val tlyric = resp.tlyric?.lyric?.trim()?.takeIf { it.isNotBlank() }

            if (LrcParser.isLrc(rawLrc)) {
                val lines = LrcParser.parse(rawLrc)
                if (!lines.isNullOrEmpty()) {
                    val plain = lines.joinToString("\n") { it.text }.takeIf { it.isNotBlank() }
                    val syncedRomaji = romalrc?.takeIf { LyricsScorer.hasMeaningfulLines(it) }
                    return base.copy(
                        syncedLyrics = rawLrc,
                        plainLyrics = plain,
                        romajiLyrics = syncedRomaji,
                        translationLyrics = tlyric
                    )
                }
            }
            base.copy(plainLyrics = rawLrc, romajiLyrics = romalrc, translationLyrics = tlyric)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun deduplicateAndRank(candidates: List<LyricsCandidate>): List<LyricsCandidate> {
        return LyricsScorer.deduplicate(
            items = candidates,
            fingerprintSelector = { cand ->
                val fp = LyricsScorer.contentFingerprint(cand.syncedLyrics, cand.plainLyrics)
                if (fp.isNotEmpty()) fp
                else "${cand.library.name}:${LyricsUtils.normalizeForComparison(cand.title)}:${LyricsUtils.normalizeForComparison(cand.artist)}:${cand.durationSec}"
            },
            scoreSelector = { it.score },
            hasSyncedSelector = { it.hasSynced }
        )
    }
}
