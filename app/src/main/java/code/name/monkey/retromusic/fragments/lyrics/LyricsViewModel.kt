package code.name.monkey.retromusic.fragments.lyrics

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import code.name.monkey.retromusic.lyrics.LrcParser
import code.name.monkey.retromusic.lyrics.LyricsCandidate
import code.name.monkey.retromusic.lyrics.LyricsResult
import code.name.monkey.retromusic.lyrics.LyricsSource
import code.name.monkey.retromusic.lyrics.RomajiConverter
import code.name.monkey.retromusic.lyrics.TimedLine
import code.name.monkey.retromusic.model.Song
import code.name.monkey.retromusic.repository.LyricsRepository
import code.name.monkey.retromusic.util.PreferenceUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DisplayMode {
    NATIVE,
    ROMAJI,
    TRANSLATION
}

class LyricsViewModel(
    private val lyricsRepository: LyricsRepository
) : ViewModel() {

    private val _lyrics = MutableLiveData<LyricsResult>(LyricsResult.None)
    val lyrics: LiveData<LyricsResult> = _lyrics

    private val _isLoading = MutableLiveData(false)
    val isLoading: LiveData<Boolean> = _isLoading

    private val _isPlainMode = MutableLiveData(false)
    val isPlainMode: LiveData<Boolean> = _isPlainMode

    private val _displayMode = MutableLiveData(
        if (PreferenceUtil.preferRomajiLyrics) DisplayMode.ROMAJI else DisplayMode.NATIVE
    )
    val displayMode: LiveData<DisplayMode> = _displayMode

    private val _isRomajiMode = MutableLiveData(PreferenceUtil.preferRomajiLyrics)
    val isRomajiMode: LiveData<Boolean> = _isRomajiMode

    private var rawResult: LyricsResult = LyricsResult.None
    private var currentSong: Song? = null
    private var fetchJob: Job? = null
    private var publishJob: Job? = null

    fun onSongChanged(song: Song) {
        if (currentSong?.id == song.id && rawResult !is LyricsResult.None) {
            publishCurrentLyrics()
            return
        }
        reload(song)
    }

    fun reload(song: Song) {
        currentSong = song
        rawResult = LyricsResult.None
        _isPlainMode.value = false
        val preferRomaji = PreferenceUtil.preferRomajiLyrics
        _displayMode.value = if (preferRomaji) DisplayMode.ROMAJI else DisplayMode.NATIVE
        _isRomajiMode.value = preferRomaji
        fetchLyrics(song)
    }

    fun togglePlainMode() {
        val current = _isPlainMode.value ?: false
        _isPlainMode.value = !current
    }

    fun cycleDisplayMode() {
        val current = _displayMode.value ?: DisplayMode.NATIVE
        val supportsRomaji = canShowRomaji()
        val supportsTranslation = rawResult.hasTranslation()

        val next = when (current) {
            DisplayMode.NATIVE -> when {
                supportsRomaji -> DisplayMode.ROMAJI
                supportsTranslation -> DisplayMode.TRANSLATION
                else -> DisplayMode.NATIVE
            }
            DisplayMode.ROMAJI -> when {
                supportsTranslation -> DisplayMode.TRANSLATION
                else -> DisplayMode.NATIVE
            }
            DisplayMode.TRANSLATION -> DisplayMode.NATIVE
        }

        _displayMode.value = next
        _isRomajiMode.value = (next == DisplayMode.ROMAJI)
        PreferenceUtil.preferRomajiLyrics = (next == DisplayMode.ROMAJI)
        publishCurrentLyrics()
    }

    fun setDisplayMode(mode: DisplayMode) {
        _displayMode.value = mode
        _isRomajiMode.value = (mode == DisplayMode.ROMAJI)
        PreferenceUtil.preferRomajiLyrics = (mode == DisplayMode.ROMAJI)
        publishCurrentLyrics()
    }

    fun canShowRomaji(): Boolean {
        return when (val raw = rawResult) {
            is LyricsResult.Synced -> raw.hasRomaji() || RomajiConverter.needsTransliteration(raw.plainContent)
            is LyricsResult.Plain -> raw.hasRomaji() || RomajiConverter.needsTransliteration(raw.text)
            LyricsResult.None -> false
        }
    }

    fun canToggleLanguage(): Boolean = canShowRomaji() || rawResult.hasTranslation()

    private fun publishCurrentLyrics() {
        publishJob?.cancel()
        val raw = rawResult
        val mode = _displayMode.value ?: DisplayMode.NATIVE
        val expectedSong = currentSong

        if (raw is LyricsResult.None || mode == DisplayMode.NATIVE) {
            _lyrics.value = raw
            return
        }

        publishJob = viewModelScope.launch {
            val transformed = withContext(Dispatchers.IO) {
                when (mode) {
                    DisplayMode.NATIVE -> raw
                    DisplayMode.ROMAJI -> resolveRomaji(raw, expectedSong)
                    DisplayMode.TRANSLATION -> resolveTranslation(raw)
                }
            }
            if (currentSong?.id == expectedSong?.id) {
                _lyrics.value = transformed
            }
        }
    }

    private suspend fun resolveRomaji(result: LyricsResult, song: Song?): LyricsResult {
        val sampleText = when (result) {
            is LyricsResult.Synced -> result.plainContent
            is LyricsResult.Plain -> result.text
            LyricsResult.None -> return result
        }

        if (!result.hasRomaji() && !RomajiConverter.needsTransliteration(sampleText)) {
            return result
        }

        return when (result) {
            is LyricsResult.Synced -> {
                val cachedLines = result.romajiLines ?: result.romajiLrc?.let { LrcParser.parse(it) }
                if (!cachedLines.isNullOrEmpty()) {
                    result.copy(lines = cachedLines, rawLrc = result.romajiLrc.orEmpty())
                } else {
                    val transliteratedLrc = RomajiConverter.transliterateLrc(result.lrcContent)
                    val transliteratedLines = LrcParser.parse(transliteratedLrc)
                        ?: result.lines.map { TimedLine(it.timeMs, RomajiConverter.transliterate(it.text)) }
                    rawResult = result.copy(romajiLrc = transliteratedLrc, romajiLines = transliteratedLines)
                    if (song != null) {
                        lyricsRepository.updateRomajiCache(song, transliteratedLrc, null)
                    }
                    result.copy(
                        lines = transliteratedLines,
                        rawLrc = transliteratedLrc,
                        romajiLrc = transliteratedLrc,
                        romajiLines = transliteratedLines
                    )
                }
            }
            is LyricsResult.Plain -> {
                val cachedRomaji = result.romajiText
                if (!cachedRomaji.isNullOrBlank()) {
                    result.copy(text = cachedRomaji)
                } else {
                    val transliterated = RomajiConverter.transliterate(result.text)
                    rawResult = result.copy(romajiText = transliterated)
                    if (song != null) {
                        lyricsRepository.updateRomajiCache(song, null, transliterated)
                    }
                    result.copy(text = transliterated, romajiText = transliterated)
                }
            }
            LyricsResult.None -> result
        }
    }

    private fun resolveTranslation(result: LyricsResult): LyricsResult {
        if (!result.hasTranslation()) return result
        return when (result) {
            is LyricsResult.Synced -> {
                val parsed = result.translationLines ?: result.translationLrc?.let { LrcParser.parse(it) }
                if (!parsed.isNullOrEmpty()) {
                    result.copy(lines = parsed, rawLrc = result.translationLrc.orEmpty())
                } else {
                    result
                }
            }
            is LyricsResult.Plain -> {
                val trans = result.translationText
                if (!trans.isNullOrBlank()) result.copy(text = trans) else result
            }
            LyricsResult.None -> result
        }
    }

    fun cleanTitle(title: String): String = lyricsRepository.cleanTitle(title)

    fun cleanArtist(artist: String): String = lyricsRepository.cleanArtist(artist)

    fun getLyricsOffset(song: Song): Long {
        return PreferenceUtil.getLyricsOffsetForKey(lyricsRepository.canonicalSongKey(song), song.id)
    }

    fun setLyricsOffset(song: Song, offsetMs: Long) {
        PreferenceUtil.setLyricsOffsetForKey(lyricsRepository.canonicalSongKey(song), song.id, offsetMs)
        viewModelScope.launch {
            lyricsRepository.setLyricsOffset(song, offsetMs)
        }
    }

    suspend fun searchCandidates(
        query: String,
        song: Song,
        libraryFilter: LyricsSource? = null
    ): List<LyricsCandidate> {
        return lyricsRepository.searchCandidates(query, song, libraryFilter)
    }

    suspend fun hasManualLyrics(song: Song): Boolean {
        return lyricsRepository.hasManualLyrics(song)
    }

    fun clearManualLyrics(song: Song) {
        viewModelScope.launch {
            _isLoading.value = true
            lyricsRepository.clearManualLyrics(song)
            val result = lyricsRepository.getLyrics(song)
            if (currentSong?.id == song.id) {
                rawResult = result
                publishCurrentLyrics()
                _isLoading.value = false
            }
        }
    }

    fun selectCandidate(song: Song, candidate: LyricsCandidate) {
        viewModelScope.launch {
            _isLoading.value = true
            try {
                val result = lyricsRepository.selectCandidate(song, candidate)
                if (currentSong?.id == song.id && result !is LyricsResult.None) {
                    rawResult = result
                    publishCurrentLyrics()
                }
            } finally {
                if (currentSong?.id == song.id) {
                    _isLoading.value = false
                }
            }
        }
    }

    suspend fun loadFromUrlOrText(song: Song, input: String): Boolean {
        return withContext(Dispatchers.IO) {
            val isUrl = input.startsWith("http://", ignoreCase = true) ||
                input.startsWith("https://", ignoreCase = true)
            val result = if (isUrl) {
                lyricsRepository.fetchFromUrl(input) ?: return@withContext false
            } else {
                if (LrcParser.isLrc(input)) {
                    val lines = LrcParser.parse(input)
                    if (!lines.isNullOrEmpty()) {
                        LyricsResult.Synced(lines, LyricsSource.MANUAL, input)
                    } else {
                        LyricsResult.Plain(input.trim(), LyricsSource.MANUAL)
                    }
                } else {
                    LyricsResult.Plain(input.trim(), LyricsSource.MANUAL)
                }
            }

            val syncedStr = if (result is LyricsResult.Synced) result.lrcContent else null
            val plainStr = when (result) {
                is LyricsResult.Synced -> result.plainContent
                is LyricsResult.Plain -> result.text
                LyricsResult.None -> null
            }

            val saved = lyricsRepository.saveManualLyrics(song, syncedStr, plainStr, null, LyricsSource.MANUAL)
            withContext(Dispatchers.Main) {
                if (currentSong?.id == song.id) {
                    rawResult = saved
                    publishCurrentLyrics()
                }
            }
            true
        }
    }

    private fun fetchLyrics(song: Song) {
        fetchJob?.cancel()
        publishJob?.cancel()
        fetchJob = viewModelScope.launch {
            _isLoading.value = true
            _lyrics.value = LyricsResult.None
            try {
                val result = lyricsRepository.getLyrics(song)
                if (currentSong?.id == song.id) {
                    rawResult = result
                    publishCurrentLyrics()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (currentSong?.id == song.id) {
                    rawResult = LyricsResult.None
                    publishCurrentLyrics()
                }
            } finally {
                if (currentSong?.id == song.id) {
                    _isLoading.value = false
                }
            }
        }
    }
}
