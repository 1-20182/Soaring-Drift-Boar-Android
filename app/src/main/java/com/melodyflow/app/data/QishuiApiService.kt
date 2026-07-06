package com.melodyflow.app.data

import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.http.*

/**
 * ponytail: 汽水音乐 API Retrofit 接口。
 * BASE_URL = beta-luna.douyin.com，无认证但需设备参数。
 * 播放地址通过 douyin.com/aweme/v1/play/ 解析 vid 获取。
 */
interface QishuiApiService {

    @POST("luna/feed/playlist-square")
    @Headers("Content-Type: application/json")
    suspend fun getPlaylistSquare(@Body body: RequestBody): ResponseBody

    @POST("luna/discover")
    @Headers("Content-Type: application/json")
    suspend fun getDiscover(@Body body: RequestBody): ResponseBody

    @GET("luna/playlist/detail")
    suspend fun getPlaylistDetail(
        @Query("playlist_id") playlistId: String,
        @Query("cursor") cursor: String = ""
    ): ResponseBody

    companion object {
        const val BASE_URL = "https://beta-luna.douyin.com/"
    }
}
