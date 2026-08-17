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