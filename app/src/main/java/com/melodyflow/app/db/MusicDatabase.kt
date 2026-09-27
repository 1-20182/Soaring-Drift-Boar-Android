package com.melodyflow.app.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        FavoriteEntity::class,
        HistoryEntity::class,
        CacheEntity::class,
        CalendarEvent::class,
        EventSong::class,
        MusicDiary::class,
        ListeningLog::class,
        LocalSongEntity::class,
        PlayHistoryEntity::class,
        PlaylistEntity::class,
        PlaylistSongEntity::class
    ],
    version = 18,
    exportSchema = true
)
abstract class MusicDatabase : RoomDatabase() {
    abstract fun favoriteDao(): FavoriteDao
    abstract fun historyDao(): HistoryDao
    abstract fun cacheDao(): CacheDao
    abstract fun calendarEventDao(): CalendarEventDao
    abstract fun eventSongDao(): EventSongDao
    abstract fun musicDiaryDao(): MusicDiaryDao
    abstract fun listeningLogDao(): ListeningLogDao
    abstract fun localSongDao(): LocalSongDao
    abstract fun playHistoryDao(): PlayHistoryDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun playlistSongDao(): PlaylistSongDao

    companion object {
        @Volatile
        private var INSTANCE: MusicDatabase? = null

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // v6 schema is identical to v5; the real upgrade path is 5 -> 7
            }
        }

        val MIGRATION_5_7 = object : Migration(5, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Add new columns to history table
                db.execSQL("ALTER TABLE history ADD COLUMN playCount INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE history ADD COLUMN lastPlayedAt INTEGER NOT NULL DEFAULT 0")

                // Set lastPlayedAt = playedAt for existing records
                db.execSQL("UPDATE history SET lastPlayedAt = playedAt WHERE lastPlayedAt = 0")

                // Remove duplicates keeping the one with smallest dbId (earliest inserted)
                db.execSQL("DELETE FROM history WHERE dbId NOT IN (SELECT MIN(dbId) FROM history GROUP BY id)")

                // Create unique index on id column
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_history_id ON history(id)")

                // Create local_songs table
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS local_songs (
                        dbId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        filePath TEXT NOT NULL,
                        title TEXT NOT NULL,
                        artist TEXT NOT NULL,
                        album TEXT NOT NULL,
                        duration INTEGER NOT NULL DEFAULT 0,
                        fileSize INTEGER NOT NULL DEFAULT 0,
                        lastModified INTEGER NOT NULL DEFAULT 0,
                        dateAdded INTEGER NOT NULL DEFAULT 0
                    )
                """)
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_local_songs_filePath ON local_songs(filePath)")

                // Create calendar_events table
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS calendar_events (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        date INTEGER NOT NULL,
                        title TEXT NOT NULL,
                        description TEXT,
                        eventType TEXT NOT NULL,
                        startTime INTEGER,
                        endTime INTEGER,
                        moodTag TEXT,
                        customMood TEXT,
                        hasAlarm INTEGER NOT NULL DEFAULT 0,
                        alarmTime INTEGER,
                        createdAt INTEGER NOT NULL DEFAULT 0
                    )
                """)

                // Create event_songs table
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS event_songs (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        eventId INTEGER NOT NULL,
                        songId TEXT NOT NULL,
                        songName TEXT NOT NULL,
                        artist TEXT NOT NULL,
                        coverUrl TEXT,
                        playType TEXT NOT NULL DEFAULT 'song',
                        playData TEXT,
                        orderIndex INTEGER NOT NULL DEFAULT 0,
                        FOREIGN KEY(eventId) REFERENCES calendar_events(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """)

                // Create music_diaries table
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS music_diaries (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        date INTEGER NOT NULL,
                        content TEXT NOT NULL,
                        songId TEXT,
                        moodBefore TEXT,
                        moodAfter TEXT,
                        createdAt INTEGER NOT NULL DEFAULT 0
                    )
                """)

                // Create listening_logs table
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS listening_logs (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        songId TEXT NOT NULL,
                        songName TEXT NOT NULL,
                        artist TEXT NOT NULL,
                        listenedAt INTEGER NOT NULL,
                        duration INTEGER NOT NULL,
                        eventId INTEGER
                    )
                """)
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Add new columns to history table
                db.execSQL("ALTER TABLE history ADD COLUMN playCount INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE history ADD COLUMN lastPlayedAt INTEGER NOT NULL DEFAULT 0")

                // Set lastPlayedAt = playedAt for existing records
                db.execSQL("UPDATE history SET lastPlayedAt = playedAt WHERE lastPlayedAt = 0")

                // Remove duplicates keeping the one with smallest dbId (earliest inserted)
                db.execSQL("DELETE FROM history WHERE dbId NOT IN (SELECT MIN(dbId) FROM history GROUP BY id)")

                // Create unique index on id column
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_history_id ON history(id)")

                // Create local_songs table
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS local_songs (
                        dbId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        filePath TEXT NOT NULL,
                        title TEXT NOT NULL,
                        artist TEXT NOT NULL,
                        album TEXT NOT NULL,
                        duration INTEGER NOT NULL DEFAULT 0,
                        fileSize INTEGER NOT NULL DEFAULT 0,
                        lastModified INTEGER NOT NULL DEFAULT 0,
                        dateAdded INTEGER NOT NULL DEFAULT 0
                    )
                """)
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_local_songs_filePath ON local_songs(filePath)")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS feedbacks (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        songId TEXT NOT NULL,
                        artist TEXT NOT NULL,
                        genre TEXT,
                        type TEXT NOT NULL,
                        weight REAL NOT NULL DEFAULT 1.0,
                        createdAt INTEGER NOT NULL DEFAULT 0
                    )
                """)
                db.execSQL("CREATE INDEX IF NOT EXISTS index_feedbacks_songId ON feedbacks(songId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_feedbacks_artist ON feedbacks(artist)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_feedbacks_createdAt ON feedbacks(createdAt)")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS audio_features (
                        songId TEXT NOT NULL PRIMARY KEY,
                        mfccJson TEXT NOT NULL,
                        bpm REAL NOT NULL,
                        energy REAL NOT NULL,
                        musicalKey INTEGER NOT NULL,
                        extractedAt INTEGER NOT NULL DEFAULT 0
                    )
                """)
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                try { db.execSQL("ALTER TABLE favorites ADD COLUMN vid TEXT") } catch (e: Exception) { android.util.Log.w("MusicDatabase", "Migration idempotent DDL failed (swallowed): ${e.message}", e) }
                try { db.execSQL("ALTER TABLE history ADD COLUMN vid TEXT") } catch (e: Exception) { android.util.Log.w("MusicDatabase", "Migration idempotent DDL failed (swallowed): ${e.message}", e) }
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                try { db.execSQL("ALTER TABLE history ADD COLUMN source TEXT NOT NULL DEFAULT 'netease'") } catch (e: Exception) { android.util.Log.w("MusicDatabase", "Migration idempotent DDL failed (swallowed): ${e.message}", e) }
                try { db.execSQL("ALTER TABLE history ADD COLUMN mid TEXT") } catch (e: Exception) { android.util.Log.w("MusicDatabase", "Migration idempotent DDL failed (swallowed): ${e.message}", e) }
                try { db.execSQL("ALTER TABLE favorites ADD COLUMN source TEXT NOT NULL DEFAULT 'netease'") } catch (e: Exception) { android.util.Log.w("MusicDatabase", "Migration idempotent DDL failed (swallowed): ${e.message}", e) }
                try { db.execSQL("ALTER TABLE favorites ADD COLUMN mid TEXT") } catch (e: Exception) { android.util.Log.w("MusicDatabase", "Migration idempotent DDL failed (swallowed): ${e.message}", e) }
            }
        }

        // ponytail: v10→v11 移除 AI 相关表
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                try { db.execSQL("DROP TABLE IF EXISTS ai_config") } catch (e: Exception) { android.util.Log.w("MusicDatabase", "Migration idempotent DDL failed (swallowed): ${e.message}", e) }
                try { db.execSQL("DROP TABLE IF EXISTS ai_recommendations") } catch (e: Exception) { android.util.Log.w("MusicDatabase", "Migration idempotent DDL failed (swallowed): ${e.message}", e) }
                try { db.execSQL("DROP TABLE IF EXISTS user_conversations") } catch (e: Exception) { android.util.Log.w("MusicDatabase", "Migration idempotent DDL failed (swallowed): ${e.message}", e) }
                try { db.execSQL("DROP TABLE IF EXISTS feedbacks") } catch (e: Exception) { android.util.Log.w("MusicDatabase", "Migration idempotent DDL failed (swallowed): ${e.message}", e) }
                try { db.execSQL("DROP TABLE IF EXISTS audio_features") } catch (e: Exception) { android.util.Log.w("MusicDatabase", "Migration idempotent DDL failed (swallowed): ${e.message}", e) }
            }
        }

        // ponytail: v11→v12 确保 feedbacks/audio_features 已删除（修复 identity hash 不匹配闪退）
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                try { db.execSQL("DROP TABLE IF EXISTS feedbacks") } catch (e: Exception) { android.util.Log.w("MusicDatabase", "Migration idempotent DDL failed (swallowed): ${e.message}", e) }
                try { db.execSQL("DROP TABLE IF EXISTS audio_features") } catch (e: Exception) { android.util.Log.w("MusicDatabase", "Migration idempotent DDL failed (swallowed): ${e.message}", e) }
            }
        }

        // V3.6: v12→v13 新增 play_history 表（情绪地图数据）
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS play_history (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        songId TEXT NOT NULL,
                        songTitle TEXT NOT NULL,
                        artist TEXT NOT NULL,
                        source TEXT NOT NULL,
                        timestamp INTEGER NOT NULL,
                        energy REAL NOT NULL,
                        excitement REAL NOT NULL
                    )
                """)
                db.execSQL("CREATE INDEX IF NOT EXISTS index_play_history_timestamp ON play_history(timestamp)")
            }
        }

        // ponytail: v13→v14 为高频查询表加索引，避免 listening_logs 随使用时长增长后全表扫描。
        // 纯加索引，不修改表结构，零数据丢失风险。
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS index_listening_logs_listenedAt ON listening_logs(listenedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_listening_logs_songId ON listening_logs(songId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_listening_logs_artist ON listening_logs(artist)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_listening_logs_eventId ON listening_logs(eventId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_calendar_events_date ON calendar_events(date)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_favorites_addedAt ON favorites(addedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_favorites_source ON favorites(source)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_cache_infoCompleted ON cache(infoCompleted)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_cache_cachedAt ON cache(cachedAt)")
            }
        }

        // ponytail: L4/L5 — v14→v15 补齐索引（event_songs 外键索引 + music_diaries 索引），纯加索引零数据风险。
        // 与 EventSong/MusicDiary 的 indices 注解对齐，保证新装用户（直接建 v15 schema）与升级用户（走本迁移）索引一致。
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS index_event_songs_eventId ON event_songs(eventId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_event_songs_songId ON event_songs(songId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_music_diaries_date ON music_diaries(date)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_music_diaries_songId ON music_diaries(songId)")
            }
        }

        // ponytail: v15→v16 新增自定义歌单表（playlists + playlist_songs），与 PlaylistEntity/PlaylistSongEntity 对齐。
        // 纯新增表，零数据风险；外键 ON DELETE CASCADE 与实体定义一致。
        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS playlists (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        coverUrl TEXT NOT NULL,
                        songCount INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )
                """)
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS playlist_songs (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        playlistId INTEGER NOT NULL,
                        orderIndex INTEGER NOT NULL,
                        songId TEXT NOT NULL,
                        songName TEXT NOT NULL,
                        artist TEXT NOT NULL,
                        album TEXT NOT NULL,
                        coverUrl TEXT NOT NULL,
                        source TEXT NOT NULL,
                        mid TEXT,
                        addedAt INTEGER NOT NULL,
                        FOREIGN KEY(playlistId) REFERENCES playlists(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """)
                db.execSQL("CREATE INDEX IF NOT EXISTS index_playlist_songs_playlistId ON playlist_songs(playlistId)")
            }
        }

        // ponytail: FEAT-B/E 提前部署（2026-08-29）——local_songs 新增 bpm/musicKey 两列，纯加列零数据风险。
        // bpm: 端侧节奏检测结果（次/分钟），0=未分析；musicKey: Camelot 记号（如 "8A"），null=未分析。
        // 注意：仓库里曾有 play_queue 实验残留的 17.json，从未随版发布，本迁移重新定义 v17。
        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE local_songs ADD COLUMN bpm INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE local_songs ADD COLUMN musicKey TEXT")
            }
        }

        // ponytail: 2026-09-25 用户要求「自建歌单不要和平台导入的混」——playlists 加 source 列。
        // 纯加列（带 NOT NULL DEFAULT）零数据风险；老歌单按导入流程的固定命名前缀回填，
        // 其余一律视为用户手动创建，不会把用户的歌单误判成导入的。
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playlists ADD COLUMN source TEXT NOT NULL DEFAULT 'manual'")
                db.execSQL(
                    "UPDATE playlists SET source = 'import' " +
                        "WHERE name LIKE '导入歌单 %' OR name LIKE '文字导入 %'"
                )
            }
        }

        fun getInstance(context: Context): MusicDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    MusicDatabase::class.java,
                    "melodyflow_db"
                ).addMigrations(
                    MIGRATION_5_6, MIGRATION_5_7, MIGRATION_6_7,
                    MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10,
                    MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13,
                    MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16,
                    MIGRATION_16_17, MIGRATION_17_18
                )
                    // ponytail: L2 — 不启用破坏式迁移兜底。v5→17 迁移链已完整，
                    // 所有合法升级走迁移保留数据；未知版本缺口会让 Room 抛 IllegalStateException
                    // 而非静默清库(收藏/歌单消失)，便于测试期发现，比静默删数据安全。
                    .build().also { INSTANCE = it }
            }
        }
    }
}
