package com.melodyflow.app.data

import com.melodyflow.app.db.MusicDatabase
import com.melodyflow.app.db.PlaylistEntity
import com.melodyflow.app.db.PlaylistSongEntity
import com.melodyflow.app.model.Song
import kotlinx.coroutines.flow.Flow

/**
 * 自定义歌单（创建/编辑/管理）：playlists + playlist_songs 两张表的全部访问。
 * 独立集群，不依赖播放解析层，与 LibraryRepository 同级的封闭 DAO 封装。
 */
class CustomPlaylistRepository(private val db: MusicDatabase) {

    private val playlistDao = db.playlistDao()
    private val songDao = db.playlistSongDao()

    // ============================================================
    // Playlists
    // ============================================================

    fun getPlaylists(): Flow<List<PlaylistEntity>> = playlistDao.getAll()

    suspend fun getPlaylistsOnce(): List<PlaylistEntity> = playlistDao.getAllOnce()

    suspend fun getPlaylist(id: Long): PlaylistEntity? = playlistDao.getById(id)

    /**
     * 新建歌单。
     *
     * [source] 区分「用户手动创建」与「平台导入」（2026-09-25 用户要求两者不要混在一起），
     * 默认 [PlaylistEntity.SOURCE_MANUAL]；导入流程必须显式传 [PlaylistEntity.SOURCE_IMPORT]，
     * 否则歌单会被归到「我创建的」区，与导入语义不符。
     */
    suspend fun createPlaylist(
        name: String,
        source: String = PlaylistEntity.SOURCE_MANUAL
    ): Long {
        val now = System.currentTimeMillis()
        return playlistDao.insert(
            PlaylistEntity(name = name, createdAt = now, updatedAt = now, source = source)
        )
    }

    suspend fun renamePlaylist(id: Long, name: String) {
        playlistDao.rename(id, name)
    }

    /**
     * 歌单名是否已被其他歌单占用（trim + 忽略大小写比较，[excludeId] 用于重命名时排除自身）。
     * 新建/重命名入口统一走这里做「此名字已重复」校验，避免同名歌单破坏
     * 首页主题歌单按名复用（firstOrNull { it.name == ... }）的假设。
     */
    suspend fun isNameTaken(name: String, excludeId: Long = -1L): Boolean {
        val normalized = name.trim().lowercase()
        if (normalized.isEmpty()) return false
        return getPlaylistsOnce().any { it.id != excludeId && it.name.trim().lowercase() == normalized }
    }

    suspend fun deletePlaylist(id: Long) {
        songDao.deleteByPlaylistId(id)
        playlistDao.deleteById(id)
    }

    // ============================================================
    // Songs
    // ============================================================

    fun getPlaylistSongsFlow(playlistId: Long): Flow<List<PlaylistSongEntity>> =
        songDao.getSongsFlow(playlistId)

    suspend fun getPlaylistSongs(playlistId: Long): List<PlaylistSongEntity> =
        songDao.getSongs(playlistId)

    suspend fun getPlaylistSongsAsSong(playlistId: Long): List<Song> =
        songDao.getSongs(playlistId).map { it.toSong() }

    /** 添加歌曲到歌单，已存在则跳过；返回是否新增 */
    suspend fun addSong(playlistId: Long, song: Song): Boolean {
        if (songDao.findSong(playlistId, song.id) != null) return false
        val nextIndex = songDao.getCount(playlistId)
        songDao.insert(
            PlaylistSongEntity(
                playlistId = playlistId,
                orderIndex = nextIndex,
                songId = song.id,
                songName = song.name,
                artist = song.artist,
                album = song.album,
                coverUrl = song.pic,
                source = song.source,
                mid = song.mid
            )
        )
        playlistDao.incrementCount(playlistId)
        return true
    }

    suspend fun removeSong(playlistId: Long, entity: PlaylistSongEntity) {
        songDao.delete(entity)
        playlistDao.decrementCount(playlistId)
    }

    /**
     * 一键去重：同一 songId 只保留**最早添加**的那条（列表已按 orderIndex 升序），其余删除并校准 songCount。
     *
     * 跨平台导入最常见的脏数据就是重复曲目 —— 源歌单本身有重复，或同一歌单被导入两次叠加。
     * 重复曲目会让"随机播放"反复撞到同一首、也让人工整理的歌单看起来比实际长。
     *
     * @return 实际删除的条数，0 表示本来就没有重复（调用方据此提示"没有重复"而不是"已清理 0 首"）。
     */
    suspend fun dedupe(playlistId: Long): Int {
        val all = songDao.getSongs(playlistId)
        if (all.size < 2) return 0
        val seen = HashSet<String>(all.size)
        val duplicates = all.filter { !seen.add(it.songId) }
        if (duplicates.isEmpty()) return 0
        duplicates.forEach { songDao.delete(it) }
        playlistDao.setCount(playlistId, all.size - duplicates.size)
        return duplicates.size
    }

    /**
     * 批量移除（多选删除）。用 [PlaylistSongEntity.id] 而不是 songId 定位 ——
     * 同一个 songId 在去重前可能出现多条，用 songId 会误删所有同名项。
     *
     * @return 实际删除的条数。
     */
    suspend fun removeSongs(playlistId: Long, entityIds: Collection<Long>): Int {
        if (entityIds.isEmpty()) return 0
        val idSet = entityIds.toHashSet()
        val all = songDao.getSongs(playlistId)
        val doomed = all.filter { it.id in idSet }
        if (doomed.isEmpty()) return 0
        doomed.forEach { songDao.delete(it) }
        playlistDao.setCount(playlistId, all.size - doomed.size)
        return doomed.size
    }

    /** 歌单曲目数（COUNT，不拉整表）。 */
    suspend fun songCount(playlistId: Long): Int = songDao.getCount(playlistId)

    /**
     * 整表替换曲目（「每日推荐」专属歌单专用）。
     *
     * 算法每天产出一批新歌，歌单内容应整体刷新而不是逐首增删 ——
     * 先清空再按推荐顺序写入，一次校准 songCount 与封面，避免 N 次写放大。
     *
     * @return 实际写入条数（已按 songId 去重）。
     */
    suspend fun replacePlaylistSongs(playlistId: Long, songs: List<Song>): Int {
        val unique = songs.distinctBy { it.id }
        songDao.deleteByPlaylistId(playlistId)
        if (unique.isEmpty()) {
            playlistDao.setCount(playlistId, 0)
            return 0
        }
        val now = System.currentTimeMillis()
        songDao.insertAll(unique.mapIndexed { index, song ->
            PlaylistSongEntity(
                playlistId = playlistId,
                orderIndex = index,
                songId = song.id,
                songName = song.name,
                artist = song.artist,
                album = song.album,
                coverUrl = song.pic,
                source = song.source,
                mid = song.mid,
                addedAt = now
            )
        })
        playlistDao.setCount(playlistId, unique.size)
        playlistDao.updateCoverUrl(playlistId, unique.first().pic)
        return unique.size
    }

    /** 拖拽排序：按传入顺序重写 orderIndex 并刷新歌单 updatedAt */
    suspend fun reorderSongs(playlistId: Long, ordered: List<PlaylistSongEntity>) {
        songDao.reorder(ordered)
        playlistDao.touch(playlistId)
    }

    /** 歌单封面：优先取第一首歌曲封面，否则用歌单自身 coverUrl */
    suspend fun resolveCover(playlistId: Long): String {
        val first = songDao.getSongs(playlistId).firstOrNull()?.coverUrl
        if (!first.isNullOrBlank()) return first
        return playlistDao.getById(playlistId)?.coverUrl ?: ""
    }
}

private fun PlaylistSongEntity.toSong(): Song = Song(
    id = songId,
    name = songName,
    artist = artist,
    album = album,
    pic = coverUrl,
    source = source,
    mid = mid
)