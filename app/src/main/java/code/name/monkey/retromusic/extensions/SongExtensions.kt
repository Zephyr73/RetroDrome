package code.name.monkey.retromusic.extensions

import android.net.Uri
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.session.MediaSessionCompat.QueueItem
import code.name.monkey.retromusic.model.Song
import code.name.monkey.retromusic.network.subsonic.SubsonicClientFactory
import code.name.monkey.retromusic.network.subsonic.SubsonicMapper
import code.name.monkey.retromusic.util.MusicUtil
import java.io.File

val Song.uri: Uri
    get() {
        val effectiveLocalId = localMediaStoreId ?: SubsonicMapper.toLocalMediaStoreId(id)
        if (effectiveLocalId != null && effectiveLocalId > 0 && (data.isBlank() || (!data.startsWith("http") && File(data).exists()))) {
            return MusicUtil.getSongFileUri(songId = effectiveLocalId)
        }
        if (data.isNotBlank() && !data.startsWith("http") && File(data).exists()) {
            return Uri.fromFile(File(data))
        }
        val subsonicId = SubsonicMapper.toSubsonicId(id)
        if (!subsonicId.isNullOrBlank()) {
            val streamUrl = SubsonicClientFactory.buildStreamUrl(subsonicId)
            if (streamUrl.isNotBlank()) return Uri.parse(streamUrl)
        }
        if (data.startsWith("http://") || data.startsWith("https://")) {
            return Uri.parse(data)
        }
        if (effectiveLocalId != null && effectiveLocalId > 0) {
            return MusicUtil.getSongFileUri(songId = effectiveLocalId)
        }
        return MusicUtil.getSongFileUri(songId = id)
    }

val Song.albumArtUri: Uri
    get() {
        if (SubsonicMapper.hasLocalFile(this) && !MusicUtil.isAlbumNameUnknown(albumName, artistName)) {
            val localUri = MusicUtil.getMediaStoreAlbumCoverUri(albumId)
            if (localUri != Uri.EMPTY) return localUri
        }
        val coverId = SubsonicMapper.toSubsonicCoverId(albumId)
            ?: SubsonicMapper.toSubsonicCoverId(id)
        if (!coverId.isNullOrBlank()) {
            val url = SubsonicClientFactory.buildCoverArtUrl(coverId)
            if (url.isNotBlank()) return Uri.parse(url)
        }
        if (MusicUtil.isAlbumNameUnknown(albumName, artistName)) {
            return Uri.EMPTY
        }
        return MusicUtil.getMediaStoreAlbumCoverUri(albumId)
    }

fun ArrayList<Song>.toMediaSessionQueue(): List<QueueItem> {
    return map { song ->
        val mediaDescription = MediaDescriptionCompat.Builder()
            .setMediaId(song.id.toString())
            .setTitle(song.title)
            .setSubtitle(song.artistName)
            .setIconUri(song.albumArtUri)
            .build()
        QueueItem(mediaDescription, song.hashCode().toLong())
    }
}
