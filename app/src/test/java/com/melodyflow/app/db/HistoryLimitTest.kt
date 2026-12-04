package com.melodyflow.app.db

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 播放历史（最近播放）保留上限的回归守卫（2026-11-01 用户指定）。
 *
 * 用户原话：「播放历史……多一点，要支持 1000 条播放历史，最近播放要做成 1000 条的」。
 *
 * 这个数字同时出现在两处 SQL 里（`HistoryDao.getAll()` 的 LIMIT 与 `trimOldRecords()` 的保留数），
 * 现在两者都引用 [HISTORY_LIMIT] 常量；这里再把常量本身钉死，避免有人「顺手」把它改小
 * —— 改小了用户会看到历史莫名少掉一大截，而且没有任何报错。
 */
class HistoryLimitTest {

    @Test
    fun historyLimitIsOneThousand() {
        assertEquals("播放历史（最近播放）保留上限必须是 1000（用户指定）", 1000, HISTORY_LIMIT)
    }
}
