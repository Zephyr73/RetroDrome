package code.name.monkey.retromusic.glide.subsonic

import code.name.monkey.retromusic.network.subsonic.SubsonicClientFactory
import code.name.monkey.retromusic.network.subsonic.SubsonicPreferences
import com.bumptech.glide.integration.okhttp3.OkHttpStreamFetcher
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.load.model.ModelLoader.LoadData
import com.bumptech.glide.load.model.ModelLoaderFactory
import com.bumptech.glide.load.model.MultiModelLoaderFactory
import com.bumptech.glide.signature.ObjectKey
import java.io.InputStream

class SubsonicCoverArtLoader : ModelLoader<SubsonicCoverArt, InputStream> {

    override fun buildLoadData(
        model: SubsonicCoverArt,
        width: Int,
        height: Int,
        options: Options
    ): LoadData<InputStream>? {
        val url = SubsonicClientFactory.buildCoverArtBaseUrl(model.coverId, model.size)
        if (url.isBlank()) return null
        val cacheKey = ObjectKey("subsonic:${model.coverId}:${model.size}:${SubsonicPreferences.serverUrl}")
        return LoadData(cacheKey, OkHttpStreamFetcher(SubsonicClientFactory.getOkHttpClient(), GlideUrl(url)))
    }

    override fun handles(model: SubsonicCoverArt): Boolean = model.coverId.isNotBlank()

    class Factory : ModelLoaderFactory<SubsonicCoverArt, InputStream> {
        override fun build(multiFactory: MultiModelLoaderFactory): ModelLoader<SubsonicCoverArt, InputStream> {
            return SubsonicCoverArtLoader()
        }

        override fun teardown() {}
    }
}
