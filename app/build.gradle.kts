import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.parcelize")
    id("com.google.devtools.ksp")
    id("io.gitlab.arturbosch.detekt")
}

android {
    namespace = "com.melodyflow.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.melodyflow.app"
        minSdk = 21
        targetSdk = 34
        versionCode = 27
        versionName = "3.9.0"

        // ponytail: 一起听歌异地模式 Supabase Realtime 配置（开发者填一次，终端用户开箱即用）
        // 创建步骤：https://supabase.com/ → 新建项目 → Settings → API → 复制 URL 和 anon key 填下方
        // 留空则回退到设置页手动配置（向后兼容）
        // 用邮箱注册即可（不需要 Google 账号）
        buildConfigField("String", "SUPABASE_URL", "\"https://sfqlfgsmislltawdqhdh.supabase.co\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"sb_publishable_CdjRi0-6ijUrfKlbNPxSlA_SkO-8v1k\"")
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

    signingConfigs {
        getByName("debug") {
            // ponytail: 固定 debug 签名，跨设备/跨机器一致，更新不卸载数据
            storeFile = file("melodyflow-debug.jks")
            storePassword = "127879@XMH"
            keyAlias = "melodyflow"
            keyPassword = "127879@XMH"
        }
        create("release") {
            // ponytail: 独立 release keystore，密码从 local.properties 读取
            val localProps = Properties()
            val localPropsFile = rootProject.file("local.properties")
            if (localPropsFile.exists()) localProps.load(localPropsFile.inputStream())
            storeFile = file("release.keystore")
            storePassword = (localProps.getProperty("RELEASE_STORE_PASSWORD") ?: "melodyflow2026")
            keyAlias = (localProps.getProperty("RELEASE_KEY_ALIAS") ?: "melodyflow")
            keyPassword = (localProps.getProperty("RELEASE_KEY_PASSWORD") ?: "melodyflow2026")
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }
}

dependencies {
    // AndroidX Core & AppCompat
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")

    // Material Design
    implementation("com.google.android.material:material:1.12.0")

    // ViewPager2
    implementation("androidx.viewpager2:viewpager2:1.1.0")

    // RecyclerView
    implementation("androidx.recyclerview:recyclerview:1.3.2")

    // SwipeRefreshLayout
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")

    // Fragment
    implementation("androidx.fragment:fragment-ktx:1.8.2")

    // Lifecycle (for lifecycleScope)
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")

    // Media & MediaSession
    implementation("androidx.media:media:1.7.0")

    // Room Database
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Retrofit + OkHttp
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    implementation("com.squareup.retrofit2:converter-scalars:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

    // Gson
    implementation("com.google.code.gson:gson:2.11.0")

    // Glide
    implementation("com.github.bumptech.glide:glide:4.16.0")
    ksp("com.github.bumptech.glide:compiler:4.16.0")
    implementation("jp.wasabeef:glide-transformations:4.3.0")

    // V4: Palette — 封面取色喂 galaxy/lyricStage
    implementation("androidx.palette:palette-ktx:1.0.0")

    // Kotlin Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // WorkManager
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    // NanoHTTPD/NanoWSD — 一起听歌：房主手机内嵌 WebSocket 服务器
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("org.nanohttpd:nanohttpd-websocket:2.3.1")

    // Supabase Realtime — 一起听歌异地连接（OkHttp WebSocket 直连 Phoenix Channel 协议，零额外依赖）
    // 不引入 Supabase SDK，用现有 OkHttp WebSocket 实现，避免 Ktor 传递依赖

    // Test dependencies
    // mockito 5.x 默认 inline mock maker，支持 final 类 + suspend + JDK 21
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.11.0")
    testImplementation("org.mockito.kotlin:mockito-kotlin:5.4.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}

detekt {
    config.setFrom(rootProject.files("config/detekt/detekt.yml"))
    buildUponDefaultConfig = true
    parallel = true
    val baselineFile = file("$projectDir/detekt-baseline.xml")
    if (baselineFile.exists()) {
        baseline = baselineFile
    }
}

tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
    reports {
        html.required.set(true)
        xml.required.set(false)
        txt.required.set(false)
        sarif.required.set(false)
    }
}
