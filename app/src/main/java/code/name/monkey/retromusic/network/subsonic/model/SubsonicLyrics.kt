package code.name.monkey.retromusic.network.subsonic.model

import com.google.gson.annotations.SerializedName

data class SubsonicLyricsList(
    @SerializedName("structuredLyrics")
    val structuredLyrics: List<SubsonicStructuredLyrics>? = null
)

data class SubsonicStructuredLyrics(
    @SerializedName("lang") val lang: String? = null,
    @SerializedName("synced") val synced: Boolean = false,
    @SerializedName("line") val line: List<SubsonicLyricsLine>? = null
)

data class SubsonicLyricsLine(
    @SerializedName("start") val start: Long? = null, // in milliseconds
    @SerializedName("value") val value: String? = null
)
