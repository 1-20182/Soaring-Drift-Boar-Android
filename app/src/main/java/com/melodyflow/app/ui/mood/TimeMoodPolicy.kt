package com.melodyflow.app.ui.mood

import java.time.LocalTime

/**
 * 按时段心情推荐策略。
 *
 * 依据当前小时返回搜索关键词（[currentKeyword]），由首页调用
 * [com.melodyflow.app.data.MusicRepository.search] 搜出歌曲并组成推荐小卡。
 * 同时提供问候语、电台标题等文案，统一首页"此刻心情"区块的时段表达。
 */
object TimeMoodPolicy {

    /** 当前时段对应的搜索关键词。 */
    fun currentKeyword(): String = keyword(LocalTime.now().hour)

    /** 按小时返回搜索关键词：清晨轻音乐 / 午后放松 / 夜晚治愈。 */
    fun keyword(hour: Int): String = when (hour) {
        in 5..10 -> "清晨 轻音乐"
        in 11..17 -> "午后 放松"
        else -> "夜晚 治愈"
    }

    /** 按时段返回问候语。 */
    fun greeting(hour: Int): String = when (hour) {
        in 5..10 -> "早上好"
        in 11..17 -> "下午好"
        else -> "晚上好"
    }

    /** 按时段返回电台标题。 */
    fun radioTitle(hour: Int): String = when (hour) {
        in 5..10 -> "晨光漫游"
        in 11..17 -> "午后散步"
        else -> "夜色慢听"
    }
}
