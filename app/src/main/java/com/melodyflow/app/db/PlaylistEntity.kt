package com.melodyflow.app.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    val coverUrl: String = "",
    val songCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /**
     * 歌单来源（2026-09-25 用户要求「自建歌单不要和平台导入的混」）。
     *
     * - [SOURCE_MANUAL]：用户手动创建（资料库「＋新建」）；
     * - [SOURCE_IMPORT]：由「导入歌单」流程生成（链接导入 / 文字导入 / 跨平台迁移）；
     * - [SOURCE_DAILY]：算法每日生成并整表替换的「每日推荐」专属歌单。
     *
     * 资料库与「我的歌单」页据此分「我创建的」「平台导入的」两区展示。
     * 默认 manual：老数据由 MIGRATION_17_18 按命名前缀回填，新数据由 createPlaylist 显式传入。
     */
    val source: String = SOURCE_MANUAL
) {
    companion object {
        const val SOURCE_MANUAL = "manual"
        const val SOURCE_IMPORT = "import"
        const val SOURCE_DAILY = "daily"
    }
}