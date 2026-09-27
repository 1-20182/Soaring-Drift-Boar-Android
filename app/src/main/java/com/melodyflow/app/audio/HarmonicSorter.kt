package com.melodyflow.app.audio

/**
 * FEAT-E 谐波混音 · Camelot 调性兼容与队列排序（纯 Kotlin，零依赖可单测）。
 *
 * ponytail(2026-08-29 提前部署)：PRD 见 deliverables/prd/FEAT-E-Harmonic-Mixing.md。
 * Key 值来源：musicKey 列（Camelot 记号如 "8A"；KeyDetector 后续接入，本类只做排序消费）。
 *
 * 兼容规则（DJ Camelot 轮盘）：
 * - 同码（8A↔8A）无缝；
 * - 同字母 ±1 数字（8A↔7A / 9A）能量渐变，数字对应五度圈；
 * - 同数字换字母（8A↔8B）相对大小调。
 *
 * 排序策略：从列表首曲出发的最近邻贪心——每步在「兼容」候选里挑 BPM 最接近的，
 * 全不兼容时退化为挑 BPM 最接近的（保证列表完整可播，兼容度靠色标提示）。
 */
object HarmonicSorter {

    data class Track(
        val id: String,
        val bpm: Int,
        /** Camelot 记号，如 "8A"；null = 未分析 */
        val key: String?
    )

    /** 兼容色标：GREEN=无缝（同码/±1 同字母），YELLOW=相对大小调，RED=不兼容 */
    enum class Compat { GREEN, YELLOW, RED }

    fun compat(a: String?, b: String?): Compat {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return Compat.RED
        if (a.equals(b, ignoreCase = true)) return Compat.GREEN
        val ma = REGEX.matchEntire(a.trim().uppercase()) ?: return Compat.RED
        val mb = REGEX.matchEntire(b.trim().uppercase()) ?: return Compat.RED
        val (na, la) = ma.destructured
        val (nb, lb) = mb.destructured
        val da = na.toIntOrNull() ?: return Compat.RED
        val db = nb.toIntOrNull() ?: return Compat.RED
        if (da == db && la == lb) return Compat.GREEN
        if (da == db) return Compat.YELLOW          // 同数字换字母：相对大小调
        val diff = kotlin.math.abs(da - db)
        if (la == lb && (diff == 1 || diff == 11)) return Compat.GREEN  // ±1 五度（1-12 轮盘回绕）
        return Compat.RED
    }

    /** 列表 {id,bpm,key} → 谐波排序后的 id 顺序。 */
    fun sortOrder(tracks: List<Track>): List<String> {
        if (tracks.size <= 2) return tracks.map { it.id }
        val pool = tracks.toMutableList()
        val ordered = ArrayList<Track>(tracks.size)
        ordered.add(pool.removeFirst())
        while (pool.isNotEmpty()) {
            val cur = ordered.last()
            var bestIdx = 0
            var bestScore = Double.MAX_VALUE
            for ((i, cand) in pool.withIndex()) {
                val bpmDist = kotlin.math.abs(cand.bpm - cur.bpm).toDouble()
                // 兼容优先：GREEN 0 权重段 / YELLOW +60（相当于 60 BPM 的距离代价）/ RED +240
                val penalty = when (compat(cur.key, cand.key)) {
                    Compat.GREEN -> 0.0
                    Compat.YELLOW -> 60.0
                    Compat.RED -> 240.0
                }
                val score = bpmDist + penalty
                if (score < bestScore) { bestScore = score; bestIdx = i }
            }
            ordered.add(pool.removeAt(bestIdx))
        }
        return ordered.map { it.id }
    }

    private val REGEX = Regex("(\\d{1,2})([AB])")
}
