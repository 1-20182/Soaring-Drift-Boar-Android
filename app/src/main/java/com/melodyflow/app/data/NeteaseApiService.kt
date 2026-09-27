package com.melodyflow.app.data

import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.http.*

/**
 * ponytail: 网易云音乐 163api Retrofit 接口。
 * 全用 ResponseBody 返回——163api JSON 嵌套格式不统一（data.dailyRecommend / data.list / result.songs），
 * 按需 Gson 解析比维护 20 个 data class 省。
 * 天花板：无类型安全，解析出错在运行时暴露。升级路径：为高频接口定义 typed response class。
 */
interface NeteaseApiService {

    // ===== 登录 =====
    // ponytail: 改 GET + Query——163api login/cellphone 接受 query params，密码须 MD5
    @GET("login/cellphone")
    suspend fun loginByPhone(
        @Query("phone") phone: String,
        @Query("password") password: String,
        @Query("countrycode") countrycode: String = "86",
        @Query("timestamp") timestamp: Long
    ): ResponseBody

    // ponytail: 验证码登录——绕过密码登录风控(10004)
    @GET("login/cellphone")
    suspend fun loginByPhoneCaptcha(
        @Query("phone") phone: String,
        @Query("captcha") captcha: String,
        @Query("countrycode") countrycode: String = "86",
        @Query("timestamp") timestamp: Long
    ): ResponseBody

    @GET("captcha/sent")
    suspend fun sendCaptcha(
        @Query("phone") phone: String,
        @Query("ctcode") ctcode: Int = 86,
        @Query("timestamp") timestamp: Long
    ): ResponseBody

    @GET("captcha/verify")
    suspend fun verifyCaptcha(
        @Query("phone") phone: String,
        @Query("ctcode") ctcode: Int = 86,
        @Query("captcha") captcha: String,
        @Query("timestamp") timestamp: Long
    ): ResponseBody

    @GET("login/qr/key")
    suspend fun getQrKey(@Query("timestamp") timestamp: Long): ResponseBody

    @GET("login/qr/create")
    suspend fun getQrImage(
        @Query("key") key: String,
        @Query("qrimg") qrimg: Boolean = true,
        @Query("timestamp") timestamp: Long
    ): ResponseBody

    @GET("login/qr/check")
    suspend fun checkQrLogin(
        @Query("key") key: String,
        @Query("timestamp") timestamp: Long
    ): ResponseBody

    @GET("register/anonimous")
    suspend fun loginAnonymous(@Query("timestamp") timestamp: Long): ResponseBody

    @GET("login/status")
    suspend fun checkLoginStatus(@Query("timestamp") timestamp: Long): ResponseBody

    @GET("logout")
    suspend fun logout(): ResponseBody

    // ===== 推荐 =====
    @GET("recommend/songs")
    suspend fun getRecommendSongs(@Query("timestamp") timestamp: Long): ResponseBody

    @GET("recommend/resource")
    suspend fun getRecommendPlaylists(@Query("timestamp") timestamp: Long): ResponseBody

    @GET("personalized")
    suspend fun getPersonalized(@Query("limit") limit: Int = 12): ResponseBody

    // ===== 用户 =====
    @GET("user/account")
    suspend fun getUserAccount(): ResponseBody

    @GET("user/playlist")
    suspend fun getUserPlaylists(
        @Query("uid") uid: Long,
        @Query("limit") limit: Int = 30,
        @Query("timestamp") timestamp: Long
    ): ResponseBody

    @GET("user/record")
    suspend fun getUserRecord(
        @Query("uid") uid: Long,
        @Query("type") type: Int = 1,
        @Query("timestamp") timestamp: Long
    ): ResponseBody

    // ===== 搜索 =====
    @GET("cloudsearch")
    suspend fun cloudSearch(
        @Query("keywords") keywords: String,
        @Query("type") type: Int = 1,
        @Query("limit") limit: Int = 30,
        @Query("offset") offset: Int = 0
    ): ResponseBody

    // ===== 歌曲 =====
    // ponytail: timestamp 强制刷新缓存，避免 163api 返回旧 URL
    @GET("song/url")
    suspend fun getSongUrl(
        @Query("id") id: String,
        @Query("level") level: String = "exhigh",
        @Query("timestamp") timestamp: Long
    ): ResponseBody

    @GET("song/detail")
    suspend fun getSongDetail(@Query("ids") ids: String): ResponseBody

    @GET("lyric")
    suspend fun getLyric(@Query("id") id: String): ResponseBody

    @GET("lyric/new")
    suspend fun getLyricNew(@Query("id") id: String): ResponseBody

    // ===== 评论 =====
    @GET("comment/music")
    suspend fun getSongComments(
        @Query("id") id: String,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0
    ): ResponseBody

    // ===== 喜欢 =====
    @GET("like")
    suspend fun likeSong(
        @Query("id") id: String,
        @Query("like") like: Boolean,
        @Query("timestamp") timestamp: Long
    ): ResponseBody

    // ===== 歌单 =====
    @GET("playlist/detail")
    suspend fun getPlaylistDetail(
        @Query("id") id: String,
        @Query("timestamp") timestamp: Long
    ): ResponseBody

    @GET("playlist/track/all")
    suspend fun getPlaylistTracks(
        @Query("id") id: String,
        @Query("limit") limit: Int = 100,
        @Query("offset") offset: Int = 0,
        @Query("timestamp") timestamp: Long = System.currentTimeMillis()
    ): ResponseBody

    // ponytail: 创建歌单 — POST /playlist/create，privacy: 0=公开, 10=隐私
    @FormUrlEncoded
    @POST("playlist/create")
    suspend fun createPlaylist(
        @Field("name") name: String,
        @Field("privacy") privacy: Int = 10,
        @Field("timestamp") timestamp: Long
    ): ResponseBody

    // ponytail: 添加/删除歌曲到歌单 — POST /playlist/tracks，op: add/del
    @FormUrlEncoded
    @POST("playlist/tracks")
    suspend fun playlistTracks(
        @Field("op") op: String,
        @Field("pid") pid: String,
        @Field("tracks") tracks: String,
        @Field("timestamp") timestamp: Long
    ): ResponseBody

    companion object {
        /**
         * 163api 聚合服务基地址。
         *
         * 2026-09-25 换源：齐杰已把 163api 迁到新域名。旧域名 `163api.qijieya.cn`
         * 实测**整站 502**（openresty 网关活着、后端全挂，连根路径都 502）→
         * 首页推荐歌单 100% 取不到。现统一指向新域名。
         *
         * 兜底：即使此源再次挂掉，`MusicRepository.getRecommendPlaylists()` 也会级联到
         * 官方 `music.163.com/api/personalized/playlist`（免登录、实测可用），不会留白。
         */
        const val BASE_URL = "https://musicapi.qijieya.cn/"
    }
}
