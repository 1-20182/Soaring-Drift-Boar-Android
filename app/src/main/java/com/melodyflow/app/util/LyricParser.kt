package com.melodyflow.app.util

import com.melodyflow.app.model.LyricLine

/**
 * Shared LRC lyrics parser utility.
 * Used by PlayerLyricsFragment, PlayerActivity (landscape lyrics), and any other component
 * that needs to parse LRC format lyrics.
 *
 * V3: 支持增强型词级 LRC（[mm:ss.xx]<mm:ss.xx>词 <mm:ss.xx>词）。
 * 无词级标签时 words=null，向后兼容现有逐行源。
 */
object LyricParser {

    private val LRC_REGEX = Regex("\\[(\\d{2}):(\\d{2})\\.(\\d{2,3})\\](.*)")
    // ponytail: 增强型词级标签 <mm:ss.xx> 后跟非<的词文本
    private val WORD_REGEX = Regex("<(\\d{2}):(\\d{2})\\.(\\d{2,3})>([^<]*)")

    /**
     * Parse LRC format text into a sorted list of LyricLine.
     * Handles standard [mm:ss.xx] and [mm:ss.xxx] formats with millisecond precision.
     * V3: 同时解析增强型 <mm:ss.xx>词 词级标签，填入 [LyricLine.words]。
     * Returns time-sorted list; invalid lines are skipped and logged.
     */
    fun parse(lrcText: String): List<LyricLine> {
        var parsedCount = 0
        var skippedCount = 0
        val lines = mutableListOf<LyricLine>()
        lrcText.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach
            LRC_REGEX.find(trimmed)?.let { match ->
                val minutes = match.groupValues[1].toLongOrNull()
                val seconds = match.groupValues[2].toLongOrNull()
                // Normalize millisecond string to 3 digits (e.g., "12" -> "120", "1" -> "100")
                val millisStr = match.groupValues[3].padEnd(3, '0').take(3)
                val millis = millisStr.toLongOrNull()
                val rawText = match.groupValues[4].trim()
                if (minutes != null && seconds != null && millis != null && rawText.isNotEmpty()) {
                    val totalMillis = minutes * 60000 + seconds * 1000 + millis
                    // V3: 尝试解析词级标签
                    val words = parseWords(rawText)
                    // 纯文本（去掉 <mm:ss.xx> 标签后的可读文本）
                    val displayText = if (words != null) {
                        words.joinToString("") { it.text }
                    } else {
                        rawText
                    }
                    lines.add(LyricLine(totalMillis, displayText, words))
                    parsedCount++
                } else {
                    skippedCount++
                }
            } ?: run {
                // Line does not match LRC format; skip it silently
                skippedCount++
            }
        }
        Logger.d("LyricParser", "Parsed $parsedCount lines, skipped $skippedCount lines from ${lrcText.length} chars")
        if (lines.isEmpty()) {
            Logger.w("LyricParser", "No valid lyrics lines found in input")
        }
        return lines.sortedBy { it.time }
    }

    /**
     * ponytail: 解析增强型词级标签 <mm:ss.xx>词。
     * 返回 null 表示无词级标签（行级 LRC），由调用方走行级线性填充兜底。
     */
    private fun parseWords(rawText: String): List<LyricLine.LyricWord>? {
        val matches = WORD_REGEX.findAll(rawText).toList()
        if (matches.isEmpty()) return null
        return matches.mapNotNull { m ->
            val minutes = m.groupValues[1].toLongOrNull() ?: return@mapNotNull null
            val seconds = m.groupValues[2].toLongOrNull() ?: return@mapNotNull null
            val millisStr = m.groupValues[3].padEnd(3, '0').take(3)
            val millis = millisStr.toLongOrNull() ?: return@mapNotNull null
            val wordText = m.groupValues[4].trim()
            if (wordText.isEmpty()) return@mapNotNull null
            val totalMillis = minutes * 60000 + seconds * 1000 + millis
            LyricLine.LyricWord(totalMillis, wordText)
        }.takeIf { it.isNotEmpty() }
    }
}
