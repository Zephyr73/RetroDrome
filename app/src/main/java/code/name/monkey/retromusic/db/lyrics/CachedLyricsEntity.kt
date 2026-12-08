package code.name.monkey.retromusic.db.lyrics

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "cached_lyrics")
data class CachedLyricsEntity(
    @PrimaryKey val songKey: String,
    val syncedLyrics: String? = null,
    val plainLyrics: String? = null,
    val romajiLyrics: String? = null,
    val translationLyrics: String? = null,
    val source: String,
    val fetchedAt: Long,
    val offsetMs: Long = 0L,
    val isManualSelection: Boolean = false
)
