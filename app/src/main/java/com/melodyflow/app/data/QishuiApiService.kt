package com.melodyflow.app.data

/**
 * ponytail: 汽水音乐 API 常量。
 *
 * SIZE(2026-11-23)：原 Retrofit 接口（getPlaylistSquare/getDiscover/getPlaylistDetail）整接口删除 ——
 * 三个方法全仓 0 调用（汽水请求全部走 MusicRepository 里 client.newCall 手写 HTTP + 抖音 UA），
 * R8 全量模式会把「无调用方的接口」的方法剔除；而 MusicRepository.init 里曾 create() 这个接口，
 * 反射代理在运行时 check-cast 直接 ClassCastException（真机 31506 必现崩溃，retrace 定位
 * MusicRepository.<init> 301 行，debug/noMinify 二分确认与混淆强相关）。
 * 现只保留 BASE_URL 常量；未来若真要用汽水 Retrofit 接口，必须同时加 proguard keep。
 */
object QishuiApiService {
    const val BASE_URL = "https://beta-luna.douyin.com/"
}
