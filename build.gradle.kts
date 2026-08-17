plugins {
    id("com.android.application") version "8.5.0" apply false
    id("org.jetbrains.kotlin.android") version "1.9.22" apply false
    id("com.google.devtools.ksp") version "1.9.22-1.0.17" apply false
    id("io.gitlab.arturbosch.detekt") version "1.23.7" apply false
    // J3: Baseline Profile 插件（使 baseline-prof.txt 编译打包进 release APK 的 assets/dexopt/）
    id("androidx.baselineprofile") version "1.4.1" apply false
}
