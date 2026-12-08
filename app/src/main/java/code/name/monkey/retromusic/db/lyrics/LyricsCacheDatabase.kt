package code.name.monkey.retromusic.db.lyrics

import androidx.room.Database
import androidx.room.RoomDatabase

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [CachedLyricsEntity::class], version = 7, exportSchema = false)
abstract class LyricsCacheDatabase : RoomDatabase() {
    abstract fun cachedLyricsDao(): CachedLyricsDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_lyrics ADD COLUMN romajiLyrics TEXT DEFAULT NULL")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_lyrics ADD COLUMN translationLyrics TEXT DEFAULT NULL")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM cached_lyrics WHERE romajiLyrics IS NOT NULL")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM cached_lyrics WHERE source != 'manual'")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE cached_lyrics SET romajiLyrics = NULL")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_lyrics ADD COLUMN offsetMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cached_lyrics ADD COLUMN isManualSelection INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE cached_lyrics SET isManualSelection = 1 WHERE source LIKE 'manual%'")
                db.execSQL("UPDATE cached_lyrics SET romajiLyrics = NULL")
                db.execSQL("DELETE FROM cached_lyrics WHERE isManualSelection = 0")
            }
        }
    }
}
