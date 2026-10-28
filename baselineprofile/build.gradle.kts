import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.test")
    id("org.jetbrains.kotlin.android")
    id("androidx.baselineprofile")
}

// J3: Baseline Profile 生成模块——打包链路的关键一环：
// androidx.baselineprofile 插件使 :app 的 baseline-prof.txt 编译进 release APK 的
// assets/dexopt/baseline.prof（Android 7-12 由 profileinstaller 主动编译、13+ 安装时自动读取）。
// 真机生成（:app:generateBaselineProfile）在 Android 15 + MIUI 上受 ROM 限制，
// 当前基线使用手写规则；本模块保留供环境改善后生成更精确 profile。
android {
    namespace = "com.melodyflow.baselineprofile"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
        targetSdk = 34
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    targetProjectPath = ":app"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Kotlin 2.3 起 android{} 内的 kotlinOptions.jvmTarget 是**编译错误**（不再是警告），
    // 已统一由文件末尾顶层 kotlin { compilerOptions { jvmTarget.set(JVM_17) } } 接管。
}

dependencies {
    implementation("androidx.benchmark:benchmark-macro-junit4:1.4.1")
    implementation("androidx.test.ext:junit:1.2.1")
    implementation("androidx.test.uiautomator:uiautomator:2.3.0")
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}
