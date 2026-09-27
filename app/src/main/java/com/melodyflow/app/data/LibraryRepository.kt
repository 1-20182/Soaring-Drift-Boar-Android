package com.melodyflow.app.data

import com.melodyflow.app.db.FavoriteEntity
import com.melodyflow.app.db.HistoryEntity
import com.melodyflow.app.db.LocalSongEntity
import com.melodyflow.app.db.MusicDatabase
import com.melodyflow.app.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * D1: MusicRepository 拆分 Phase 1 — 收藏(F) + 历史(G) 封闭集群。
 *
 * 依据 AGENTS.md brooks-audit：收藏/历史内部封闭、不反向依赖播放解析层，
 * 是天然可拆的集群。本类承载两者全部 DAO 访问；MusicRepository 保留同名方法
 * 委托给本类，调用方零改动（硬约束：拆后保留同名方法）。
 *
 * 待播(P) 集群在 MusicService 内以内存 playlist 承载，不走 DB，无需拆分。
 */
class LibraryRepository(private val db: MusicDatabase) {

    private val favoriteDao = db.favoriteDao()
    private val historyDao = db.historyDao()
    private val localSongDao = db.localSongDao()

    // ============================================================
    // Favorites（收藏）
    // ============================================================

    fun getFavorites(): Flow<List<FavoriteEntity>> = favoriteDao.getAll()

    suspend fun addFavorite(song: Song) {
        favoriteDao.insert(
            FavoriteEntity(
                id = song.id,
                name = song.name,
                artist = song.artist,
                album = song.album,
                pic = song.pic,
                url = song.url,
                vid = song.vid,
                source = song.source,
                mid = song.mid
            )
        )
    }

    suspend fun removeFavorite(songId: String) {
        favoriteDao.deleteById(songId)
    }

    fun isFavorite(songId: String): Flow<Boolean> = favoriteDao.isFavorite(songId)

    suspend fun isFavoriteSync(songId: String): Boolean {
        return favoriteDao.isFavoriteSync(songId)
    }

    suspend fun clearFavorites() {
        favoriteDao.clearAll()
    }

    /** 直接获取所有收藏（非 Flow），供 FavoriteSyncManager 使用 */
    suspend fun getAllFavoritesDirect(): List<FavoriteEntity> = favoriteDao.getAllOnce()

    /**
     * 收藏条数（`SELECT COUNT(*)`）。
     *
     * 与 [getAllFavoritesDirect]`.size` 的区别：后者要把整表实体拉出来再取长度，
     * 资料库页只想要个数字时纯属浪费（收藏上千首时是主线程外的长查询 → 计数迟迟不出、
     * 界面先闪一个 0）。计数请一律走本方法。
     */
    suspend fun getFavoriteCount(): Int = favoriteDao.getCount()

    // ============================================================
    // History（播放历史）
    // ============================================================

    fun getHistory(): Flow<List<HistoryEntity>> = historyDao.getAll()

    /** 一次性获取播放历史（非 Flow），供歌单添加等一次性场景使用 */
    suspend fun getHistoryOnce(): List<HistoryEntity> = historyDao.getAllOnce()

    // ============================================================
    // LocalSongs（本地音乐）
    // ============================================================

    /**
     * 本地曲库全量 Flow。首页「继续播放」行的「本地音乐」方块订阅它 ——
     * 扫描到新歌 / 本地文件被删都会即时反映到方块封面与曲目数，无需手动刷新。
     */
    fun getLocalSongs(): Flow<List<LocalSongEntity>> = localSongDao.getAll()

    /** 播放历史条数。理由同 [getFavoriteCount]：只要数字就别拉整表。 */
    suspend fun getHistoryCount(): Int = historyDao.getCount()

    /** 从历史记录恢复完整 Song（含 source/mid），首页点击最近播放时优先使用 */
    suspend fun getHistorySongById(songId: String): Song? = withContext(Dispatchers.IO) {
        historyDao.getByIdOnce(songId)?.let { entity ->
            Song(
                id = entity.id, name = entity.name, artist = entity.artist,
                album = entity.album, pic = entity.pic, url = entity.url,
                source = entity.source, vid = entity.vid, mid = entity.mid
            )
        }
    }

    suspend fun addToHistory(song: Song) {
        val now = System.currentTimeMillis()
        historyDao.insert(
            HistoryEntity(
                id = song.id,
                name = song.name,
                artist = song.artist,
                album = song.album,
                pic = song.pic,
                url = song.url,
                playedAt = now,
                playCount = 1,
                lastPlayedAt = now,
                vid = song.vid,
                source = song.source,
                mid = song.mid
            )
        )
        // 如果歌曲已存在（insert 被 IGNORE），则更新播放统计
        historyDao.updatePlayStats(song.id, now)
        historyDao.trimOldRecords()
    }

    suspend fun clearHistory() {
        historyDao.clearAll()
    }

    /** 直接插入历史实体（网易云历史同步等批量导入场景，MusicRepository.syncNeteaseHistory 使用） */
    suspend fun insertHistoryDirect(entity: HistoryEntity) {
        try {
            historyDao.insert(entity)
        } catch (_: Exception) {
            // 唯一索引冲突（已存在）或并发写入时忽略单条失败，不中断批量同步
        }
    }

    /** 多端同步：按 id 合并收藏（REPLACE 覆盖同名） */
    suspend fun upsertFavoritesFromSync(items: List<FavoriteEntity>) {
        items.forEach { favoriteDao.insert(it) }
    }

    /** 多端同步：按 id 合并历史（冲突忽略，保留本机播放统计） */
    suspend fun upsertHistoryFromSync(items: List<HistoryEntity>) {
        items.forEach { insertHistoryDirect(it) }
    }
}
