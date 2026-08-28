import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.parcelize")
    id("com.google.devtools.ksp")
    id("io.gitlab.arturbosch.detekt")
    // J3: Baseline Profile——使 baseline-prof.txt 编译打包进 release APK（assets/dexopt/baseline.prof）
    id("androidx.baselineprofile")
}

android {
    namespace = "com.melodyflow.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.melodyflow.app"
        minSdk = 21
        targetSdk = 34
        // J3: androidTest 需要 JUnit4 runner（默认 android.test.InstrumentationTestRunner 不支持 BaselineProfileRule）
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // ponytail: A1 — versionCode 编码为 major*10000+minor*100+patch。
        // ⚠️ 版本体系（用户约定，2026-08-17 修正）：对外新版本从 v1.2.0 起算，3.9.0 及以前是旧体系。
        // versionCode 必须单调递增（> 已发布 APK），否则老用户/设备无法覆盖安装（报 downgrade）。
        // 当前对外版本 = v1.7.0（生日特别版）；versionCode 30922 > 已装的 30921。本轮：修复自定义视频背景(content:// 选择器来源)只显示左上 1/4——在 onPrepared 中用 player.videoWidth/Height 强制应用 setTransform，并加 layoutChange 兜底，避免 content:// / 复用 SurfaceTexture 时 onVideoSizeChanged 不触发导致恒等矩阵。
        versionCode = 30922
        versionName = "1.7.0"

        // ponytail: 一起听歌异地模式 Supabase Realtime 配置（开发者填一次，终端用户开箱即用）
        // 创建步骤：https://supabase.com/ → 新建项目 → Settings → API → 复制 URL 和 anon key 填下方
        // 留空则回退到设置页手动配置（向后兼容）
        // 用邮箱注册即可（不需要 Google 账号）
        buildConfigField("String", "SUPABASE_URL", "\"https://sfqlfgsmislltawdqhdh.supabase.co\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"sb_publishable_CdjRi0-6ijUrfKlbNPxSlA_SkO-8v1k\"")

        // ponytail: 云备份/找回 专用独立 Supabase 项目（与「一起听歌」解耦，互不牵连）
        // 创建步骤：supabase.com → 新建项目 → Settings → API → 复制 URL 和 publishable key 填下方
        buildConfigField("String", "CLOUD_BACKUP_URL", "\"https://meuigosfjqbsbbasfyhv.supabase.co\"")
        buildConfigField("String", "CLOUD_BACKUP_ANON_KEY", "\"sb_publishable_sfXIYOLiz9w5z1XflV2_4Q_bkoEg9V9\"")

        // ponytail(安全): ACRCloud 识别密钥从 local.properties 注入（local.properties 已 gitignore，不入库），
        // 避免把 access_secret / 控制台 token 写死在源码。缺省为空串 → 缺密钥时构建仍可过，运行时识别会清晰报错。
        // ⚠️ access_secret 用于识别 HMAC 签名，仍会以常量打进 APK，release 需开 R8(已开) 加固；彻底消除需走服务端代理（受项目约束暂不引入）。
        val acrProps = Properties()
        val acrPropsFile = rootProject.file("local.properties")
        if (acrPropsFile.exists()) acrProps.load(acrPropsFile.inputStream())
        buildConfigField("String", "ACRCLOUD_ACCESS_KEY", "\"${acrProps.getProperty("ACRCLOUD_ACCESS_KEY", "")}\"")
        buildConfigField("String", "ACRCLOUD_ACCESS_SECRET", "\"${acrProps.getProperty("ACRCLOUD_ACCESS_SECRET", "")}\"")
        // ⚠️ 仅用于只读 day-stat 用量查询；必须换成只读 scope(read-base-projects) 的 token
        buildConfigField("String", "ACRCLOUD_CONSOLE_TOKEN", "\"${acrProps.getProperty("ACRCLOUD_CONSOLE_TOKEN", "")}\"")
        // ponytail(安全): 酷狗 getSongUrl 签名密钥移出源码，与 ACRCloud 同款从 local.properties 注入。
        // 缺省空串 → 构建仍可过；本地 local.properties 需配置 KUGOU_URL_KEY_SECRET，否则酷狗起播签名错误（该源为插件音源，默认不启用）。
        buildConfigField("String", "KUGOU_URL_KEY_SECRET", "\"${acrProps.getProperty("KUGOU_URL_KEY_SECRET", "")}\"")
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

    signingConfigs {
        // ponytail: A3 — 签名统一绑定私人库 D:\CODE\melodyflow-debug.jks，
        // 密码从 local.properties 读取（local.properties 已在 .gitignore 中，不入库）
        // 本地 local.properties 仅需 DEBUG_STORE_PASSWORD / DEBUG_KEY_ALIAS / DEBUG_KEY_PASSWORD（debug/release 共用）
        val localProps = Properties()
        val localPropsFile = rootProject.file("local.properties")
        if (localPropsFile.exists()) localProps.load(localPropsFile.inputStream())
        getByName("debug") {
            // ponytail: debug/release 统一绑定同一把私人签名 D:\CODE\melodyflow-debug.jks，
            // 避免多把签名导致项目配置漂移；跨设备/跨机器一致，更新不卸载数据。
            storeFile = file("D:/CODE/melodyflow-debug.jks")
            storePassword = localProps.getProperty("DEBUG_STORE_PASSWORD")
            keyAlias = localProps.getProperty("DEBUG_KEY_ALIAS")
            keyPassword = localProps.getProperty("DEBUG_KEY_PASSWORD")
        }
        create("release") {
            // ponytail: release 复用同一把签名（同一 keystore / 密码 / 别名），配置与 debug 零漂移
            storeFile = file("D:/CODE/melodyflow-debug.jks")
            storePassword = localProps.getProperty("DEBUG_STORE_PASSWORD")
            keyAlias = localProps.getProperty("DEBUG_KEY_ALIAS")
            keyPassword = localProps.getProperty("DEBUG_KEY_PASSWORD")
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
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
        // ponytail: 漏洞修复 P0——开启 core library desugaring。
        // minSdk=21 却用了 java.time/java.util.Base64/ConcurrentHashMap.newKeySet（API 24/26+），
        // 未开启时在 Android 7.0 及以下直接 NoSuchMethodError 崩溃（问候语/网易云登录/播放核心首当其冲）。
        // 此开关一处修复全部 P0 崩点，行为零变化，仅略增 APK 体积。
        isCoreLibraryDesugaringEnabled = true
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
    // ponytail: 漏洞修复 P0——core library desugaring 依赖（配合 isCoreLibraryDesugaringEnabled）
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.4")

    // AndroidX Core & AppCompat
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")

    implementation("androidx.gridlayout:gridlayout:1.0.0")   // P1: activity_song_detail 引用的 GridLayout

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

    // Security — L6: 登录 Cookie/凭据加密存储（EncryptedSharedPreferences，API 23+）
    implementation("androidx.security:security-crypto:1.0.0")

    // Media & MediaSession
    implementation("androidx.media:media:1.7.0")

    // J3: Baseline Profile——启动热路径 AOT 预编译（Android 7-12 需 profileinstaller 主动编译，
    // 13+ 安装时自动读取；规则在 app/src/main/baseline-prof.txt）
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")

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

    // Glide（K5: 移除 ksp compiler + 删除 glide/MelodyFlowGlideModule.kt——项目零 @GlideModule/@GlideExtension 注解、
    // 零 GlideApp 生成 API 使用，编译器纯空转；未来若需自定义 Glide 模块再加回 compiler + 模块）
    implementation("com.github.bumptech.glide:glide:4.16.0")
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

    // ponytail: 落雪插件运行时——QuickJS 引擎（在 Android 上执行 LX 插件 JS）。
    // 用 netless-io 维护分支（0.1.3，Apache-2.0，仅依赖 androidx.annotation）；seven332 原坐标的 0.1.0 在 JitPack 上是残缺 build。
    implementation("com.github.netless-io:quickjs-android:0.1.3")

    // Supabase Realtime — 一起听歌异地连接（OkHttp WebSocket 直连 Phoenix Channel 协议，零额外依赖）
    // 不引入 Supabase SDK，用现有 OkHttp WebSocket 实现，避免 Ktor 传递依赖

    // Test dependencies
    // mockito 5.x 默认 inline mock maker，支持 final 类 + suspend + JDK 21
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.11.0")
    testImplementation("org.mockito.kotlin:mockito-kotlin:5.4.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")

    // J3: Baseline Profile 生成。
    // 主链路：:baselineprofile 模块（generateBaselineProfile 任务）；当前基线用手写
    // app/src/main/baseline-prof.txt（AGP 编译进 release APK）。androidTest 路径为备用生成器。
    androidTestImplementation("androidx.benchmark:benchmark-macro-junit4:1.4.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")

    // J3: Baseline Profile 模块关联（其生成产物参与打包；版本 1.4.1 与 benchmark 匹配）
    baselineProfile(project(":baselineprofile"))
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

// ponytail: L3 — 导出 Room schema 到 app/schemas，消除 'schema export directory is not provided' 警告，
// 并为后续数据库迁移提供 schema 参考（配合 MusicDatabase 的 exportSchema = true）
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
