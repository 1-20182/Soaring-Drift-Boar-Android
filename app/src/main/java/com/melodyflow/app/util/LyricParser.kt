package com.melodyflow.app.util

import com.melodyflow.app.model.LyricLine

/**
 * Shared LRC lyrics parser utility.
 * Used by PlayerActivity (landscape lyrics) and any other component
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
     * ponytail: C1/F1 — 解析原文 LRC，并按时间戳把翻译行、罗马音行分别对齐到对应原文字。
     * 翻译文本来自网易云 tlyric，罗马音来自网易云 romalrc，均为 [mm:ss.xx] 格式。
     * 时间戳归一化到毫秒后精确匹配；匹配不上的行被忽略，原文字照常显示。
     */
    fun parse(lrcText: String, translationText: String? = null, romanizationText: String? = null): List<LyricLine> {
        val base = parse(lrcText)
        if (translationText.isNullOrBlank() && romanizationText.isNullOrBlank()) return base
        val translationMap = if (translationText.isNullOrBlank()) emptyMap() else parse(translationText).associateBy { it.time }
        val romanizationMap = if (romanizationText.isNullOrBlank()) emptyMap() else parse(romanizationText).associateBy { it.time }
        if (translationMap.isEmpty() && romanizationMap.isEmpty()) return base
        return base.map { line ->
            val tr = translationMap[line.time]?.text
            val rom = romanizationMap[line.time]?.text
            line.copy(translation = tr, romanization = rom)
        }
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

    // ============================================================
    // G1: 网易云 YRC 词级时间戳激活
    // ============================================================

    // 实测网易云 yrc 真实格式（毫秒级、逗号分隔）：
    //   [12580,3470](12580,250,0)难(12830,300,0)以(13130,370,0)忘(13500,430,0)记…
    //   - 行级：[行开始毫秒,行时长毫秒]
    //   - 词级：(词开始毫秒,词时长毫秒,序号)词文本
    // 词开始毫秒是绝对时间戳（与行开始一致），直接作为 LyricWord.time。
    private val YRC_LINE_REGEX = Regex("^\\[(\\d+),(\\d+)\\](.*)$")
    private val YRC_WORD_REGEX = Regex("\\((\\d+),(\\d+),\\d+\\)([^(]*)")

    /**
     * G1: 把网易云 YRC 词级时间戳挂到已解析的 LRC 行上。
     *
     * YRC 行开始毫秒与 LRC 行时间戳（[mm:ss.xx] 换算）精确对应，行内是
     * (词开始ms,词时长ms,0)词 的逐字序列。按行开始毫秒精确匹配；
     * 仅当某行确有 ≥2 个词级标签时才挂 words（单词行无逐字意义，
     * 保持 words=null 走行级线性填充）。匹配不上的行原样保留。
     * 不可变返回（新 List），不修改入参。
     */
    fun attachWords(lyrics: List<LyricLine>, yrcText: String?): List<LyricLine> {
        if (lyrics.isEmpty() || yrcText.isNullOrBlank()) return lyrics
        val wordsByLine = mutableMapOf<Long, List<LyricLine.LyricWord>>()
        yrcText.lines().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            val lineMatch = YRC_LINE_REGEX.find(line) ?: return@forEach
            val lineStartMs = lineMatch.groupValues[1].toLongOrNull() ?: return@forEach
            val words = YRC_WORD_REGEX.findAll(line).mapNotNull { m ->
                val t = m.groupValues[1].toLongOrNull() ?: return@mapNotNull null
                val text = m.groupValues[3].trim()
                if (text.isEmpty()) null else LyricLine.LyricWord(t, text)
            }.toList()
            // 仅 ≥2 词才具有逐字渲染价值
            if (words.size >= 2) wordsByLine[lineStartMs] = words
        }
        if (wordsByLine.isEmpty()) return lyrics
        return lyrics.map { line ->
            val words = wordsByLine[line.time] ?: return@map line
            line.copy(words = words)
        }
    }
}
