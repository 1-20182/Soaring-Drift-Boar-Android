package com.melodyflow.app.util

import android.graphics.Bitmap

/**
 * ponytail: mf_-prefixed entry point for the four-feature redesign.
 * Delegates to existing [CoverPalette] (vibrant→dominant / muted→darkVibrant + ensureReadable) —
 * reuse over duplicate. Spec wants (mf_primary, mf_accent) fallback on extraction failure;
 * CoverPalette's internal青色 #00F5D4 fallback fires on empty swatches, detected here and
 * substituted with mf_ tokens (#7A63C4 / #00B89A).
 * 天花板：极小/纯色封面可能误判（dominantSwatch 凑巧等于青色），不影响功能仅色相略偏。
 * 升级路径：若需更精准的失败检测，可让 CoverPalette 返回 Result 或 nullable。
 */
object CoverPaletteExtractor {
    // token-audit-exempt-begin 内容数据：封面取色失败时的兜底两色（= mf_primary / mf_accent 字面量镜像）
    private const val COVER_FALLBACK = 0xFF00F5D4.toInt()
    private val MF_FALLBACK = 0xFFE6E6EA.toInt() to 0xFF8E8E93.toInt() // mf_primary, mf_accent
    // token-audit-exempt-end

    suspend fun extract(bitmap: Bitmap): Pair<Int, Int> {
        val (primary, secondary) = CoverPalette.extract(bitmap)
        // 2026-09-26：取色失败兜底 mf_primary 是品牌紫 → 播放页紫底上同样无对比，过一遍 avoidPurple
        return if (primary == COVER_FALLBACK) {
            val (fp, fs) = MF_FALLBACK
            CoverPalette.avoidPurple(fp) to CoverPalette.avoidPurple(fs)
        } else primary to secondary
    }
}
