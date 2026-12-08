package code.name.monkey.retromusic.glide.artistimage

import android.content.Context
import code.name.monkey.retromusic.glide.audiocover.AudioFileCoverUtils
import code.name.monkey.retromusic.model.Data
import code.name.monkey.retromusic.model.DeezerResponse
import code.name.monkey.retromusic.network.DeezerService
import code.name.monkey.retromusic.network.subsonic.SubsonicClientFactory
import code.name.monkey.retromusic.network.subsonic.SubsonicMapper
import code.name.monkey.retromusic.util.MusicUtil
import code.name.monkey.retromusic.util.PreferenceUtil
import com.bumptech.glide.Priority
import com.bumptech.glide.integration.okhttp3.OkHttpStreamFetcher
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.data.DataFetcher
import com.bumptech.glide.load.model.GlideUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream


class ArtistImageFetcher(
    private val context: Context,
    private val deezerService: DeezerService,
    val model: ArtistImage,
    private val okhttp: OkHttpClient
) : DataFetcher<InputStream> {

    private var streamFetcher: OkHttpStreamFetcher? = null
    private var response: Call<DeezerResponse>? = null
    private var isCancelled: Boolean = false

    override fun getDataClass(): Class<InputStream> {
        return InputStream::class.java
    }

    override fun getDataSource(): DataSource {
        return DataSource.REMOTE
    }

    override fun loadData(priority: Priority, callback: DataFetcher.DataCallback<in InputStream>) {
        try {
            if (!MusicUtil.isArtistNameUnknown(model.artist.name) &&
                PreferenceUtil.isAllowedToDownloadMetadata(context)
            ) {
                val artists = model.artist.name.split(",", "&")
                response = deezerService.getArtistImage(artists[0])
                response?.enqueue(object : Callback<DeezerResponse> {
                    override fun onResponse(
                        call: Call<DeezerResponse>,
                        response: Response<DeezerResponse>
                    ) {
                        if (!response.isSuccessful) {
                            throw IOException("Request failed with code: " + response.code())
                        }

                        if (isCancelled) {
                            callback.onDataReady(null)
                            return
                        }

                        try {
                            val deezerResponse = response.body()
                            val imageUrl =
                                deezerResponse?.data?.get(0)?.let { getHighestQuality(it) }
                            // Fragile way to detect a place holder image returned from Deezer:
                            // ex: "https://e-cdns-images.dzcdn.net/images/artist//250x250-000000-80-0-0.jpg"
                            // the double slash implies no artist identified
                            val placeHolder = imageUrl?.contains("/images/artist//") ?: false
                            if (!placeHolder) {
                                streamFetcher = OkHttpStreamFetcher(okhttp, GlideUrl(imageUrl))
                                streamFetcher?.loadData(priority, callback)
                            } else {
                                callback.onDataReady(getFallbackAlbumImage())
                            }
                        } catch (e: Exception) {
                            callback.onDataReady(getFallbackAlbumImage())
                        }
                    }

                    override fun onFailure(call: Call<DeezerResponse>, t: Throwable) {
                        callback.onDataReady(getFallbackAlbumImage())
                    }
                })
            } else {
                callback.onDataReady(getFallbackAlbumImage())
            }
        } catch (e: Exception) {
            callback.onLoadFailed(e)
        }
    }

    private fun getFallbackAlbumImage(): InputStream? {
        val firstAlbum = model.artist.safeGetFirstAlbum()
        val firstSong = firstAlbum.safeGetFirstSong()
        if (firstSong.data.isNotBlank() && SubsonicMapper.hasLocalFile(firstSong)) {
            try {
                val retriever = android.media.MediaMetadataRetriever()
                try {
                    retriever.setDataSource(firstSong.data)
                    val embedded = retriever.embeddedPicture
                    if (embedded != null) return ByteArrayInputStream(embedded)
                } finally {
                    retriever.release()
                }
                AudioFileCoverUtils.fallback(firstSong.data)?.let { return it }
            } catch (_: Exception) {
            }
        }
        val coverId = SubsonicMapper.toSubsonicCoverId(firstAlbum.id)
            ?: SubsonicMapper.toSubsonicCoverId(firstSong.id)
        if (!coverId.isNullOrBlank()) {
            val url = SubsonicClientFactory.buildCoverArtBaseUrl(coverId, 500)
            if (url.isNotBlank()) {
                try {
                    val req = Request.Builder().url(url).build()
                    val resp = SubsonicClientFactory.getOkHttpClient().newCall(req).execute()
                    if (resp.isSuccessful) {
                        return resp.body?.byteStream()
                    }
                    resp.close()
                } catch (_: Exception) {
                }
            }
        }
        val id = firstAlbum.id
        return if (id != -1L) {
            val imageUri = MusicUtil.getMediaStoreAlbumCoverUri(id)
            if (imageUri == android.net.Uri.EMPTY) return null
            try {
                context.contentResolver.openInputStream(imageUri)
            } catch (_: FileNotFoundException) {
                null
            } catch (_: UnsupportedOperationException) {
                null
            }
        } else {
            null
        }
    }

    private fun getHighestQuality(imageUrl: Data): String {
        return when {
            imageUrl.pictureXl.isNotEmpty() -> imageUrl.pictureXl
            imageUrl.pictureBig.isNotEmpty() -> imageUrl.pictureBig
            imageUrl.pictureMedium.isNotEmpty() -> imageUrl.pictureMedium
            imageUrl.pictureSmall.isNotEmpty() -> imageUrl.pictureSmall
            imageUrl.picture.isNotEmpty() -> imageUrl.picture
            else -> ""
        }
    }

    override fun cleanup() {
        streamFetcher?.cleanup()
    }

    override fun cancel() {
        isCancelled = true
        response?.cancel()
        streamFetcher?.cancel()
    }
}
