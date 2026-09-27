package com.melodyflow.app.data

import com.google.gson.annotations.SerializedName
import com.melodyflow.app.model.SearchResult
import retrofit2.http.GET
import retrofit2.http.Query

data class SongUrlResponse(
    @SerializedName("url") val url: String = ""
)

data class LyricResponse(
    @SerializedName("lrc") val lrc: String = "",
    @SerializedName("lyric") val lyric: String = ""
)

data class NeteaseLyricWrapper(
    @SerializedName("lrc") val lrc: NeteaseLyricInner? = null
)

data class NeteaseLyricInner(
    @SerializedName("lyric") val lyric: String = ""
)

// ponytail: F1 — 网易云歌词增强包裹（tlyric.lyric 翻译，romalrc.lyric 罗马音，均为按时间戳的 LRC）
// G1: 新增 yrc.lyric——网易云词级时间戳歌词（真实格式 [行ms,时长ms](词ms,词时长,序号)词…），URL 需带 yv=-1 才会返回
data class NeteaseLyricExtras(
    @SerializedName("tlyric") val tlyric: NeteaseLyricInner? = null,
    @SerializedName("romalrc") val romalrc: NeteaseLyricInner? = null,
    @SerializedName("yrc") val yrc: NeteaseLyricInner? = null
)

// ponytail: C2 — LRCLIB 兜底歌词源响应（syncedLyrics 为带时间戳 LRC；plainLyrics 为纯文本）
data class LrclibTrack(
    @SerializedName("id") val id: Long = 0,
    @SerializedName("trackName") val trackName: String = "",
    @SerializedName("artistName") val artistName: String = "",
    @SerializedName("syncedLyrics") val syncedLyrics: String? = null,
    @SerializedName("plainLyrics") val plainLyrics: String = ""
)

interface MusicApiService {

    @GET("meting/")
    suspend fun search(
        @Query("server") server: String = "netease",
        @Query("type") type: String = "search",
        @Query("id") keyword: String,
        @Query("limit") limit: Int = 30
    ): List<SearchResult>

    @GET("meting/")
    suspend fun getPlaylist(
        @Query("server") server: String = "netease",
        @Query("type") type: String = "playlist",
        @Query("id") id: String,
        @Query("limit") limit: Int = 100
    ): List<SearchResult>

    @GET("meting/")
    suspend fun getSongInfo(
        @Query("server") server: String = "netease",
        @Query("type") type: String = "song",
        @Query("id") id: String
    ): List<SearchResult>

    @GET("meting/")
    suspend fun getUrl(
        @Query("server") server: String = "netease",
        @Query("type") type: String = "url",
        @Query("id") id: String
    ): String

    @GET("meting/")
    suspend fun getLrc(
        @Query("server") server: String = "netease",
        @Query("type") type: String = "lrc",
        @Query("id") id: String
    ): String
}