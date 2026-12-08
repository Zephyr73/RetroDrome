package code.name.monkey.retromusic.db.lyrics

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface CachedLyricsDao {
    @Query("SELECT * FROM cached_lyrics WHERE songKey = :songKey LIMIT 1")
    suspend fun get(songKey: String): CachedLyricsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CachedLyricsEntity)

    @Query("UPDATE cached_lyrics SET offsetMs = :offsetMs WHERE songKey = :songKey")
    suspend fun updateOffset(songKey: String, offsetMs: Long)

    @Query("DELETE FROM cached_lyrics WHERE songKey = :songKey")
    suspend fun delete(songKey: String)

    @Query("DELETE FROM cached_lyrics WHERE isManualSelection = 0 AND fetchedAt < :before")
    suspend fun evictNonManualOlderThan(before: Long)

    @Query("DELETE FROM cached_lyrics WHERE fetchedAt < :before")
    suspend fun evictOlderThan(before: Long)

    @Query("DELETE FROM cached_lyrics")
    suspend fun clear()
}
