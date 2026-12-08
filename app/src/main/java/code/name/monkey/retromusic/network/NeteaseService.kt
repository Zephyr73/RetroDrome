package code.name.monkey.retromusic.network

import com.google.gson.annotations.SerializedName
import retrofit2.http.GET
import retrofit2.http.Query

interface NeteaseService {
    @GET("api/cloudsearch/pc")
    suspend fun searchSongs(
        @Query("s") query: String,
        @Query("type") type: Int = 1,
        @Query("offset") offset: Int = 0,
        @Query("limit") limit: Int = 10
    ): NeteaseSearchResponse

    @GET("api/song/lyric")
    suspend fun getLyrics(
        @Query("id") songId: Long,
        @Query("lv") lv: Int = -1,
        @Query("kv") kv: Int = -1,
        @Query("tv") tv: Int = -1,
        @Query("rv") rv: Int = -1
    ): NeteaseLyricResponse
}

data class NeteaseSearchResponse(
    @SerializedName("result") val result: NeteaseSearchResult? = null,
    @SerializedName("code") val code: Int = 0
)

data class NeteaseSearchResult(
    @SerializedName("songs") val songs: List<NeteaseSong>? = null,
    @SerializedName("songCount") val songCount: Int = 0
)

data class NeteaseSong(
    @SerializedName("id") val id: Long = 0L,
    @SerializedName("name") val name: String? = null,
    @SerializedName("ar") val ar: List<NeteaseArtist>? = null,
    @SerializedName("al") val al: NeteaseAlbum? = null,
    @SerializedName("dt") val dt: Long? = null // duration in ms
) {
    val artistName: String
        get() = ar?.joinToString(", ") { it.name.orEmpty() }?.trim().orEmpty()

    val albumName: String
        get() = al?.name.orEmpty()
}

data class NeteaseArtist(
    @SerializedName("id") val id: Long = 0L,
    @SerializedName("name") val name: String? = null
)

data class NeteaseAlbum(
    @SerializedName("id") val id: Long = 0L,
    @SerializedName("name") val name: String? = null
)

data class NeteaseLyricResponse(
    @SerializedName("lrc") val lrc: NeteaseLyricContent? = null,
    @SerializedName("romalrc") val romalrc: NeteaseLyricContent? = null,
    @SerializedName("tlyric") val tlyric: NeteaseLyricContent? = null,
    @SerializedName("uncollected") val uncollected: Boolean? = null,
    @SerializedName("code") val code: Int = 0
)

data class NeteaseLyricContent(
    @SerializedName("version") val version: Int? = null,
    @SerializedName("lyric") val lyric: String? = null
)
