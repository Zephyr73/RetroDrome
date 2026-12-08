/*
 * Copyright (c) 2020 Hemanth Savarla.
 *
 * Licensed under the GNU General Public License v3
 *
 * This is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 *
 * This software is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 */
package code.name.monkey.retromusic.fragments.lyrics

import android.annotation.SuppressLint
import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.*
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.transition.Fade
import code.name.monkey.appthemehelper.common.ATHToolbarActivity
import code.name.monkey.appthemehelper.util.ToolbarContentTintHelper
import code.name.monkey.appthemehelper.util.VersionUtils
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.activities.tageditor.TagWriter
import code.name.monkey.retromusic.databinding.DialogLyricsOffsetBinding
import code.name.monkey.retromusic.databinding.FragmentLyricsBinding
import code.name.monkey.retromusic.extensions.accentColor
import code.name.monkey.retromusic.extensions.materialDialog
import code.name.monkey.retromusic.extensions.uri
import code.name.monkey.retromusic.fragments.base.AbsMainActivityFragment
import code.name.monkey.retromusic.helper.MusicPlayerRemote
import code.name.monkey.retromusic.helper.MusicProgressViewUpdateHelper
import code.name.monkey.retromusic.lyrics.LrcView
import code.name.monkey.retromusic.lyrics.LyricsCandidate
import code.name.monkey.retromusic.lyrics.LyricsResult
import code.name.monkey.retromusic.lyrics.LyricsScorer
import code.name.monkey.retromusic.lyrics.LyricsSource
import code.name.monkey.retromusic.network.subsonic.SubsonicMapper
import org.koin.androidx.viewmodel.ext.android.activityViewModel
import code.name.monkey.retromusic.model.AudioTagInfo
import code.name.monkey.retromusic.model.Song
import code.name.monkey.retromusic.util.FileUtils
import code.name.monkey.retromusic.util.LyricUtil
import code.name.monkey.retromusic.util.UriUtil
import com.afollestad.materialdialogs.customview.customView
import com.afollestad.materialdialogs.input.input
import com.afollestad.materialdialogs.list.listItems
import kotlinx.coroutines.launch
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File
import java.io.FileOutputStream
import java.util.*
import kotlin.collections.set

class LyricsFragment : AbsMainActivityFragment(R.layout.fragment_lyrics),
    MusicProgressViewUpdateHelper.Callback {

    private var _binding: FragmentLyricsBinding? = null
    private val binding get() = _binding!!
    private lateinit var song: Song
    private val lyricsViewModel: LyricsViewModel by activityViewModel()

    private lateinit var normalLyricsLauncher: ActivityResultLauncher<IntentSenderRequest>
    private lateinit var editSyncedLyricsLauncher: ActivityResultLauncher<IntentSenderRequest>

    private lateinit var cacheFile: File
    private var syncedLyrics: String = ""
    private lateinit var syncedFileUri: Uri

    private var lyricsType: LyricsType = LyricsType.NORMAL_LYRICS

    private lateinit var updateHelper: MusicProgressViewUpdateHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Normal lyrics launcher
        normalLyricsLauncher =
            registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
                if (it.resultCode == Activity.RESULT_OK) {
                    FileUtils.copyFileToUri(requireContext(), cacheFile, song.uri)
                }
            }
        editSyncedLyricsLauncher =
            registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
                if (it.resultCode == Activity.RESULT_OK) {
                    requireContext().contentResolver.openOutputStream(syncedFileUri)?.use { os ->
                        (os as FileOutputStream).channel.truncate(0)
                        os.write(syncedLyrics.toByteArray())
                        os.flush()
                    }
                }
            }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        enterTransition = Fade()
        exitTransition = Fade()
        _binding = FragmentLyricsBinding.bind(view)
        updateHelper = MusicProgressViewUpdateHelper(this, 500, 1000)
        updateTitleSong()
        setupLyricsView()
        setupObservers()
        loadLyrics()

        setupWakelock()
        setupViews()
        setupToolbar()
    }

    private fun setupLyricsView() {
        binding.lyricsView.apply {
            setCurrentColor(accentColor())
            setTimeTextColor(accentColor())
            setTimelineColor(accentColor())
            setTimelineTextColor(accentColor())
            setDraggable(true, LrcView.OnPlayClickListener {
                MusicPlayerRemote.seekTo(it.toInt())
                return@OnPlayClickListener true
            })
        }
    }

    override fun onUpdateProgressViews(progress: Int, total: Int) {
        val offset = if (::song.isInitialized) lyricsViewModel.getLyricsOffset(song) else 0L
        binding.lyricsView.updateTime((progress.toLong() - offset).coerceAtLeast(0L))
    }

    private fun setupViews() {
        binding.editButton.accentColor()
        binding.editButton.setOnClickListener {
            when (lyricsType) {
                LyricsType.SYNCED_LYRICS -> {
                    editSyncedLyrics()
                }
                LyricsType.NORMAL_LYRICS -> {
                    editNormalLyrics()
                }
            }
        }
    }

    override fun onPlayingMetaChanged() {
        super.onPlayingMetaChanged()
        updateTitleSong()
        loadLyrics()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        updateTitleSong()
        loadLyrics()
    }

    private fun updateTitleSong() {
        song = MusicPlayerRemote.currentSong
        if (::song.isInitialized && _binding != null) {
            binding.toolbar.title = song.title
            binding.toolbar.subtitle = song.artistName
        }
    }

    private fun setupToolbar() {
        mainActivity.setSupportActionBar(binding.toolbar)
        ToolbarContentTintHelper.colorBackButton(binding.toolbar)
        binding.toolbar.setNavigationOnClickListener {
            findNavController().navigateUp()
        }
    }

    private fun setupWakelock() {
        requireActivity().window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        inflater.inflate(R.menu.menu_lyrics, menu)
        ToolbarContentTintHelper.handleOnCreateOptionsMenu(
            requireContext(),
            binding.toolbar,
            menu,
            ATHToolbarActivity.getToolbarBackgroundColor(binding.toolbar)
        )
        renderLyrics()
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_toggle_synced -> {
                val current = lyricsViewModel.lyrics.value
                if (current is LyricsResult.Plain) {
                    Toast.makeText(requireContext(), R.string.no_synced_lyrics, Toast.LENGTH_SHORT).show()
                } else if (current is LyricsResult.Synced) {
                    val willBePlain = lyricsViewModel.isPlainMode.value != true
                    lyricsViewModel.togglePlainMode()
                    val toastRes = if (willBePlain) R.string.mode_plain_toast else R.string.mode_synced_toast
                    Toast.makeText(requireContext(), toastRes, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(requireContext(), R.string.dialog_no_results, Toast.LENGTH_SHORT).show()
                }
                return true
            }
            R.id.action_adjust_offset -> {
                val current = lyricsViewModel.lyrics.value
                if (current !is LyricsResult.Synced) {
                    Toast.makeText(requireContext(), R.string.offset_synced_only, Toast.LENGTH_SHORT).show()
                    return true
                }
                showOffsetDialog()
                return true
            }
            R.id.action_toggle_romaji -> {
                val current = lyricsViewModel.lyrics.value
                if (current is LyricsResult.None) {
                    Toast.makeText(requireContext(), R.string.dialog_no_results, Toast.LENGTH_SHORT).show()
                    return true
                }
                lyricsViewModel.cycleDisplayMode()
                val mode = lyricsViewModel.displayMode.value
                val toastRes = when (mode) {
                    DisplayMode.ROMAJI -> R.string.romaji_mode_enabled
                    DisplayMode.TRANSLATION -> R.string.translation_mode_enabled
                    DisplayMode.NATIVE -> R.string.native_mode_enabled
                    else -> R.string.native_mode_enabled
                }
                Toast.makeText(requireContext(), toastRes, Toast.LENGTH_SHORT).show()
                return true
            }
            R.id.action_search_online -> {
                showManualSearchDialog()
                return true
            }
        }
        return false
    }

    private fun showOffsetDialog() {
        if (!::song.isInitialized) return
        val initialOffset = lyricsViewModel.getLyricsOffset(song)
        var currentOffset = initialOffset
        var isUpdatingProgrammatically = false

        fun previewOffset(offset: Long) {
            val progress = MusicPlayerRemote.songProgressMillis.toLong()
            binding.lyricsView.updateTime((progress - offset).coerceAtLeast(0L))
        }

        val dialogBinding = DialogLyricsOffsetBinding.inflate(layoutInflater)

        dialogBinding.offsetEditText.setText(initialOffset.toString())
        dialogBinding.offsetSlider.value = initialOffset.toFloat().coerceIn(-5000f, 5000f)

        dialogBinding.offsetSlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                isUpdatingProgrammatically = true
                currentOffset = value.toLong()
                dialogBinding.offsetEditText.setText(currentOffset.toString())
                lyricsViewModel.setLyricsOffset(song, currentOffset)
                previewOffset(currentOffset)
                isUpdatingProgrammatically = false
            }
        }

        dialogBinding.offsetEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (isUpdatingProgrammatically) return
                val parsed = s?.toString()?.toLongOrNull()
                if (parsed != null) {
                    currentOffset = parsed
                    lyricsViewModel.setLyricsOffset(song, currentOffset)
                    isUpdatingProgrammatically = true
                    dialogBinding.offsetSlider.value = parsed.toFloat().coerceIn(-5000f, 5000f)
                    previewOffset(currentOffset)
                    isUpdatingProgrammatically = false
                }
            }
        })

        fun updateOffset(delta: Long) {
            currentOffset += delta
            isUpdatingProgrammatically = true
            dialogBinding.offsetEditText.setText(currentOffset.toString())
            dialogBinding.offsetSlider.value = currentOffset.toFloat().coerceIn(-5000f, 5000f)
            lyricsViewModel.setLyricsOffset(song, currentOffset)
            previewOffset(currentOffset)
            isUpdatingProgrammatically = false
        }

        dialogBinding.btnMinus500.setOnClickListener { updateOffset(-500) }
        dialogBinding.btnMinus100.setOnClickListener { updateOffset(-100) }
        dialogBinding.btnPlus100.setOnClickListener { updateOffset(100) }
        dialogBinding.btnPlus500.setOnClickListener { updateOffset(500) }
        dialogBinding.btnReset.setOnClickListener {
            currentOffset = 0L
            isUpdatingProgrammatically = true
            dialogBinding.offsetEditText.setText("0")
            dialogBinding.offsetSlider.value = 0f
            lyricsViewModel.setLyricsOffset(song, 0)
            previewOffset(0)
            isUpdatingProgrammatically = false
        }

        var isSaved = false
        val dialog = materialDialog().show {
            title(res = R.string.dialog_offset_title)
            customView(view = dialogBinding.root)
            positiveButton(res = R.string.save) {
                isSaved = true
                lyricsViewModel.setLyricsOffset(song, currentOffset)
                previewOffset(currentOffset)
            }
            negativeButton(res = android.R.string.cancel) {
                lyricsViewModel.setLyricsOffset(song, initialOffset)
                previewOffset(initialOffset)
            }
        }
        dialog.setOnDismissListener {
            if (!isSaved) {
                lyricsViewModel.setLyricsOffset(song, initialOffset)
                previewOffset(initialOffset)
            }
        }
    }

    private fun showManualSearchDialog() {
        if (!::song.isInitialized) return
        viewLifecycleOwner.lifecycleScope.launch {
            val hasManual = lyricsViewModel.hasManualLyrics(song)
            val options = mutableListOf(
                getString(R.string.action_search_all_libraries),
                getString(R.string.action_search_lrclib),
                getString(R.string.action_search_netease),
                getString(R.string.action_paste_lyrics_or_url)
            )
            if (hasManual) {
                options.add(getString(R.string.action_reset_auto_lyrics))
            }
            if (!isAdded) return@launch
            materialDialog().show {
                title(res = R.string.action_search_online_lyrics)
                listItems(items = options) { _, index, _ ->
                    when (index) {
                        0 -> showLibrarySearchDialog(null, R.string.dialog_search_lyrics_title)
                        1 -> showLibrarySearchDialog(LyricsSource.LRCLIB, R.string.action_search_lrclib)
                        2 -> showLibrarySearchDialog(LyricsSource.NETEASE, R.string.action_search_netease)
                        3 -> showPasteUrlOrLyricsDialog()
                        4 -> {
                            lyricsViewModel.clearManualLyrics(song)
                            Toast.makeText(requireContext(), R.string.lyrics_reset_success, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                negativeButton(res = android.R.string.cancel)
            }
        }
    }

    private fun showLibrarySearchDialog(libraryFilter: LyricsSource?, titleRes: Int) {
        if (!::song.isInitialized) return
        val cleanTitle = lyricsViewModel.cleanTitle(song.title)
        val cleanArtist = lyricsViewModel.cleanArtist(song.artistName)
        val prefill = if (cleanArtist.isNotBlank()) "$cleanTitle $cleanArtist" else cleanTitle

        materialDialog().show {
            title(res = titleRes)
            input(
                hintRes = R.string.lyrics_search_query_hint,
                prefill = prefill
            ) { _, input ->
                val query = input.toString().trim()
                if (query.isNotEmpty() || libraryFilter == LyricsSource.NAVIDROME) {
                    performLibrarySearch(query, libraryFilter, titleRes)
                }
            }
            positiveButton(res = R.string.action_search)
            negativeButton(res = android.R.string.cancel)
        }
    }

    private fun performLibrarySearch(query: String, libraryFilter: LyricsSource?, titleRes: Int) {
        val loadingDialog = materialDialog().show {
            title(res = titleRes)
            message(res = R.string.dialog_searching_lyrics)
            cancelable(false)
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val candidates = try {
                lyricsViewModel.searchCandidates(query, song, libraryFilter)
            } finally {
                loadingDialog.dismiss()
            }
            if (!isAdded) return@launch
            if (candidates.isEmpty()) {
                Toast.makeText(requireContext(), R.string.dialog_no_results, Toast.LENGTH_SHORT).show()
                return@launch
            }
            showCandidateSelectionDialog(candidates, titleRes)
        }
    }

    private fun showCandidateSelectionDialog(candidates: List<LyricsCandidate>, titleRes: Int) {
        val displayItems = candidates.map { candidate ->
            val libraryLabel = when (candidate.library) {
                LyricsSource.LRCLIB -> "[LRCLIB]"
                LyricsSource.NETEASE -> "[NetEase]"
                LyricsSource.NAVIDROME -> "[Navidrome]"
                else -> "[${candidate.library.name}]"
            }
            val typeLabel = if (candidate.hasSynced) "[Synced]" else "[Plain]"
            val romajiTag = if (
                LyricsScorer.isLikelyRomaji(candidate.title, song) ||
                LyricsScorer.isLikelyRomaji(candidate.syncedLyrics ?: candidate.plainLyrics, song)
            ) " [Romaji]" else ""
            val durationStr = if (candidate.durationSec > 0) {
                val m = candidate.durationSec / 60
                val s = candidate.durationSec % 60
                String.format(Locale.ROOT, " [%02d:%02d]", m, s)
            } else ""
            val albumStr = candidate.album?.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
            "$libraryLabel ${candidate.title} - ${candidate.artist}$durationStr $typeLabel$romajiTag$albumStr"
        }

        materialDialog().show {
            title(res = titleRes)
            listItems(items = displayItems) { dialog, index, _ ->
                lyricsViewModel.selectCandidate(song, candidates[index])
                Toast.makeText(requireContext(), R.string.lyrics_updated, Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            negativeButton(res = android.R.string.cancel)
        }
    }

    private fun showPasteUrlOrLyricsDialog() {
        if (!::song.isInitialized) return
        materialDialog().show {
            title(res = R.string.dialog_paste_url_title)
            input(
                hintRes = R.string.dialog_paste_url_hint,
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            ) { _, input ->
                val text = input.toString().trim()
                if (text.isNotEmpty()) {
                    viewLifecycleOwner.lifecycleScope.launch {
                        val success = lyricsViewModel.loadFromUrlOrText(song, text)
                        if (isAdded) {
                            if (success) {
                                Toast.makeText(requireContext(), R.string.lyrics_updated, Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(requireContext(), R.string.dialog_no_results, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
            positiveButton(res = R.string.save)
            negativeButton(res = android.R.string.cancel)
        }
    }

    @SuppressLint("CheckResult")
    private fun editNormalLyrics(lyrics: String? = null) {
        if (!SubsonicMapper.hasLocalFile(song)) {
            showPasteUrlOrLyricsDialog()
            return
        }
        val file = File(song.data)
        val content = lyrics ?: try {
            AudioFileIO.read(file).tagOrCreateDefault.getFirst(FieldKey.LYRICS)
        } catch (e: Exception) {
            e.printStackTrace()
            ""
        }

        val song = song

        materialDialog().show {
            title(res = R.string.edit_normal_lyrics)
            input(
                hintRes = R.string.paste_lyrics_here,
                prefill = content,
                inputType = InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_CLASS_TEXT
            ) { _, input ->
                val fieldKeyValueMap = EnumMap<FieldKey, String>(FieldKey::class.java)
                fieldKeyValueMap[FieldKey.LYRICS] = input.toString()
                viewLifecycleOwner.lifecycleScope.launch {
                    if (VersionUtils.hasR()) {
                        cacheFile = TagWriter.writeTagsToFilesR(
                            requireContext(), AudioTagInfo(
                                listOf(song.data), fieldKeyValueMap, null
                            )
                        )[0]
                        val pendingIntent =
                            MediaStore.createWriteRequest(
                                requireContext().contentResolver,
                                listOf(song.uri)
                            )

                        normalLyricsLauncher.launch(
                            IntentSenderRequest.Builder(pendingIntent).build()
                        )
                    } else {
                        TagWriter.writeTagsToFiles(
                            requireContext(), AudioTagInfo(
                                listOf(song.data), fieldKeyValueMap, null
                            )
                        )
                    }
                }
            }
            positiveButton(res = R.string.save) {
                lyricsViewModel.reload(song)
            }
            negativeButton(res = android.R.string.cancel)
        }
    }


    @SuppressLint("CheckResult")
    private fun editSyncedLyrics(lyrics: String? = null) {
        if (!SubsonicMapper.hasLocalFile(song)) {
            showPasteUrlOrLyricsDialog()
            return
        }
        val content = lyrics ?: LyricUtil.getStringFromLrc(LyricUtil.getSyncedLyricsFile(song))

        val song = song
        materialDialog().show {
            title(res = R.string.edit_synced_lyrics)
            input(
                hintRes = R.string.paste_timeframe_lyrics_here,
                prefill = content,
                inputType = InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_CLASS_TEXT
            ) { _, input ->
                if (VersionUtils.hasR()) {
                    syncedLyrics = input.toString()
                    val lrcFile = LyricUtil.getSyncedLyricsFile(song)
                    if (lrcFile?.exists() == true) {
                        syncedFileUri =
                            UriUtil.getUriFromPath(requireContext(), lrcFile.absolutePath)
                        val pendingIntent =
                            MediaStore.createWriteRequest(
                                requireContext().contentResolver,
                                listOf(syncedFileUri)
                            )
                        editSyncedLyricsLauncher.launch(
                            IntentSenderRequest.Builder(pendingIntent).build()
                        )
                    } else {
                        val fieldKeyValueMap = EnumMap<FieldKey, String>(FieldKey::class.java)
                        fieldKeyValueMap[FieldKey.LYRICS] = input.toString()
                        viewLifecycleOwner.lifecycleScope.launch {
                            cacheFile = TagWriter.writeTagsToFilesR(
                                requireContext(),
                                AudioTagInfo(listOf(song.data), fieldKeyValueMap, null)
                            )[0]
                            val pendingIntent = MediaStore.createWriteRequest(
                                requireContext().contentResolver,
                                listOf(song.uri)
                            )

                            normalLyricsLauncher.launch(
                                IntentSenderRequest.Builder(pendingIntent).build()
                            )
                        }
                    }
                } else {
                    LyricUtil.writeLrc(song, input.toString())
                }
            }
            positiveButton(res = R.string.save) {
                lyricsViewModel.reload(song)
            }
            negativeButton(res = android.R.string.cancel)
        }
    }

    private fun loadLyrics() {
        lyricsViewModel.onSongChanged(song)
    }

    private fun setupObservers() {
        lyricsViewModel.lyrics.observe(viewLifecycleOwner) {
            renderLyrics()
        }
        lyricsViewModel.isPlainMode.observe(viewLifecycleOwner) {
            renderLyrics()
        }
        lyricsViewModel.displayMode.observe(viewLifecycleOwner) {
            renderLyrics()
        }
    }

    private fun renderLyrics() {
        val result = lyricsViewModel.lyrics.value ?: LyricsResult.None
        val plainMode = lyricsViewModel.isPlainMode.value == true
        val mode = lyricsViewModel.displayMode.value ?: DisplayMode.NATIVE

        val toggleItem = binding.toolbar.menu.findItem(R.id.action_toggle_synced)
        val offsetItem = binding.toolbar.menu.findItem(R.id.action_adjust_offset)
        val languageItem = binding.toolbar.menu.findItem(R.id.action_toggle_romaji)
        offsetItem?.isVisible = (result is LyricsResult.Synced)
        toggleItem?.isVisible = (result is LyricsResult.Synced)
        languageItem?.isVisible = (result !is LyricsResult.None) && lyricsViewModel.canToggleLanguage()

        when (mode) {
            DisplayMode.ROMAJI -> languageItem?.setTitle(R.string.romaji_mode_enabled)
            DisplayMode.TRANSLATION -> languageItem?.setTitle(R.string.translation_mode_enabled)
            DisplayMode.NATIVE -> languageItem?.setTitle(R.string.native_mode_enabled)
        }

        if (plainMode) {
            toggleItem?.setIcon(R.drawable.ic_lyrics_outline)
            toggleItem?.setTitle(R.string.lyrics_mode_synced)
        } else {
            toggleItem?.setIcon(R.drawable.ic_lyrics)
            toggleItem?.setTitle(R.string.lyrics_mode_plain)
        }

        when (result) {
            is LyricsResult.Synced -> {
                if (plainMode) {
                    binding.lyricsView.isVisible = false
                    binding.normalLyrics.isVisible = true
                    binding.noLyricsFound.isVisible = false
                    binding.normalLyrics.text = result.plainContent
                    lyricsType = LyricsType.NORMAL_LYRICS
                } else {
                    binding.lyricsView.isVisible = true
                    binding.normalLyrics.isVisible = false
                    binding.noLyricsFound.isVisible = false
                    binding.lyricsView.loadLrc(result.lrcContent)
                    lyricsType = LyricsType.SYNCED_LYRICS
                    syncedLyrics = result.lrcContent
                }
            }
            is LyricsResult.Plain -> {
                binding.lyricsView.isVisible = false
                binding.normalLyrics.isVisible = true
                binding.noLyricsFound.isVisible = false
                binding.normalLyrics.text = result.text
                lyricsType = LyricsType.NORMAL_LYRICS
            }
            LyricsResult.None -> {
                binding.lyricsView.isVisible = false
                binding.normalLyrics.isVisible = false
                binding.noLyricsFound.isVisible = true
                lyricsType = LyricsType.NORMAL_LYRICS
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateHelper.start()
    }

    override fun onPause() {
        super.onPause()
        updateHelper.stop()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        if (MusicPlayerRemote.playingQueue.isNotEmpty())
            mainActivity.expandPanel()
        _binding = null
    }

    enum class LyricsType {
        NORMAL_LYRICS,
        SYNCED_LYRICS
    }
}
