plugins {
    // 2026-09-23：跟 Operit 玻璃体系——全链路升级工具链（用户明确授权"改规矩"以引入 kyant/backdrop 真库）。
    // agp 8.13.2 照抄 Operit。Kotlin 升到 2.3.10：kyant/backdrop 1.0.6 的 kotlin_module 元数据为 2.3.0，
    // 必须 Kotlin ≥2.3.x 才能读取（2.1/2.2 编译器报 "expected 2.1.0/2.2.0"）。KSP 同步 2.3.10-2.0.2（与 Kotlin 同线）。
    // 早先 Room 2.6.1 在 2.2.x 下抛的 "unexpected jvm signature V" 已通过把 Room 升 2.8.4 根除。
    // compose-bom 2026.02.00 → Compose 1.10.3（满足 kyant ≥1.10.3 要求，且不逼 AGP 9.1/SDK 37）。
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.3.10" apply false
    id("com.google.devtools.ksp") version "2.3.10" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.10" apply false
    id("io.gitlab.arturbosch.detekt") version "1.23.7" apply false
    // J3: Baseline Profile 插件（使 baseline-prof.txt 编译打包进 release APK 的 assets/dexopt/）
    id("androidx.baselineprofile") version "1.4.1" apply false
}
