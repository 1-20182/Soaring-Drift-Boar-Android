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

    suspend fun createPlaylist(name: String): Long {
        val now = System.currentTimeMillis()
        return playlistDao.insert(PlaylistEntity(name = name, createdAt = now, updatedAt = now))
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