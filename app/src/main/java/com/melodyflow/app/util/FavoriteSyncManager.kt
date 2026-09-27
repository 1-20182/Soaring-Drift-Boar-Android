package com.melodyflow.app.util

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.melodyflow.app.data.MusicRepository
import com.melodyflow.app.data.NeteaseAuthManager
import com.melodyflow.app.data.QqAuthManager
import com.melodyflow.app.data.QqMusicApi
import com.melodyflow.app.db.FavoriteEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * 收藏反向同步管理器 — 将本地收藏同步到网易云/QQ 音乐的**自建歌单**。
 *
 * ponytail: 同步目标为用户可配置名称的歌单（默认"MelodyFlow收藏"），
 * 不直接修改"我喜欢"，避免污染用户已有收藏。
 * 网易云使用 /playlist/tracks 批量添加（每批最多 1000 首）；
 * QQ 音乐使用 AddSonglist（单次可添加多首）。
 */
object FavoriteSyncManager {

    private const val TAG = "FavoriteSync"
    private const val PREFS_NAME = "MelodyFlow"
    private const val KEY_SYNC_NETEASE_ENABLED = "sync_netease_enabled"
    private const val KEY_SYNC_QQ_ENABLED = "sync_qq_enabled"
    private const val KEY_SYNC_PROMPT_SHOWN_VERSION = "sync_prompt_shown_version"
    private const val KEY_LAST_SYNC_TIME = "last_sync_time"
    private const val KEY_AUTO_SYNC_ENABLED = "auto_sync_enabled"
    private const val KEY_AUTO_SYNC_INTERVAL_HOURS = "auto_sync_interval_hours"
    private const val KEY_SYNC_PLAYLIST_NAME = "sync_playlist_name"
    // 缓存已创建歌单的 ID，避免重复创建
    private const val KEY_NETEASE_PLAYLIST_ID = "sync_netease_playlist_id"
    private const val KEY_QQ_PLAYLIST_DIR_ID = "sync_qq_playlist_dir_id"

    // ===== 进度流 =====
    data class SyncProgress(
        val stage: String = "",       // "网易云" / "QQ音乐"
        val current: Int = 0,
        val total: Int = 0,
        val songName: String = "",
        val isDone: Boolean = false,
        val result: SyncResult? = null
    )

    private val _progress = MutableStateFlow(SyncProgress())
    val progressFlow: StateFlow<SyncProgress> = _progress.asStateFlow()

    var neteaseSyncEnabled: Boolean
        get() = getPrefs()?.getBoolean(KEY_SYNC_NETEASE_ENABLED, false) ?: false
        set(value) { getPrefs()?.edit()?.putBoolean(KEY_SYNC_NETEASE_ENABLED, value)?.apply() }

    var qqSyncEnabled: Boolean
        get() = getPrefs()?.getBoolean(KEY_SYNC_QQ_ENABLED, false) ?: false
        set(value) { getPrefs()?.edit()?.putBoolean(KEY_SYNC_QQ_ENABLED, value)?.apply() }

    var autoSyncEnabled: Boolean
        get() = getPrefs()?.getBoolean(KEY_AUTO_SYNC_ENABLED, false) ?: false
        set(value) { getPrefs()?.edit()?.putBoolean(KEY_AUTO_SYNC_ENABLED, value)?.apply() }

    /** 自动同步间隔（小时），默认 6 */
    var autoSyncIntervalHours: Int
        get() = getPrefs()?.getInt(KEY_AUTO_SYNC_INTERVAL_HOURS, 6) ?: 6
        set(value) { getPrefs()?.edit()?.putInt(KEY_AUTO_SYNC_INTERVAL_HOURS, value)?.apply() }

    /** 同步歌单名称，默认 "MelodyFlow收藏" */
    var syncPlaylistName: String
        get() = getPrefs()?.getString(KEY_SYNC_PLAYLIST_NAME, "MelodyFlow收藏") ?: "MelodyFlow收藏"
        set(value) { getPrefs()?.edit()?.putString(KEY_SYNC_PLAYLIST_NAME, value)?.apply() }

    fun getLastSyncTime(): Long = getPrefs()?.getLong(KEY_LAST_SYNC_TIME, 0L) ?: 0L

    fun shouldShowSyncPrompt(currentVersionCode: Int): Boolean {
        val prefs = getPrefs() ?: return false
        val shownVersion = prefs.getInt(KEY_SYNC_PROMPT_SHOWN_VERSION, 0)
        return shownVersion < currentVersionCode
    }

    fun markSyncPromptShown(versionCode: Int) {
        getPrefs()?.edit()?.putInt(KEY_SYNC_PROMPT_SHOWN_VERSION, versionCode)?.apply()
    }

    /** 歌单名称变更时清除缓存的歌单 ID，下次同步会重新查找/创建 */
    fun clearCachedPlaylistIds() {
        getPrefs()?.edit()?.remove(KEY_NETEASE_PLAYLIST_ID)?.remove(KEY_QQ_PLAYLIST_DIR_ID)?.apply()
    }

    /**
     * 确保网易云同步歌单存在：先查缓存 → 查用户歌单 → 创建新歌单。
     * 返回歌单 ID，失败返回 null。
     */
    private suspend fun ensureNeteasePlaylist(repo: MusicRepository): String? {
        // 1. 缓存
        val cached = getPrefs()?.getString(KEY_NETEASE_PLAYLIST_ID, null)
        if (!cached.isNullOrBlank()) {
            Log.d(TAG, "Netease playlist cached: $cached")
            return cached
        }
        // 2. 查找已有歌单
        val uid = repo.getNeteaseUid()
        if (uid != null) {
            val found = repo.findNeteasePlaylistByName(uid, syncPlaylistName)
            if (found != null) {
                getPrefs()?.edit()?.putString(KEY_NETEASE_PLAYLIST_ID, found)?.apply()
                Log.d(TAG, "Netease playlist found: $found")
                return found
            }
        }
        // 3. 创建
        val created = repo.createNeteasePlaylist(syncPlaylistName)
        if (created != null) {
            getPrefs()?.edit()?.putString(KEY_NETEASE_PLAYLIST_ID, created)?.apply()
            Log.d(TAG, "Netease playlist created: $created")
        }
        return created
    }

    /**
     * 确保 QQ 音乐同步歌单存在：先查缓存 → 查用户歌单 → 创建新歌单。
     * 返回 dirId，失败返回 null。
     */
    private suspend fun ensureQqPlaylist(repo: MusicRepository): Long? {
        // 1. 缓存
        val cached = getPrefs()?.getLong(KEY_QQ_PLAYLIST_DIR_ID, 0L) ?: 0L
        if (cached > 0L) {
            Log.d(TAG, "QQ playlist cached dirId: $cached")
            return cached
        }
        // 2. 查找
        val found = repo.findQqPlaylistByName(syncPlaylistName)
        if (found != null) {
            getPrefs()?.edit()?.putLong(KEY_QQ_PLAYLIST_DIR_ID, found.second)?.apply()
            Log.d(TAG, "QQ playlist found: tid=${found.first}, dirId=${found.second}")
            return found.second
        }
        // 3. 创建
        val dirId = repo.createQqPlaylist(syncPlaylistName)
        if (dirId != null && dirId > 0) {
            getPrefs()?.edit()?.putLong(KEY_QQ_PLAYLIST_DIR_ID, dirId)?.apply()
            Log.d(TAG, "QQ playlist created: dirId=$dirId")
            return dirId
        }
        // 4. 降级：创建歌单需要 p_skey（QQ 网页登录态），大多数用户只有 qqmusic_key，
        // fcg 接口无法认证，回退到"我喜欢" (dirId=201)
        Log.w(TAG, "QQ create playlist failed, falling back to 我喜欢 (dirId=201)")
        _progress.value = _progress.value.copy(songName = "QQ音乐无法创建歌单，将同步到我喜欢")
        return 201L
    }

    /**
     * 执行反向同步，带实时进度回调。
     * 同步到自建歌单而非"我喜欢"。
     */
    suspend fun syncFavorites(
        favorites: List<FavoriteEntity>,
        repo: MusicRepository
    ): SyncResult = withContext(Dispatchers.IO) {
        val neteaseSongs = favorites.filter { it.source == "netease" }
        val qqSongs = favorites.filter { it.source == "tencent" }
        val totalAll = neteaseSongs.size + qqSongs.size

        var neteaseSynced = 0
        var neteaseFailed = 0
        var qqSynced = 0
        var qqFailed = 0

        _progress.value = SyncProgress(stage = "准备中...", total = totalAll)

        // ponytail: 不再每次同步前清缓存——保留缓存的歌单 ID，后续同步直接合并歌曲到同一歌单。
        // 旧版清缓存是为避免"我喜欢"歌单 ID 误用，现已改为自建歌单，无需清缓存。
        // 保留缓存后：首次 find/create → 缓存，后续同步直接用缓存 ID 添加歌曲（合并而非重复创建）。

        // ===== 同步网易云 =====
        if (neteaseSyncEnabled && neteaseSongs.isNotEmpty()) {
            val isLoggedIn = NeteaseAuthManager.isLoggedIn()
            Log.d(TAG, "Sync netease: ${neteaseSongs.size} songs, isLoggedIn=$isLoggedIn")
            if (!isLoggedIn) {
                neteaseFailed = neteaseSongs.size
                Log.w(TAG, "Netease sync skipped: not logged in")
            } else {
                // ponytail: 同步前先刷新 Cookie 并等待完成——修复首次同步100%失败
                // 原因：应用启动时 Cookie 刷新是异步的，手动同步可能在新 Cookie 写入前就开始
                _progress.value = SyncProgress(
                    stage = "网易云", current = 0, total = neteaseSongs.size,
                    songName = "刷新登录态..."
                )
                val cookieValid = com.melodyflow.app.MelodyFlowApp.refreshNeteaseCookieSync()
                if (!cookieValid) {
                    neteaseFailed = neteaseSongs.size
                    Log.w(TAG, "Netease sync skipped: cookie expired, need re-login")
                    _progress.value = SyncProgress(
                        stage = "网易云", current = neteaseSongs.size, total = neteaseSongs.size,
                        songName = "Cookie 已过期，请重新登录网易云音乐"
                    )
                } else {
                    // ponytail: 验证 Cookie 身份与本地 UID 一致，防止歌单创建到错误账号
                    val realUid = repo.getNeteaseUid()
                    val localUid = NeteaseAuthManager.getUid()
                    if (realUid != null && realUid != localUid) {
                        // Cookie 对应的 UID 与本地存储不一致，用真实 UID 修正
                        Log.w(TAG, "Netease UID mismatch: local=$localUid, cookie=$realUid — updating local UID")
                        val cookie = NeteaseAuthManager.getCookie()
                        val nickname = NeteaseAuthManager.getNickname()
                        val avatar = NeteaseAuthManager.getAvatar()
                        val loginType = NeteaseAuthManager.getLoginType()
                        NeteaseAuthManager.saveLogin(cookie, realUid, nickname, avatar, loginType)
                    }
                    _progress.value = SyncProgress(
                        stage = "网易云", current = 0, total = neteaseSongs.size,
                        songName = "准备歌单..."
                    )
                    val playlistId = ensureNeteasePlaylist(repo)
                    if (playlistId == null) {
                        neteaseFailed = neteaseSongs.size
                        Log.w(TAG, "Netease sync skipped: cannot create/find playlist")
                    } else {
                        // 使用 /playlist/tracks 批量添加，每批最多 1000 首
                        val batchSize = 1000
                        val songIds = neteaseSongs.map { it.id }
                        for (batchStart in songIds.indices step batchSize) {
                            val batch = songIds.subList(batchStart, minOf(batchStart + batchSize, songIds.size))
                            _progress.value = SyncProgress(
                                stage = "网易云",
                                current = batchStart + batch.size,
                                total = neteaseSongs.size,
                                songName = "添加第 ${batchStart + 1}-${batchStart + batch.size} 首...",
                                isDone = false
                            )
                            try {
                                val ok = repo.addSongsToNeteasePlaylist(playlistId, batch)
                                if (ok) {
                                    neteaseSynced += batch.size
                                } else {
                                    neteaseFailed += batch.size
                                }
                            } catch (e: Exception) {
                                Log.w(TAG, "Netease batch add failed", e)
                                neteaseFailed += batch.size
                            }
                            delay(2000)
                        }
                    }
                }
            }
            Log.d(TAG, "Sync netease done: synced=$neteaseSynced, failed=$neteaseFailed")
        }

        // ===== 同步 QQ 音乐 =====
        if (qqSyncEnabled && qqSongs.isNotEmpty()) {
            val cookie = QqAuthManager.getCookie()
            _progress.value = SyncProgress(
                stage = "QQ音乐", current = 0, total = qqSongs.size,
                songName = "准备歌单..."
            )
            if (cookie.isNotBlank()) {
                val dirId = ensureQqPlaylist(repo)
                if (dirId == null) {
                    qqFailed = qqSongs.size
                    Log.w(TAG, "QQ sync skipped: cannot create/find playlist")
                } else {
                    _progress.value = SyncProgress(
                        stage = "QQ音乐", current = 0, total = qqSongs.size,
                        songName = "查询歌曲ID..."
                    )
                    val knownIds = mutableMapOf<FavoriteEntity, Long>()
                    val needLookup = mutableListOf<FavoriteEntity>()

                    for (fav in qqSongs) {
                        val numId = fav.id.toLongOrNull()
                        if (numId != null) {
                            knownIds[fav] = numId
                        } else if (!fav.mid.isNullOrBlank()) {
                            needLookup.add(fav)
                        }
                    }

                    if (needLookup.isNotEmpty()) {
                        try {
                            val mids = needLookup.mapNotNull { it.mid?.ifBlank { null } }
                            val midToId = QqMusicApi.batchFetchSongIds(repo.getOkClient(), mids)
                            for (fav in needLookup) {
                                fav.mid?.let { midToId[it] }?.let { id -> knownIds[fav] = id }
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "batchFetchSongIds failed", e)
                        }
                    }

                    val songIds = knownIds.values.toList()
                    if (songIds.isNotEmpty()) {
                        _progress.value = SyncProgress(
                            stage = "QQ音乐", current = qqSongs.size, total = qqSongs.size,
                            songName = "添加 ${songIds.size} 首歌曲..."
                        )
                        try {
                            val result = repo.addSongsToQqPlaylist(dirId, songIds)
                            if (result) qqSynced = songIds.size else qqFailed = songIds.size
                        } catch (e: Exception) {
                            Log.w(TAG, "Sync QQ failed", e)
                            qqFailed = songIds.size
                        }
                    } else {
                        qqFailed = qqSongs.size
                        Log.w(TAG, "QQ sync skipped: no valid songIds after lookup")
                    }
                }
            } else {
                qqFailed = qqSongs.size
                Log.w(TAG, "QQ sync skipped: no cookie")
            }
        }

        val result = SyncResult(neteaseSynced, neteaseFailed, qqSynced, qqFailed)
        if (neteaseSynced > 0 || qqSynced > 0) {
            getPrefs()?.edit()?.putLong(KEY_LAST_SYNC_TIME, System.currentTimeMillis())?.apply()
        }
        _progress.value = SyncProgress(stage = "完成", total = totalAll, current = totalAll, isDone = true, result = result)
        result
    }

    private var prefsCache: SharedPreferences? = null
    private fun getPrefs(): SharedPreferences? {
        if (prefsCache == null) {
            val ctx = MelodyFlowAppProvider.context ?: return null
            prefsCache = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }
        return prefsCache
    }

    data class SyncResult(
        val neteaseSynced: Int,
        val neteaseFailed: Int,
        val qqSynced: Int,
        val qqFailed: Int
    ) {
        val totalSynced get() = neteaseSynced + qqSynced
        val totalFailed get() = neteaseFailed + qqFailed
    }
}

object MelodyFlowAppProvider {
    // ponytail: lint 报 StaticFieldLeak 为误报——此处持 applicationContext（进程级单例，非 Activity/View），不构成泄漏。
    @Volatile
    @android.annotation.SuppressLint("StaticFieldLeak")
    var context: android.content.Context? = null
        private set

    fun init(ctx: android.content.Context) {
        context = ctx.applicationContext
    }
}
