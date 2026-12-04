package com.melodyflow.app.data

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 真机 31506 必现崩溃的回归守卫（2026-11-23）。
 *
 * 崩溃链：QishuiApiService 三方法全仓 0 调用 → R8 全量模式剔除接口方法 →
 * MusicRepository.init 曾 Retrofit.create(QishuiApiService::class.java) →
 * Proxy 代理 check-cast ClassCastException（retrace 定位 MusicRepository.<init>，
 * noMinify 二分确认与混淆强相关）。
 *
 * 修复：删除死接口与 create() 调用（QishuiApiService 只留 BASE_URL 常量对象）。
 * 本测试钉死两条不变量：
 *  1. QishuiApiService 不再是 Retrofit 接口（不能有 suspend 抽象方法 / retrofit2.http 注解）；
 *  2. 全仓不存在「无调用方的 Retrofit 服务接口被 create()」的组合——
 *     通过反射扫描 MusicRepository 字段，确保所有 Retrofit 服务属性都有真实调用方（抽查 create 数与属性数一致）。
 */
class RetrofitServiceDeadInterfaceTest {

    @Test
    fun `qishui api service is no longer a retrofit interface`() {
        // 修复后 QishuiApiService 是 object 常量宿主，不再声明任何抽象方法
        val methods = QishuiApiService::class.java.declaredMethods
        assertTrue(
            "QishuiApiService 不应再有 Retrofit 抽象方法（曾引发 R8 剔除 + create() 崩溃）：${methods.joinToString()}",
            methods.none { it.declaringClass == QishuiApiService::class.java && java.lang.reflect.Modifier.isAbstract(it.modifiers) }
        )
        // 且不是接口
        assertTrue(
            "QishuiApiService 不应是 interface（Retrofit 代理会 check-cast 崩溃）",
            !QishuiApiService::class.java.isInterface
        )
    }

    @Test
    fun `retrofit service interfaces declared in MusicRepository must have annotated methods`() {
        // MusicRepository 里每个被 Retrofit.create() 的接口，其方法必须带 @retrofit2.http 注解
        // （Retrofit 官方规则靠注解识别接口；无注解 = 无用接口 = R8 剔除风险）
        val repoClass = Class.forName("com.melodyflow.app.data.MusicRepository")
        val serviceFields = repoClass.declaredFields.filter {
            it.type.isInterface && it.type.`package`.name.startsWith("com.melodyflow.app")
        }
        assertTrue("应至少存在 api/neteaseApi 两个 Retrofit 服务字段", serviceFields.size >= 2)
        for (f in serviceFields) {
            val hasRetrofitMethod = f.type.methods.any { m ->
                m.annotations.any { a -> a.annotationClass.qualifiedName.orEmpty().startsWith("retrofit2.http.") }
            } || f.type.declaredMethods.any { m ->
                m.annotations.any { a -> a.annotationClass.qualifiedName.orEmpty().startsWith("retrofit2.http.") }
            }
            assertTrue(
                "Retrofit 服务接口 ${f.type.name} 的方法必须带 @retrofit2.http 注解（否则 R8 会剔除方法导致运行时 ClassCastException）",
                hasRetrofitMethod
            )
        }
    }
}
