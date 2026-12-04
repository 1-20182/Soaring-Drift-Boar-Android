package com.melodyflow.app.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.util.Log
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

    /**
     * 手动备份（2026-09-27；取代原全项目零调用方的 `exportBackup()`）。
     *
     * 与 [autoBackup] 是一对分工明确的兄弟，不是重复：
     *  - **autoBackup** = 守夜人 —— 冷启动核对一次，**指纹去重**（内容没变就跳过），
     *    恒定覆盖单文件 `melodyflow_auto_backup.json`。它管「保底」。
     *  - **manualBackup** = 用户的手 —— 按下即执行，**绝不去重**：每次产出带时间戳的
     *    独立文件 `melodyflow_backup_yyyyMMdd_HHmmss_SSS.json`。它管「留档」，可回溯、可单份删。
     *    时间戳精确到**毫秒**（2026-09-27 用户拍板）：秒级精度下同一秒内连点两次会互相覆盖，
     *    那正是「绝不去重」这条承诺的漏洞 —— 既然承诺了每次都产出一份，就不能有任何一次被静默吃掉。
     *
     * 设计原则（用户诉求：「程序再智能，最终决策还是用户」）：手动备份**不受**
     * `auto_backup_enabled` 开关约束 —— 用户既然点了，就执行，不替用户否决自己的意志。
     *
     * ⚠️ 原 `exportBackup()` 的四道闸门**全缺**（与 autoBackup 加固前同一形态）：
     * 无权限判定、`mkdirs()` 不判返回值、无日志、无结果记录。现全部补齐。
     *
     * @return 成功返回新生成的备份文件；失败返回 null（原因见 [lastManualBackupState]）。
     */
    suspend fun manualBackup(): File? = withContext(Dispatchers.IO) {
        try {
            if (!hasStoragePermission()) {
                Log.e(TAG, "manualBackup：缺少「所有文件访问」权限，无法写 ${BACKUP_DIR.absolutePath}")
                recordManualResult(ok = false, reason = "missing_storage_permission")
                return@withContext null
            }
            if (!BACKUP_DIR.exists() && !BACKUP_DIR.mkdirs()) {
                Log.e(TAG, "manualBackup：备份目录创建失败 ${BACKUP_DIR.absolutePath}")
                recordManualResult(ok = false, reason = "mkdir_failed")
                return@withContext null
            }
            val data = collectBackupData()
            // 毫秒精度（SSS）：同一秒内连点两次也各留一份，不互相覆盖。
            // 字典序仍与时间序一致（定长格式），故按文件名排序也正确。
            val dateFormat = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.getDefault())
            val file = File(BACKUP_DIR, "${BACKUP_PREFIX}${dateFormat.format(Date())}.json")
            file.writeText(gson.toJson(data))
            recordManualResult(ok = true, reason = "written")
            Log.i(TAG, "manualBackup：写入成功 ${file.absolutePath}（${file.length()}B）")
            file
        } catch (e: Exception) {
            Log.e(TAG, "manualBackup 失败：${e.javaClass.simpleName}: ${e.message}", e)
            recordManualResult(ok = false, reason = e.javaClass.simpleName)
            null
        }
    }

    /** 记录本轮手动备份结果，供网盘页展示「上次手动备份」状态。 */
    private fun recordManualResult(ok: Boolean, reason: String) {
        try {
            appContext.getSharedPreferences("melodyflow_backup", 0).edit()
                .putLong("last_manual_backup_at", System.currentTimeMillis())
                .putBoolean("last_manual_backup_ok", ok)
                .putString("last_manual_backup_reason", reason)
                .apply()
        } catch (_: Exception) {
            // 结果记录自身失败不影响备份主流程
        }
    }

    /**
     * 启动时自动备份（每次冷启动核对一次）。
     *
     * ⚠️ 2026-09-27 加固：此前本方法**四道闸门同时失守**，导致「一次都没触发过」且完全无痕：
     *  ① **无存储权限判定** —— 直接 `mkdirs()` + `writeText()`。Android 11+ 写外置公共目录必须持有
     *     MANAGE_EXTERNAL_STORAGE，未授予时 `writeText()` 抛 FileNotFoundException(EACCES)，
     *     被下方裸 catch 吞掉。`CacheManager.ensureWritable()` 早已踩过同一坑并补齐闸门（注释写着
     *     「无权限或目录建不出时静默失败」），此处是漏网之鱼。
     *  ② **catch 静默** —— 原实现 `catch (e: Exception) { false }` 零日志，失败不可观测，
     *     用户只能靠翻备份目录猜（而目录里什么都没有）。
     *  ③ **指纹闸门不看文件存在性** —— 备份文件被删/被清理后 prefs 里指纹仍在，
     *     内容未变即永久跳过 → 「文件没了也永远不再生成」。
     *  ④ **`mkdirs()` 返回值未判** —— 返回 false 不抛异常，目录建不出时静默失败。
     * 现全部补齐，并把本轮结果（成败/原因/时间）落到 melodyflow_backup，供网盘页如实展示。
     */
    suspend fun autoBackup(): Boolean = withContext(Dispatchers.IO) {
        try {
            // ponytail: auto_backup_enabled 存在 melodyflow_settings（设置页写入），
            // last_backup_fingerprint / last_auto_backup 存在 melodyflow_backup（本类管理）
            val settingsPrefs = appContext.getSharedPreferences("melodyflow_settings", 0)
            if (!settingsPrefs.getBoolean("auto_backup_enabled", true)) {
                Log.i(TAG, "autoBackup：已在设置中关闭，跳过")
                return@withContext false
            }

            // ① 权限闸门：与 CacheManager.hasStoragePermission() 同一判据，避免两处口径打架
            if (!hasStoragePermission()) {
                Log.e(TAG, "autoBackup：缺少「所有文件访问」权限，无法写 ${BACKUP_DIR.absolutePath}")
                recordResult(ok = false, reason = "missing_storage_permission")
                return@withContext false
            }

            val prefs = appContext.getSharedPreferences("melodyflow_backup", 0)

            // 每次启动核对 —— 有新增才重写备份，无新增直接跳过（不产生多余备份）。
            val data = collectBackupData()
            // exportDate 是每次生成都变的时间戳，归一化到 0 后才作内容指纹，
            // 否则指纹永远不同 → 永远误判"有新增" → 每次启动都重写备份。
            val fp = fingerprint(gson.toJson(data.copy(exportDate = 0L)))
            val target = File(BACKUP_DIR, AUTO_BACKUP_FILE)

            // ③ 指纹 + 文件存在性双闸门：内容没变**且目标文件确实在位**才跳过。
            // 只看指纹不看文件，会撞上「用户清了备份目录 → 指纹还在 → 永远不再生成」。
            if (fp == prefs.getString("last_backup_fingerprint", null) &&
                target.exists() && target.length() > 0L
            ) {
                Log.i(TAG, "autoBackup：内容未变化且备份文件在位，跳过（fp=${fp.take(8)}）")
                recordResult(ok = true, reason = "unchanged")
                return@withContext true
            }

            // ④ 目录创建：mkdirs() 失败只返回 false 不抛异常，必须显式判返回值
            if (!BACKUP_DIR.exists() && !BACKUP_DIR.mkdirs()) {
                Log.e(TAG, "autoBackup：备份目录创建失败 ${BACKUP_DIR.absolutePath}")
                recordResult(ok = false, reason = "mkdir_failed")
                return@withContext false
            }

            target.writeText(gson.toJson(data))
            prefs.edit()
                .putString("last_backup_fingerprint", fp)
                .putLong("last_auto_backup", System.currentTimeMillis())
                .apply()
            recordResult(ok = true, reason = "written")
            Log.i(TAG, "autoBackup：写入成功 ${target.absolutePath}（${target.length()}B）")
            true
        } catch (e: Exception) {
            // ② 不再静默：原实现让所有失败无痕，线上无法定位
            Log.e(TAG, "autoBackup 失败：${e.javaClass.simpleName}: ${e.message}", e)
            recordResult(ok = false, reason = e.javaClass.simpleName)
            false
        }
    }

    /** 把本轮自动备份结果落到 melodyflow_backup，供网盘页展示「上次自动备份」状态。 */
    private fun recordResult(ok: Boolean, reason: String) {
        try {
            appContext.getSharedPreferences("melodyflow_backup", 0).edit()
                .putLong("last_auto_backup_at", System.currentTimeMillis())
                .putBoolean("last_auto_backup_ok", ok)
                .putString("last_auto_backup_reason", reason)
                .apply()
        } catch (_: Exception) {
            // 结果记录自身失败不影响备份主流程
        }
    }

    /**
     * 能否写外置公共目录。
     * Android 11+（API 30+）只认 MANAGE_EXTERNAL_STORAGE（`Environment.isExternalStorageManager()`）；
     * 低版本走运行时 WRITE_EXTERNAL_STORAGE。与 [CacheManager.hasStoragePermission] 同源，
     * 两处必须保持一致判据，否则会出现「缓存写得出、备份写不出」的口径分裂。
     */
    fun hasStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            appContext.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    /**
     * 上次自动备份的 (时间戳, 是否成功, 原因)。从未跑过时时间戳为 0。
     * 此前 `last_auto_backup` 只有写入、全项目无任何读取点 —— 用户无从得知备份到底跑没跑，
     * 这是「一次都没触发过」这个观感的另一半来源。现供网盘页消费。
     */
    fun lastAutoBackupState(): Triple<Long, Boolean, String> {
        val p = appContext.getSharedPreferences("melodyflow_backup", 0)
        return Triple(
            p.getLong("last_auto_backup_at", 0L),
            p.getBoolean("last_auto_backup_ok", false),
            p.getString("last_auto_backup_reason", "") ?: ""
        )
    }

    /**
     * 上次**手动**备份的 (时间戳, 是否成功, 原因)。从未手动备份过时时间戳为 0。
     * 与 [lastAutoBackupState] 分开存：手动与自动是两条独立时间轴，混在一起会分不清
     * 「用户自己点的」还是「冷启动自己跑的」—— 而这两者对用户的含义完全不同。
     */
    fun lastManualBackupState(): Triple<Long, Boolean, String> {
        val p = appContext.getSharedPreferences("melodyflow_backup", 0)
        return Triple(
            p.getLong("last_manual_backup_at", 0L),
            p.getBoolean("last_manual_backup_ok", false),
            p.getString("last_manual_backup_reason", "") ?: ""
        )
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
                // 导入是「按 id 追加 + 合并」，可能把表顶过 HISTORY_LIMIT（备份来自多台设备/老版本时
                // 很容易超）；这里立刻裁一次，保证「库里行数 = 计数 = 最近播放列表」都停在 1000。
                historyDao.trimOldRecords()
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
