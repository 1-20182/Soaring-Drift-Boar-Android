package com.melodyflow.app.data

import android.content.Context
import android.util.Log
import android.os.Environment
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.melodyflow.app.db.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BackupData(
    val version: Int = 1,
    val exportDate: Long = System.currentTimeMillis(),
    val favorites: List<FavoriteBackup> = emptyList(),
    val history: List<HistoryBackup> = emptyList(),
    val calendarEvents: List<CalendarEventBackup> = emptyList(),
    val eventSongs: List<EventSongBackup> = emptyList(),
    val diaries: List<DiaryBackup> = emptyList()
)

data class FavoriteBackup(
    val id: String,
    val name: String,
    val artist: String,
    val album: String,
    val pic: String,
    val url: String? = null,
    val source: String = "netease",
    val mid: String? = null
)

data class HistoryBackup(
    val id: String,
    val name: String,
    val artist: String,
    val album: String,
    val pic: String,
    val playCount: Int = 1,
    val lastPlayedAt: Long = 0,
    val source: String = "netease",
    val mid: String? = null
)

data class CalendarEventBackup(
    val id: Long,
    val date: Long,
    val title: String,
    val description: String? = null,
    val eventType: String,
    val startTime: Long? = null,
    val endTime: Long? = null,
    val moodTag: String? = null,
    val hasAlarm: Boolean = false,
    val alarmTime: Long? = null
)

data class EventSongBackup(
    val id: Long,
    val eventId: Long,
    val songId: String,
    val songName: String,
    val artist: String,
    val coverUrl: String? = null,
    val playType: String = "song",
    val orderIndex: Int = 0
)

data class DiaryBackup(
    val id: Long,
    val date: Long,
    val content: String,
    val songId: String? = null,
    val moodBefore: String? = null,
    val moodAfter: String? = null
)

class BackupManager private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val db = MusicDatabase.getInstance(context)
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    companion object {
        private const val TAG = "BackupManager"
        @Volatile
        private var INSTANCE: BackupManager? = null

        fun getInstance(context: Context): BackupManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: BackupManager(context.applicationContext).also { INSTANCE = it }
            }
        }

        val BACKUP_DIR = File(Environment.getExternalStorageDirectory(), "悠音流/悠音流备份")
        const val BACKUP_PREFIX = "melodyflow_backup_"
        const val AUTO_BACKUP_FILE = "melodyflow_auto_backup.json"
    }

    // ============================================================
    // Export
    // ============================================================

    /** ponytail: 云备份复用本导出数据（纯内存 JSON，不落盘）。 */
    suspend fun collectBackupJson(): String = withContext(Dispatchers.IO) {
        gson.toJson(collectBackupData())
    }

    suspend fun exportBackup(): File = withContext(Dispatchers.IO) {
        val data = collectBackupData()
        val json = gson.toJson(data)

        BACKUP_DIR.mkdirs()
        val dateFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
        val file = File(BACKUP_DIR, "${BACKUP_PREFIX}${dateFormat.format(Date())}.json")
        file.writeText(json)
        file
    }

    suspend fun autoBackup(): Boolean = withContext(Dispatchers.IO) {
        try {
            // ponytail: auto_backup_enabled 存在 melodyflow_settings（SettingsViewModel 管理），
            // last_backup_fingerprint / last_auto_backup 存在 melodyflow_backup（本类管理）
            val settingsPrefs = appContext.getSharedPreferences("melodyflow_settings", 0)
            if (!settingsPrefs.getBoolean("auto_backup_enabled", true)) return@withContext false
            val prefs = appContext.getSharedPreferences("melodyflow_backup", 0)

            // 每次启动核对 —— 有新增才重写备份，无新增直接跳过（不产生多余备份）。
            val data = collectBackupData()
            // exportDate 是每次生成都变的时间戳，归一化到 0 后才作内容指纹，
            // 否则指纹永远不同 → 永远误判"有新增" → 每次启动都重写备份。
            val fp = fingerprint(gson.toJson(data.copy(exportDate = 0L)))
            if (fp == prefs.getString("last_backup_fingerprint", null)) return@withContext true

            BACKUP_DIR.mkdirs()
            File(BACKUP_DIR, AUTO_BACKUP_FILE).writeText(gson.toJson(data))

            prefs.edit()
                .putString("last_backup_fingerprint", fp)
                .putLong("last_auto_backup", System.currentTimeMillis())
                .apply()
            true
        } catch (e: Exception) {
            false
        }
    }

    /** MD5 十六进制，作为一份备份内容的稳定指纹（不变则不重写）。 */
    private fun fingerprint(s: String): String {
        return try {
            val md = java.security.MessageDigest.getInstance("MD5")
            md.digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        } catch (_: Exception) { s.hashCode().toString() }
    }

    private suspend fun collectBackupData(): BackupData {
        val favoriteDao = db.favoriteDao()
        val historyDao = db.historyDao()
        val calendarEventDao = db.calendarEventDao()
        val eventSongDao = db.eventSongDao()
        val musicDiaryDao = db.musicDiaryDao()

        // Favorites
        val favorites = favoriteDao.getAllOnce().map { entity ->
            FavoriteBackup(
                id = entity.id,
                name = entity.name,
                artist = entity.artist,
                album = entity.album,
                pic = entity.pic,
                url = entity.url,
                source = entity.source,
                mid = entity.mid
            )
        }

        // History
        val history = historyDao.getAllOnce().map { entity ->
            HistoryBackup(
                id = entity.id,
                name = entity.name,
                artist = entity.artist,
                album = entity.album,
                pic = entity.pic,
                playCount = entity.playCount,
                lastPlayedAt = entity.lastPlayedAt,
                source = entity.source,
                mid = entity.mid
            )
        }

        // Calendar events
        val calendarEvents = try {
            calendarEventDao.getAllOnce().map { entity ->
                CalendarEventBackup(
                    id = entity.id,
                    date = entity.date,
                    title = entity.title,
                    description = entity.description,
                    eventType = entity.eventType,
                    startTime = entity.startTime,
                    endTime = entity.endTime,
                    moodTag = entity.moodTag,
                    hasAlarm = entity.hasAlarm,
                    alarmTime = entity.alarmTime
                )
            }
        } catch (e: Exception) { emptyList() }

        // Event songs
        val eventSongs = try {
            eventSongDao.getAllOnce().map { entity ->
                EventSongBackup(
                    id = entity.id,
                    eventId = entity.eventId,
                    songId = entity.songId,
                    songName = entity.songName,
                    artist = entity.artist,
                    coverUrl = entity.coverUrl,
                    playType = entity.playType,
                    orderIndex = entity.orderIndex
                )
            }
        } catch (e: Exception) { emptyList() }

        // Diaries
        val diaries = try {
            musicDiaryDao.getAllDiaries().map { entity ->
                DiaryBackup(
                    id = entity.id,
                    date = entity.date,
                    content = entity.content,
                    songId = entity.songId,
                    moodBefore = entity.moodBefore,
                    moodAfter = entity.moodAfter
                )
            }
        } catch (e: Exception) { emptyList() }

        return BackupData(
            favorites = favorites,
            history = history,
            calendarEvents = calendarEvents,
            eventSongs = eventSongs,
            diaries = diaries
        )
    }

    // ============================================================
    // Import
    // ============================================================

    data class ImportPreview(
        val favoriteCount: Int,
        val historyCount: Int,
        val calendarEventCount: Int,
        val diaryCount: Int,
        val exportDate: Long
    )

    fun previewBackup(file: File): ImportPreview? {
        return try {
            val json = file.readText()
            val data = gson.fromJson(json, BackupData::class.java) ?: return null
            ImportPreview(
                favoriteCount = data.favorites.size,
                historyCount = data.history.size,
                calendarEventCount = data.calendarEvents.size,
                diaryCount = data.diaries.size,
                exportDate = data.exportDate
            )
        } catch (e: Exception) {
            null
        }
    }

    data class ImportOptions(
        val importFavorites: Boolean = true,
        val importHistory: Boolean = true,
        val importCalendar: Boolean = true,
        val importDiaries: Boolean = true
    )

    suspend fun importBackup(file: File, options: ImportOptions): Boolean = withContext(Dispatchers.IO) {
        try {
            val json = file.readText()
            val data = gson.fromJson(json, BackupData::class.java) ?: return@withContext false

            val favoriteDao = db.favoriteDao()
            val historyDao = db.historyDao()
            val calendarEventDao = db.calendarEventDao()
            val eventSongDao = db.eventSongDao()
            val musicDiaryDao = db.musicDiaryDao()

            // Import favorites (merge - add if not exist)
            if (options.importFavorites) {
                for (fav in data.favorites) {
                    val existing = favoriteDao.getById(fav.id)
                    if (existing == null) {
                        favoriteDao.insert(FavoriteEntity(
                            id = fav.id,
                            name = fav.name,
                            artist = fav.artist,
                            album = fav.album ?: "",
                            pic = fav.pic,
                            url = fav.url,
                            addedAt = System.currentTimeMillis(),
                            source = fav.source ?: "netease",
                            mid = fav.mid ?: ""
                        ))
                    }
                }
            }

            // Import history (append)
            if (options.importHistory) {
                for (hist in data.history) {
                    val existing = historyDao.getByIdOnce(hist.id)
                    if (existing == null) {
                        historyDao.insert(HistoryEntity(
                            id = hist.id,
                            name = hist.name,
                            artist = hist.artist,
                            album = hist.album ?: "",
                            pic = hist.pic,
                            playedAt = hist.lastPlayedAt,
                            playCount = hist.playCount,
                            lastPlayedAt = hist.lastPlayedAt,
                            source = hist.source ?: "netease",
                            mid = hist.mid ?: ""
                        ))
                    } else {
                        // Merge: update playCount if backup has more plays
                        if (hist.playCount > existing.playCount) {
                            historyDao.updatePlayStats(hist.id, hist.lastPlayedAt)
                        }
                    }
                }
            }

            // Import calendar events
            // ponytail: ① (title,date) 相同视为同一事件，已存在则跳过插入——否则同一备份
            // 导入两次（静默恢复 + 云恢复/手动导入）事件成倍重复；② 备份里的 eventSongs
            // 挂的是备份时的旧 eventId，必须重映射到本库新插入行的 id，否则歌单串事件/丢失。
            if (options.importCalendar) {
                try {
                    val existingEvents = calendarEventDao.getAllOnce()
                    val eventIdMap = HashMap<Long, Long>() // 备份旧 eventId → 本库 eventId
                    for (event in data.calendarEvents) {
                        val existing = existingEvents.firstOrNull {
                            it.date == event.date && it.title == event.title
                        }
                        if (existing != null) {
                            eventIdMap[event.id] = existing.id
                            continue
                        }
                        val newId = calendarEventDao.insertEvent(CalendarEvent(
                            date = event.date,
                            title = event.title,
                            description = event.description,
                            eventType = event.eventType,
                            startTime = event.startTime,
                            endTime = event.endTime,
                            moodTag = event.moodTag,
                            hasAlarm = event.hasAlarm,
                            alarmTime = event.alarmTime
                        ))
                        eventIdMap[event.id] = newId
                    }
                    for (song in data.eventSongs) {
                        val targetEventId = eventIdMap[song.eventId] ?: continue // 挂不到任何事件的歌跳过
                        val alreadyImported = eventSongDao.getSongsForEvent(targetEventId).any {
                            it.songId == song.songId && it.playType == song.playType
                        }
                        if (alreadyImported) continue
                        eventSongDao.insertSong(EventSong(
                            eventId = targetEventId,
                            songId = song.songId,
                            songName = song.songName,
                            artist = song.artist,
                            coverUrl = song.coverUrl,
                            playType = song.playType,
                            orderIndex = song.orderIndex
                        ))
                    }
                } catch (e: Exception) { /* Calendar tables may not exist */ }
            }

            // Import diaries
            if (options.importDiaries) {
                try {
                    // ponytail: (date,content) 相同视为同一篇，跳过——否则同一备份重复导入日记成倍重复
                    val existingDiaries = musicDiaryDao.getAllDiaries()
                    for (diary in data.diaries) {
                        val exists = existingDiaries.any {
                            it.date == diary.date && it.content == diary.content
                        }
                        if (exists) continue
                        musicDiaryDao.insertDiary(MusicDiary(
                            date = diary.date,
                            content = diary.content,
                            songId = diary.songId,
                            moodBefore = diary.moodBefore,
                            moodAfter = diary.moodAfter
                        ))
                    }
                } catch (e: Exception) { /* Diary table may not exist */ }
            }

            true
        } catch (e: Exception) {
            Log.e(TAG, "importBackup failed", e)
            false
        }
    }

    // ============================================================
    // Startup restore check
    // ============================================================

    fun hasBackupFile(): Boolean {
        val autoBackup = File(BACKUP_DIR, AUTO_BACKUP_FILE)
        if (autoBackup.exists()) return true

        // Also check for manual backup files
        BACKUP_DIR.mkdirs()
        val files = BACKUP_DIR.listFiles { file ->
            file.name.startsWith(BACKUP_PREFIX) && file.name.endsWith(".json")
        }
        return files?.isNotEmpty() == true
    }

    fun getLatestBackupFile(): File? {
        BACKUP_DIR.mkdirs()
        val autoBackup = File(BACKUP_DIR, AUTO_BACKUP_FILE)
        if (autoBackup.exists()) return autoBackup

        val files = BACKUP_DIR.listFiles { file ->
            file.name.startsWith(BACKUP_PREFIX) && file.name.endsWith(".json")
        }
        return files?.maxByOrNull { it.lastModified() }
    }

    suspend fun isDatabaseEmpty(): Boolean {
        val favoriteCount = db.favoriteDao().getCount()
        return favoriteCount == 0
    }
}
