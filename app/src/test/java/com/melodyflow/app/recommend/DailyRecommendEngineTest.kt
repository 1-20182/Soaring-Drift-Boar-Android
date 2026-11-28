package com.melodyflow.app.recommend

import com.melodyflow.app.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyRecommendEngineTest {

    // 注意：Song.album 无默认值（见 model/Song.kt 真实签名），测试构造必须显式传
    private fun song(id: String, artist: String, album: String = "专辑-$artist") =
        Song(id = id, name = "歌$id", artist = artist, album = album, pic = "",
            url = "", source = "netease")

    private fun profile(
        artists: List<Pair<String, Double>> = emptyList(),
        favoriteArtists: Set<String> = emptySet(),
        favoriteSongs: List<Song> = emptyList(),
        playedIds: Set<String> = emptySet(),
    ) = TasteProfile(
        artists = artists.map { TasteArtist(it.first, it.second) },
        favoriteArtists = favoriteArtists,
        favoriteSongs = favoriteSongs,
        playedIds = playedIds,
        signature = "test",
    )

    @Test
    fun `excludes_played_ids_and_duplicate_ids`() {
        val candidates = listOf(song("a1", "甲"), song("a2", "甲"), song("a1", "甲"), song("a3", "甲"))
        val out = DailyRecommendEngine.rank(
            candidates, profile(listOf("甲" to 1.0)), excludedIds = setOf("a1"), limit = 10
        )
        assertEquals(listOf("a2", "a3"), out.map { it.id })
    }

    @Test
    fun `higher_affinity_artist_ranks_first`() {
        val candidates = listOf(song("b1", "乙"), song("a1", "甲"))
        val out = DailyRecommendEngine.rank(candidates, profile(listOf("甲" to 1.0, "乙" to 0.5)), limit = 10)
        assertEquals(listOf("a1", "b1"), out.map { it.id })
    }

    @Test
    fun `rotates_between_artists_instead_of_flooding_one`() {
        val candidates = (1..2).map { song("a$it", "甲") } +
            (1..2).map { song("b$it", "乙") } +
            (1..2).map { song("c$it", "丙") }
        val out = DailyRecommendEngine.rank(
            candidates,
            profile(listOf("甲" to 1.0, "乙" to 0.5, "丙" to 0.2)),
            limit = 6,
            perArtistQuota = 2,
        )
        assertEquals(listOf("a1", "b1", "c1", "a2", "b2", "c2"), out.map { it.id })
    }

    @Test
    fun `per_album_quota_limits_same_album`() {
        val candidates = (1..3).map { song("x$it", "甲", "专辑X") } +
            (1..3).map { song("y$it", "甲", "专辑Y") }
        val out = DailyRecommendEngine.rank(
            candidates, profile(listOf("甲" to 1.0)), limit = 4, perAlbumQuota = 2
        )
        assertEquals(2, out.count { it.album == "专辑X" })
        assertEquals(2, out.count { it.album == "专辑Y" })
    }

    @Test
    fun `quota_relaxes_when_candidates_are_scarce`() {
        val candidates = (1..10).map { song("id$it", "甲") }
        val out = DailyRecommendEngine.rank(
            candidates, profile(listOf("甲" to 1.0)), limit = 5, perArtistQuota = 2
        )
        assertEquals(5, out.size)
    }

    @Test
    fun `favorite_artist_outweighs_server_order`() {
        val candidates = listOf(song("s1", "甲"), song("s2", "乙"))
        val out = DailyRecommendEngine.rank(
            candidates, profile(favoriteArtists = setOf("乙")), limit = 10
        )
        assertEquals(listOf("s2", "s1"), out.map { it.id })
    }

    @Test
    fun `favorite_album_outweighs_server_order`() {
        val candidates = listOf(song("s1", "乙", "普通专"), song("s2", "丙", "神专"))
        val out = DailyRecommendEngine.rank(
            candidates, profile(favoriteSongs = listOf(song("f1", "丁", "神专"))), limit = 10
        )
        assertEquals(listOf("s2", "s1"), out.map { it.id })
    }

    @Test
    fun `cold_start_keeps_server_order`() {
        val candidates = (1..5).map { song("f$it", "热门") }
        val out = DailyRecommendEngine.rank(candidates, TasteProfile.EMPTY, limit = 3)
        assertEquals(listOf("f1", "f2", "f3"), out.map { it.id })
    }

    @Test
    fun `never_exceeds_limit`() {
        val candidates = (1..50).map { song("id$it", "甲") }
        val out = DailyRecommendEngine.rank(candidates, profile(listOf("甲" to 1.0)), limit = 20)
        assertTrue(out.size <= 20)
        assertEquals(out.size, out.map { it.id }.distinct().size)
    }

    @Test
    fun `empty_candidates_returns_empty`() {
        assertTrue(DailyRecommendEngine.rank(emptyList(), TasteProfile.EMPTY).isEmpty())
    }

    // ============================================================
    // 2026-10-29「今日推荐按日期轮换」
    //
    // 原实现纯确定性：同样的池子 + 同样的画像 → 每天都排出同一张表，
    // 于是零点后虽然缓存键变了、也重算了一遍，用户看到的歌却一模一样。
    // 现在用 daySeed（yyyyMMdd）驱动稳定抖动：同一天恒定，换一天换一批。
    // ============================================================

    @Test
    fun `same_day_seed_is_deterministic`() {
        val candidates = (1..12).map { song("d$it", "歌手$it") }
        val a = DailyRecommendEngine.rank(candidates, TasteProfile.EMPTY, limit = 8, daySeed = 20261029L)
        val b = DailyRecommendEngine.rank(candidates, TasteProfile.EMPTY, limit = 8, daySeed = 20261029L)
        assertEquals(a.map { it.id }, b.map { it.id })
    }

    @Test
    fun `different_day_seed_rotates_selection`() {
        // 画像为空、12 个不同歌手：分数只由服务端顺序（0.02 权重）+ 当日抖动决定，
        // 所以换一天应当明显换排序，而不是原地不动。
        val candidates = (1..12).map { song("d$it", "歌手$it") }
        val day1 = DailyRecommendEngine.rank(candidates, TasteProfile.EMPTY, limit = 12, daySeed = 20261029L)
        val day2 = DailyRecommendEngine.rank(candidates, TasteProfile.EMPTY, limit = 12, daySeed = 20261030L)
        assertTrue(
            "换一天后排序应当变化，实际两天完全相同",
            day1.map { it.id } != day2.map { it.id },
        )
    }

    @Test
    fun `day_seed_still_respects_taste`() {
        // 抖动权重（0.05）必须小于歌手亲和度的量级：明确偏爱的歌手不能被轮换挤下去
        val candidates = listOf(song("liked", "甲"), song("other", "乙"), song("other2", "丙"))
        val out = DailyRecommendEngine.rank(
            candidates,
            profile(listOf("甲" to 1.0, "乙" to 0.3, "丙" to 0.2)),
            limit = 3,
            daySeed = 20261029L,
        )
        assertEquals("liked", out.first().id)
    }

    @Test
    fun `zero_day_seed_keeps_legacy_behavior`() {
        val candidates = (1..5).map { song("f$it", "热门") }
        val out = DailyRecommendEngine.rank(candidates, TasteProfile.EMPTY, limit = 3, daySeed = 0L)
        assertEquals(listOf("f1", "f2", "f3"), out.map { it.id })
    }

    // ============================================================
    // 2026-11-28「推的歌不对口味 / 重复太多」
    //
    // 真机取证（`design/RECOMMEND-DIAGNOSIS.md`）：
    // ① 画像里 `派伟俊`、`派伟俊/mac ova seas` 是两条独立歌手 → 同一个人被拆散、
    //    歌手配额也失效（30 首里 7 首都算不同歌手）；
    // ② 30 首里有 6 首是《左转灯》的不同变体（Sped Up / Cover / Type Beat / Mushup）。
    // 下面两组用例把这两条钉死。
    // ============================================================

    @Test
    fun `composite_artist_song_counts_for_every_part`() {
        // 收藏过「派伟俊」（纯名）→ 合作曲「派伟俊/mac ova seas」也应当算命中
        val candidates = listOf(
            song("collab", "派伟俊/mac ova seas"),
            song("other", "无关歌手"),
        )
        val out = DailyRecommendEngine.rank(
            candidates,
            profile(artists = listOf("派伟俊" to 1.0)),
            limit = 2,
        )
        assertEquals("collab", out.first().id)
    }

    @Test
    fun `composite_artist_songs_share_one_quota`() {
        // 同一个人（无论写成 派伟俊 / 派伟俊/mac ova seas / 派伟俊,MAC OVA SEAS）共用一个配额
        val candidates = listOf(
            song("s1", "派伟俊"),
            song("s2", "派伟俊/mac ova seas"),
            song("s3", "派伟俊,mac ova seas"),
            song("s4", "其他人"),
        )
        // limit=2 才能看出配额是否生效：候选足够时配额会被遵守，
        // 凑不满时（见 quota_relaxes_when_candidates_are_scarce）按设计会放宽。
        val out = DailyRecommendEngine.rank(
            candidates,
            profile(artists = listOf("派伟俊" to 1.0)),
            limit = 2,
            perArtistQuota = 1,
        )
        assertEquals(1, out.count { it.artist.startsWith("派伟俊") })
    }

    @Test
    fun `same_song_variants_appear_only_once`() {
        val candidates = listOf(
            song("v1", "派伟俊", "专辑A").copy(name = "左转灯 (1000 Times+1) (Sped Up)"),
            song("v2", "离花诗", "专辑B").copy(name = "左转灯 (Cover 派伟俊 & mac ova seas)"),
            song("v3", "鸽子", "专辑C").copy(name = "左转灯 (Cover 派伟俊 & mac ova seas)"),
            song("v4", "派伟俊", "专辑D").copy(name = "左转灯"),
        )
        val out = DailyRecommendEngine.rank(
            candidates,
            profile(artists = listOf("派伟俊" to 1.0)),
            limit = 10,
        )
        assertEquals(1, out.size)
        assertEquals("v4", out.first().id)
    }

    @Test
    fun `title_quota_does_not_block_different_songs`() {
        val candidates = listOf(
            song("a", "甲").copy(name = "晴天"),
            song("b", "甲").copy(name = "七里香"),
            song("c", "甲").copy(name = "稻香"),
        )
        val out = DailyRecommendEngine.rank(candidates, profile(artists = listOf("甲" to 1.0)), limit = 3)
        assertEquals(listOf("a", "b", "c"), out.map { it.id })
    }

    @Test
    fun `title_quota_survives_relaxed_phase`() {
        // 候选稀缺时歌手/专辑配额会放宽，但「同曲只留一首」不放松
        val candidates = listOf(
            song("v1", "甲").copy(name = "歌 (Sped Up)"),
            song("v2", "甲").copy(name = "歌"),
            song("v3", "甲").copy(name = "别的歌"),
        )
        val out = DailyRecommendEngine.rank(
            candidates, profile(artists = listOf("甲" to 1.0)), limit = 5, perArtistQuota = 1,
        )
        assertEquals(listOf("v2", "v3").size, out.size)
        // `live` / `acoustic` 这类正式发行版本不在降权名单里（只有搬运/加速/翻唱才算），
        // 这里用 Sped Up 验「同曲只留正式那一版」。
        assertTrue("实际排出：" + out.map { it.name }, out.none { it.name.contains("(Sped Up)") })
    }

    // ---------------- 推荐理由（前端一行小字） ----------------

    @Test
    fun `reason_prefers_favorite_artist`() {
        val out = DailyRecommendEngine.rankWithReasons(
            listOf(song("a", "甲")),
            profile(
                artists = listOf("甲" to 1.0),
                favoriteArtists = setOf("甲"),
            ),
            limit = 1,
        )
        assertEquals(RecommendReason.KEY_FAVORITE_ARTIST, out.first().reason.key)
        assertTrue(out.first().reason.label.contains("甲"))
    }

    @Test
    fun `reason_uses_artist_affinity_when_not_favorited`() {
        val out = DailyRecommendEngine.rankWithReasons(
            listOf(song("a", "甲")),
            profile(artists = listOf("甲" to 1.0)),
            limit = 1,
        )
        assertEquals(RecommendReason.KEY_ARTIST, out.first().reason.key)
    }

    @Test
    fun `reason_falls_back_to_tag_then_pick`() {
        val tagged = DailyRecommendEngine.rankWithReasons(
            listOf(song("a", "陌生人").copy(name = "雨夜 纯音乐")),
            TasteProfile(
                artists = emptyList(),
                favoriteArtists = emptySet(),
                favoriteSongs = emptyList(),
                playedIds = emptySet(),
                tags = listOf(TasteTag("纯音乐", 1.0)),
                signature = "t",
            ),
            limit = 1,
        )
        assertEquals(RecommendReason.KEY_TAG, tagged.first().reason.key)

        val nothing = DailyRecommendEngine.rankWithReasons(
            listOf(song("b", "陌生人").copy(name = "随便一首")),
            TasteProfile.EMPTY,
            limit = 1,
        )
        assertEquals(RecommendReason.KEY_PICK, nothing.first().reason.key)
    }

    @Test
    fun `rank_and_rank_with_reasons_agree_on_order`() {
        val candidates = (1..8).map { song("o$it", "歌手$it") }
        val p = profile(artists = listOf("歌手3" to 1.0))
        val plain = DailyRecommendEngine.rank(candidates, p, limit = 5, daySeed = 20261128L)
        val ranked = DailyRecommendEngine.rankWithReasons(candidates, p, limit = 5, daySeed = 20261128L)
        assertEquals(plain.map { it.id }, ranked.map { it.song.id })
    }

    @Test
    fun `reason_uses_matched_part_of_composite_artist`() {
        val out = DailyRecommendEngine.rankWithReasons(
            listOf(song("a", "娄峻硕/派伟俊")),
            profile(artists = listOf("派伟俊" to 0.52)),
            limit = 1,
        )
        assertEquals("实际理由=" + out.first().reason, RecommendReason.KEY_ARTIST, out.first().reason.key)
        assertTrue(out.first().reason.label.contains("派伟俊"))
    }

    @Test
    fun `relaxed_phase_keeps_artist_spread`() {
        // 真机回归：单个亲和度 1.0 的歌手曾有 11/30 首（阶段二"按分数补齐"直接让它通吃）。
        // 现在阶段二改为逐级放宽 + 仍按歌手轮转，配额内的分布必须保持住。
        val candidates = (1..20).map { song("a$it", "甲") } +
            (1..8).map { song("b$it", "乙") } +
            (1..8).map { song("c$it", "丙") }
        val out = DailyRecommendEngine.rank(
            candidates,
            profile(artists = listOf("甲" to 1.0, "乙" to 0.4, "丙" to 0.3)),
            limit = 12,
            perArtistQuota = 2,
        )
        assertEquals(12, out.size)
        assertTrue("单个歌手占了 " + out.count { it.artist == "甲" }, out.count { it.artist == "甲" } <= 4)
        assertTrue(out.any { it.artist == "乙" })
        assertTrue(out.any { it.artist == "丙" })
    }

    @Test
    fun `collaborator_flooding_is_capped`() {
        // 真机：按「主歌手」数只有 3 首是派伟俊，但 30 首里 8 首都有 mac ova seas（26%）——
        // 用户看到的就是「怎么又是他」。现在按拆分后的每个合作者计，单人上限 20%。
        val candidates = (1..12).map { song("m$it", "派伟俊/mac ova seas") } +
            (1..12).map { song("o$it", "别的歌手$it") }
        val out = DailyRecommendEngine.rank(
            candidates,
            profile(artists = listOf("派伟俊" to 1.0)),
            limit = 10,
            perArtistQuota = 4,
        )
        val share = out.count { RecommendKeys.artistParts(it.artist).contains("mac ova seas") }
        assertTrue("合作者占了 " + share, share <= 4)
        assertEquals(10, out.size)
    }

    @Test
    fun `person_cap_is_three_out_of_thirty`() {
        // 用户口径：同一歌手不超过 10~20%。30 首 → 最多 3 首（10%），按**每一位合作者**计。
        // 前提：池子里有足够多的人（这里 10 位 × 5 首），否则数学上不可能（5 人 × 3 = 15 < 30）。
        val candidates = (1..10).flatMap { p -> (1..5).map { song("p${p}_$it", "歌手$p") } }
        val out = DailyRecommendEngine.rank(candidates, TasteProfile.EMPTY, limit = 30)
        val maxShare = out
            .flatMap { RecommendKeys.artistParts(it.artist) }
            .groupingBy { it }.eachCount().values.max()
        assertEquals(30, out.size)
        assertTrue("单个人占了 $maxShare 首", maxShare <= 3)
    }

    @Test
    fun `reason_says_known_for_low_affinity_artist`() {
        // 画像里排得靠后（亲和度 < 0.3）的歌手：写「你听过 X」而不是含糊的「为你挑选」
        val out = DailyRecommendEngine.rankWithReasons(
            listOf(song("a", "无实物艺术团")),
            profile(artists = listOf("无实物艺术团" to 0.28)),
            limit = 1,
        )
        assertEquals(RecommendReason.KEY_KNOWN, out.first().reason.key)
        assertTrue(out.first().reason.label.contains("无实物艺术团"))
    }

    @Test
    fun `collaborator_cluster_is_capped`() {
        // 单人各 ≤3 仍可能「同一伙人」占 6 首；按合作网络聚类后，同一族在 30 首里最多 4 首（15%）
        // 池子要足够大（40 首独唱 + 一堆同伙歌），否则 30 首根本填不满
        val clique = (1..20).map { song("c$it", "甲&乙") }
        val solo = (1..40).map { song("s$it", "独唱$it") }
        val out = DailyRecommendEngine.rank(
            (clique + solo).shuffled(java.util.Random(7)),
            TasteProfile.EMPTY,
            limit = 30,
        )
        val clusterOf = RecommendKeys.clustersOf(clique + solo)
        val maxCluster = out
            .flatMap { RecommendKeys.clustersOfSong(it, clusterOf) }
            .groupingBy { it }.eachCount().values.max()
        assertEquals(30, out.size)
        assertTrue("同一伙人占了 $maxCluster 首", maxCluster <= 4)
    }
}
