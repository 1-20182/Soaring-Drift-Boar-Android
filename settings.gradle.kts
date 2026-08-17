pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "MelodyFlow"
include(":app")
// J3: Baseline Profile 生成模块（com.android.test；打包链路：手写 baseline-prof.txt + AGP 编译进 release APK）
include(":baselineprofile")
