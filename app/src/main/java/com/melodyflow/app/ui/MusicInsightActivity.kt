package com.melodyflow.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.melodyflow.app.audio.MusicVisualizerEngine
import com.melodyflow.app.glass.GlassActivityRoot
import com.melodyflow.app.glass.GlassCard
import com.melodyflow.app.glass.GlassTokens
import com.melodyflow.app.glass.PageScaffold
import com.melodyflow.app.model.Song
import com.melodyflow.app.musicintelligence.MusicIntelligenceEngine
import com.melodyflow.app.musicintelligence.MusicMood
import com.melodyflow.app.musicintelligence.SongDNA

/**
 * Music Insight（计划书 §9 Understand Music）—— 让用户"理解"当前这首歌。
 *
 * 数据全部来自 [MusicIntelligenceEngine.feature]（全 UI 唯一入口，禁止直接读 FFT），
 * 实时展示 BPM / 能量 / 情绪 / 频率分布，并沉淀 Song DNA 画像。
 * 页面无播放链路依赖：只读引擎流，断播自动回落占位（'—'）。
 *
 * ## 设计语言（2026-09-24 收口）
 * 本页此前自绘一套紫白渐变背景 + 8 类硬编码色，是老 UI 层"最不像同一个 App"的地方
 * （占老层字面量违规约 84%）。现改为站在 [GlassActivityRoot] 上、文案与间距一律走
 * [GlassTokens]：顶栏交给 [PageScaffold]（与全部二级页同源），卡片由白片换成真玻璃卡。
 */
class MusicInsightActivity : ComponentActivity() {

    private var song: Song? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        song = intent.getParcelableExtra("song")

        setContent {
            val feature by MusicIntelligenceEngine.feature.collectAsState()
            GlassActivityRoot {
                InsightScreen(
                    song = song,
                    energy = feature.energy,
                    bass = feature.bass,
                    mid = feature.mid,
                    treble = feature.treble,
                    bpm = feature.bpm,
                    mood = feature.mood,
                    dna = feature.dna,
                    onBack = { finish() },
                    // 注意：本 lambda 的 receiver 是 GlassActivityRoot 的 BoxScope，
                    // 故必须显式写 this@MusicInsightActivity 才能拿到 Context。
                    onOpenDetail = { song?.let { s ->
                        startActivity(
                            Intent(this@MusicInsightActivity, SongDetailActivity::class.java)
                                .putExtra("song", s)
                        )
                    } },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // 持有分析引擎（引用计数），让本页在前台时实时更新能量/频谱/DNA
        MusicVisualizerEngine.acquire()
        MusicIntelligenceEngine.onVisibilityChanged(screenOn = true, foreground = true)
    }

    override fun onStop() {
        // 归还引擎：最后一个持有者退出时自动停机，守住后台零 FFT 红线
        MusicVisualizerEngine.release()
        MusicIntelligenceEngine.onVisibilityChanged(screenOn = false, foreground = false)
        super.onStop()
    }
}

// ================= UI =================

/** 卡片之间的统一纵向间距（二级页惯例值，令牌体系未设间距档，沿用 12dp） */
private val CardGap = 12.dp

@Composable
private fun InsightScreen(
    song: Song?,
    energy: Float,
    bass: Float,
    mid: Float,
    treble: Float,
    bpm: Float?,
    mood: MusicMood?,
    dna: SongDNA?,
    onBack: () -> Unit,
    onOpenDetail: () -> Unit,
) {
    PageScaffold(title = "Music Insight", onBack = onBack) {
        NowPlayingCard(song = song, onOpenDetail = onOpenDetail)
        Spacer(Modifier.height(CardGap))

        // BPM / 情绪并排两张读数卡
        Row(horizontalArrangement = Arrangement.spacedBy(CardGap)) {
            MetricCard(
                title = "BPM · 速度",
                big = if (bpm != null) bpm.toInt().toString() else "—",
                unit = if (bpm != null) "BPM" else "",
                sub = bpm?.let { tempoWord(it) } ?: "积累中",
                modifier = Modifier.weight(1f),
            )
            MetricCard(
                title = "情绪 Mood",
                big = moodWord(mood),
                unit = "",
                sub = moodDesc(mood),
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(CardGap))

        EnergyCard(energy = energy)
        Spacer(Modifier.height(CardGap))

        FrequencyCard(bass = bass, mid = mid, treble = treble)
        Spacer(Modifier.height(CardGap))

        DnaCard(dna = dna, energy = energy)
        Spacer(Modifier.height(16.dp))

        Text(
            text = "实时分析中 · 数据基于播放波形（PCM）推算",
            style = GlassTokens.Type.Caption,
            color = GlassTokens.Ink3,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(CardGap))
    }
}

/** 当前歌曲 + 详情入口。原先这段信息挤在自绘顶栏里，现在顶栏统一、歌曲信息回归内容首卡。 */
@Composable
private fun NowPlayingCard(song: Song?, onOpenDetail: () -> Unit) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("正在分析", style = GlassTokens.Type.Label, color = GlassTokens.Brand)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = song?.name ?: "未在播放",
                    style = GlassTokens.Type.Title3,
                    color = GlassTokens.Ink,
                    maxLines = 1,
                )
                val artist = song?.artist
                if (!artist.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = artist,
                        style = GlassTokens.Type.Label,
                        color = GlassTokens.InkSub,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "详情 ›",
                style = GlassTokens.Type.Label,
                color = GlassTokens.Brand,
                modifier = Modifier
                    .background(
                        GlassTokens.BrandSurface,
                        RoundedCornerShape(GlassTokens.Radius.Field),
                    )
                    .tapNoRipple(onOpenDetail)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
    }
}

private fun tempoWord(bpm: Float): String = when {
    bpm < 70 -> "舒缓"
    bpm < 95 -> "中速"
    bpm < 130 -> "律动"
    else -> "激情"
}

private fun moodWord(mood: MusicMood?): String = when (mood) {
    MusicMood.CALM -> "平静"
    MusicMood.HAPPY -> "愉悦"
    MusicMood.SAD -> "忧郁"
    MusicMood.ENERGETIC -> "激昂"
    MusicMood.EPIC -> "宏大"
    MusicMood.RELAXING -> "放松"
    null -> "—"
}

private fun moodDesc(mood: MusicMood?): String = when (mood) {
    MusicMood.CALM -> "轻柔安定"
    MusicMood.HAPPY -> "明快向上"
    MusicMood.SAD -> "内敛低回"
    MusicMood.ENERGETIC -> "跳动饱满"
    MusicMood.EPIC -> "大气铺陈"
    MusicMood.RELAXING -> "松弛舒展"
    null -> "数据积累中"
}

@Composable
private fun MetricCard(title: String, big: String, unit: String, sub: String, modifier: Modifier = Modifier) {
    GlassCard(modifier = modifier) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = GlassTokens.Type.Label, color = GlassTokens.InkSub)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(big, style = GlassTokens.Type.Hero, color = GlassTokens.Ink)
                if (unit.isNotEmpty()) {
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = unit,
                        style = GlassTokens.Type.Title3,
                        color = GlassTokens.Brand,
                        modifier = Modifier.padding(bottom = 5.dp),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(sub, style = GlassTokens.Type.Label, color = GlassTokens.Ink3)
        }
    }
}

@Composable
private fun EnergyCard(energy: Float) {
    val pct = (energy * 100).toInt()
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("能量 Energy · $pct%", style = GlassTokens.Type.Label, color = GlassTokens.InkSub)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(5) { i ->
                    val on = energy >= (i + 1) / 5f
                    Box(
                        Modifier
                            .weight(1f)
                            .height(8.dp)
                            .background(
                                if (on) GlassTokens.Brand else GlassTokens.TrackIdle,
                                RoundedCornerShape(percent = 50),
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun FrequencyCard(bass: Float, mid: Float, treble: Float) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("频率分布 Frequency", style = GlassTokens.Type.Label, color = GlassTokens.InkSub)
            Spacer(Modifier.height(14.dp))
            FreqBar("低频 Bass", bass, GlassTokens.Chart.Series1)
            FreqBar("中频 Mid", mid, GlassTokens.Chart.Series2)
            FreqBar("高频 Treble", treble, GlassTokens.Chart.Series3)
        }
    }
}

@Composable
private fun FreqBar(label: String, v: Float, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = GlassTokens.Type.Label,
            color = GlassTokens.InkSub,
            modifier = Modifier.width(86.dp),
        )
        TrackWithFill(v = v, color = color)
        Spacer(Modifier.width(8.dp))
        Text(
            text = (v * 100).toInt().toString(),
            style = GlassTokens.Type.Label,
            color = GlassTokens.InkSub,
            modifier = Modifier.width(26.dp),
        )
    }
}

/** 细进度条本体（轨道 + 填充），供频率分布与 DNA 复用 */
@Composable
private fun androidx.compose.foundation.layout.RowScope.TrackWithFill(
    v: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .weight(1f)
            .height(10.dp)
            .background(GlassTokens.TrackSubtle, RoundedCornerShape(percent = 50)),
    ) {
        Box(
            Modifier
                .fillMaxWidth(v.coerceIn(0f, 1f))
                .height(10.dp)
                .background(color, RoundedCornerShape(percent = 50)),
        )
    }
}

@Composable
private fun DnaCard(dna: SongDNA?, energy: Float) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("歌曲 DNA · 画像", style = GlassTokens.Type.Label, color = GlassTokens.InkSub)
            Spacer(Modifier.height(14.dp))
            DnaRow("动态 Dynamic", dna?.dynamicRange ?: energy, dna != null)
            DnaRow("光谱 Spectral", dna?.spectralBalance ?: 0f, dna?.spectralBalance != null)
            DnaRow("律动 Rhythm", dna?.rhythm ?: 0f, dna?.rhythm != null)
        }
    }
}

@Composable
private fun DnaRow(label: String, v: Float, ready: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = GlassTokens.Type.Label,
            color = GlassTokens.InkSub,
            modifier = Modifier.width(112.dp),
        )
        if (ready) {
            TrackWithFill(v = v, color = GlassTokens.Brand)
        } else {
            Box(
                Modifier
                    .weight(1f)
                    .height(10.dp)
                    .background(GlassTokens.TrackSubtle, RoundedCornerShape(percent = 50)),
            ) {
                Text(
                    text = "积累歌曲特征中…",
                    style = GlassTokens.Type.Micro,
                    color = GlassTokens.Ink3,
                    modifier = Modifier.padding(start = 10.dp, top = 1.dp),
                )
            }
        }
    }
}

/** 无涟漪点击：克制、跟手，避免安卓默认波光干扰玻璃感（与全站玻璃组件同一原则） */
@Composable
private fun Modifier.tapNoRipple(onClick: () -> Unit): Modifier =
    this.clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClick = onClick,
    )
