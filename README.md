# MelodyFlow

一款基于 Android + Kotlin 构建的沉浸式音乐播放器，采用 Material Design 3 设计语言，支持多平台音乐源。

## 功能特性

### 核心
- 🎵 **多平台音乐搜索** - 网易云音乐 + QQ音乐双平台搜索和在线播放
- 🎤 **歌词同步** - 实时歌词滚动显示，支持全屏歌词模式
- ❤️ **收藏与历史** - 收藏喜欢的歌曲，完整的播放历史记录
- 📁 **排行榜** - 网易云/QQ音乐热门排行榜一键播放
- 📻 **个性电台** - 网易云私人FM + QQ音乐电台，越听越懂你
- 💾 **本地音乐** - 自动扫描并播放本地音乐文件
- 📱 **横竖屏适配** - 完美适配手机和平板

### 体验
- 🌌 **沉浸式播放页** - 银河粒子动态壁纸 + 圆形黑胶唱片 + 歌词颜色跟随封面
- 🎵 **真实频谱** - 音频 FFT 频谱条实时反映音乐能量，蓝牙耳机自动回退
- 🎛️ **均衡器** - 自定义频段调节，打造专属音效
- ⏰ **定时关闭** - 支持 AlarmManager 精准定时，Doze 模式不受影响
- 🔄 **自动更新** - 启动时自动检测新版本，5条线路一键测速下载安装
- 💾 **数据备份恢复** - 收藏、历史、日历、日记一键备份恢复
- 🎯 **新手引导** - 11步动态定位教程，快速上手所有功能

## 技术栈

| 类别 | 技术 |
|------|------|
| 语言 | Kotlin 1.9.22 |
| 最低SDK | Android 5.0 (API 21) |
| 目标SDK | Android 14 (API 34) |
| UI | ViewBinding + XML Layout |
| 数据库 | Room 2.6.1 |
| 网络 | Retrofit 2.11.0 / OkHttp |
| 图片 | Glide 4.16.0 |
| 异步 | Kotlin Coroutines 1.8.1 |
| 音频 | Android Visualizer API (FFT) |
| JDK | 17 |

## 安装

从 [GitHub Releases](https://github.com/1-20182/melodyflow-android/releases/latest) 下载最新 APK。

或从源码构建：

```bash
git clone https://github.com/1-20182/melodyflow-android.git
cd melodyflow-android
./gradlew assembleDebug
```

## 架构

```
ui/ → viewmodel/ → service/ → data/ → db/
```

单向依赖，detekt 强制执行架构边界（service 禁止 import ui，data 禁止 import ui/viewmodel）。

## 开源协议

[GPL-3.0](LICENSE)
