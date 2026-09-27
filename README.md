# 悠音流 · MelodyFlow

一款基于 Android + Kotlin 构建的沉浸式在线/本地音乐播放器。深色纯享播放界面、动态星空首页与玻璃质感 UI，支持多平台音乐源聚合搜索，并内置跨平台在线识曲。

> 当前对外版本：**v1.7.5**（versionCode `30927`）

## 下载与构建产物

正式发行版按 **ABI 分包** 出包，安装时按设备 CPU 架构自动匹配，包体更小。三种产物均含明文版权信息，签名一致。

| 文件 | 架构 | 适用设备 | 大小 | SHA-256 |
|---|---|---|---|---|
| `app-arm64-v8a-release.apk` | **arm64-v8a**（64 位 ARM） | 现代手机 / 平板 | 55.74 MB | `3DDAABD3D70BA51EBFB5227A4E719577785A46EBFD13D8B17BA6CBC424236F0A` |
| `app-armeabi-v7a-release.apk` | **armeabi-v7a**（32 位 ARM） | 老款 32 位真机 | 55.70 MB | `B2EA49BC1051A64CD49BAA9ECF3B3C8CBD61559F37E2D64C71501EEDA13A228B` |
| `app-universal-release.apk` | 全 ABIs（含全部 native 库） | 本机调试 / 通用 | 57.24 MB | `3381FC76D406926BD139F36A951F58A214C6E672496E27C46A6DDB34290E2A49` |

- ARM 系列（上两行）为主要分发对象；**x86_64 / x86 架构**（电脑、模拟器专用）在另一项目另行发布，不随主流包分发。
- 正式安装包在 [发行版仓库 Releases](https://github.com/1-20182/music-app-release/releases/latest) 下载。

## 功能特性

### 播放与识曲
- 🎤 **听歌识曲** - ACRCloud 官方 SDK 原生指纹提取，录音 10 秒秒级返回歌名/歌手，环境噪音下依然稳定命中；识别后自动跨源搜索并在后台播放
- 🎵 **多平台音乐搜索** - 网易云、QQ、酷狗、咪咕等平台聚合搜索，跨源匹配同曲版本与音质对比
- 🎵 **落雪插件市场** - 音源页一键从市场安装第三方音源，支持本地导入 `.js` 插件文件，搜索自动聚合进主链路

### 界面与体验
- 🔇 **沉浸式播放页** - 圆形黑胶唱片 + 视频背景 + 歌词/歌名颜色随封面自动取色
- ⚡ **真实频谱** - 音频 FFT 频谱条实时反映音乐能量，蓝牙耳机自动回退
- 🎛️ **均衡器** - 自定义频段调节，多档预设
- 🖥️ **横竖屏自适应** - 手机/平板双形态，竖屏旋转不重建 Activity

### 管理与数据
- ⏰ **定时关闭** - AlarmManager 精准触发，Doze 模式不延迟
- 💾 **数据备份** - 收藏/歌单一键备份、历史/日历/日记备份恢复
- 📁 **本地音乐** - 自动扫描本地文件，离线畅听
- 🔄 **自动更新** - 启动自动检测新版本，多线路测速下载安装
- 🔏 **网易云/QQ 登录** - 二维码/手机/密保多方式，同步歌单与收藏

## 下版本更新计划

- 音源聚合升级：聚合青听等三方音源，进一步兼容落雪插件生态，一键接入更多曲库
- 借鉴椒盐音乐（Salt Player）、音理音理等同类播放器的多源聚合与本地/在线一体化体验
- 支持从网盘获取音乐并在线播放

## 技术栈

| 类别 | 技术 |
|------|------|
| 语言 | Kotlin + Jetpack |
| 最低 SDK / 目标 SDK | Android 5.0 (API 21) / Android 14 (API 34) |
| UI | ViewBinding + XML Layout |
| 数据库 | Room |
| 网络 | Retrofit / OkHttp |
| 图片 | Glide |
| 异步 | Kotlin Coroutines |
| 音频 | ExoPlayer + Visualizer API (FFT) |
| 识曲 | ACRCloud 官方 SDK |
| 音源插件 | QuickJS（落雪 .js 源运行时） |
| 编译 | jvmTarget 17，分 ABI 出包 |

## 构建

```bash
git clone https://github.com/1-20182/melodyflow-android.git
cd melodyflow-android
# 正式版（分 ABI：arm64-v8a / armeabi-v7a + universal）
./gradlew :app:assembleRelease
# 调试版
./gradlew :app:assembleDebug
```

签名与构建密钥位于本地 `local.properties`（已 gitignore），因此本仓库源码不适合直接原样分发安装包；正式安装包统一从发行版仓库获取。

## 架构

```
ui/ → viewmodel/ → service/ → data/ → db/
```

单向依赖，detekt 强制执行架构边界（service 禁止 import ui，data 禁止 import ui/viewmodel）。

## 反馈与联系

遇到 Bug、想提建议，或想加入用户社区，可通过以下任一渠道联系开发者：

| 渠道 | 信息 | 说明 |
|------|------|------|
| QQ 群 | `1070171969` | 群号，点击复制；应用内「设置 → Bug 反馈 & 建议」一键复制 |
| 入群链接 | https://qm.qq.com/q/eDv9IMrsI2 | 浏览器 / QQ 内打开直接申请入群（与下方二维码同源） |
| 扫码入群 | 见下方群卡 | 保存或截图后用 QQ/微信扫一扫直接申请入群 |

<p align="center">
  <img src="docs/feedback_qrcode.png" alt="扫码加入悠音流反馈群：1070171969" width="280"/><br/>
  <sub>源文件：<code>app/src/main/res/drawable/ic_feedback_qrcode.webp</code>（应用内反馈弹窗使用）</sub>
</p>

App 内入口：首页顶部栏「反馈」按钮 / 首页反馈横幅 / 设置页「Bug 反馈 & 建议」。

## 开源协议

[MIT](LICENSE)