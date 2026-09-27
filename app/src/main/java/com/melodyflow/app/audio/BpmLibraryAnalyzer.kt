package com.melodyflow.app.audio

import android.content.Context
import android.util.Log
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.db.MusicDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * FEAT-B 本地库 BPM 批量分析器。
 *
 * ponytail(2026-08-29)：本地扫描完成后对 `bpm = 0`（未分析）的曲目逐首
 * 解码前 60 秒 → [BpmAnalyzer] 检测 → 写回 `local_songs.bpm`。
 * 解码失败标 `bpm = -1` 防止每轮扫描反复重试死循环；单首异常不影响整批。
 * 走 [MelodyFlowApp.appCoroutineScope]（受管 scope，无自建泄漏），
 * 全程 Dispatchers.IO，不持主线程。PRD：deliverables/prd/FEAT-B-BPM-Engine.md。
 *
 * 消费方：跑步/专注/助眠模式选曲（±5 BPM 匹配）、歌曲详情 BPM 标签、
 * FEAT-H 自动分类的节奏带。天花板：串行分析（省电优先于速度）。
 */
object BpmLibraryAnalyzer {

    private const val TAG = "BpmLibraryAnalyzer"

    /** 单次触发最多分析首数——避免扫描后长时间占用解码器/耗电，剩余下轮触发续跑 */
    private const val MAX_PER_RUN = 20

    /** 单曲解码时长上限（秒）：BPM 检测 30s 已够，取 60s 冗余 */
    private const val DECODE_SECONDS = 60f

    @Volatile
    var running = false
        private set

    /**
     * 分析所有待处理曲目。
     * @return 本次成功写入 BPM 的首数
     */
    suspend fun analyzePending(context: Context, onProgress: ((Int, Int) -> Unit)? = null): Int =
        withContext(Dispatchers.IO) {
            if (running) return@withContext 0
            running = true
            var ok = 0
            try {
                val dao = MusicDatabase.getInstance(context).localSongDao()
                val pending = dao.getPendingBpm().take(MAX_PER_RUN)
                for ((idx, song) in pending.withIndex()) {
                    onProgress?.invoke(idx + 1, pending.size)
                    try {
                        val pcm = PcmExtractor.extract(context, song.filePath, DECODE_SECONDS)
                        val bpm = BpmAnalyzer.detectBpm(pcm.samples, pcm.sampleRate)
                        // bpm=0（信号无效）也标 -1，避免无效曲目每轮重试
                        dao.updateBpm(song.dbId, if (bpm > 0) bpm else -1)
                        if (bpm > 0) {
                            ok++
                            Log.i(TAG, "BPM ${song.title} → $bpm")
                        } else {
                            Log.w(TAG, "BPM ${song.title} 检测无效，标记跳过")
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "BPM ${song.title} 解码失败: ${e.message}，标记跳过")
                        runCatching { dao.updateBpm(song.dbId, -1) }
                    }
                }
            } finally {
                running = false
            }
            ok
        }
}
