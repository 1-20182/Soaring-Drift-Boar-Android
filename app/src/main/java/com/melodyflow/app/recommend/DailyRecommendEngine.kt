package com.melodyflow.app.recommend

import com.melodyflow.app.db.ArtistPlayCount
import com.melodyflow.app.model.Song

/** 每日推荐——纯选择器，不含任何 IO/网络/时间。 */
object DailyRecommendEngine {

    private const val PER_ARTIST_QUOTA = 3
    private const val DEFAULT_TARGET = 20

    fun pick(
        topArtists: List<ArtistPlayCount>,
        fetchedByArtist: Map<String, List<Song>>,
        excludedIds: Set<String>,
        fallbackPool: List<Song>,
        target: Int = DEFAULT_TARGET,
    ): List<Song> {
        val seen = HashSet<String>()
        val excluded = HashSet<String>(excludedIds)
        val result = ArrayList<Song>(target)

        for (artist in topArtists) {
            if (result.size >= target) break
            var quota = PER_ARTIST_QUOTA
            for (song in fetchedByArtist[artist.artist].orEmpty()) {
                if (result.size >= target || quota <= 0) break
                if (song.id in excluded || song.id in seen) continue
                seen.add(song.id)
                result.add(song)
                quota--
            }
        }

        for (song in fallbackPool) {
            if (result.size >= target) break
            if (song.id in excluded || song.id in seen) continue
            seen.add(song.id)
            result.add(song)
        }

        return result.take(target)
    }
}