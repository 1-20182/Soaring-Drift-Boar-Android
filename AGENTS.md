# MelodyFlow — Agent 导航入口

> 本文件是 AI Agent 的地图入口，深度知识下沉到代码与 detekt 配置。
> 原则：地图而非手册（≤100 行），机械化执行优于文档。

## 仓库结构

| 路径 | 说明 | 文件数 |
|------|------|--------|
| `app/src/main/java/com/melodyflow/app/ui/` | Activity / Fragment / 自定义 View | 18 |
| `app/src/main/java/com/melodyflow/app/data/` | Repository / 网络请求 / 数据源 | 6 |
| `app/src/main/java/com/melodyflow/app/db/` | Room 数据库 / DAO / Entity | 4 |
| `app/src/main/java/com/melodyflow/app/service/` | 后台服务 | 1 |
| `app/src/main/java/com/melodyflow/app/viewmodel/` | ViewModel | 1 |
| `app/src/main/java/com/melodyflow/app/util/` | 工具类 / BeatAnalyzer / BlurUtil | 8 |
| `app/src/main/java/com/melodyflow/app/adapter/` | RecyclerView Adapter | 8 |

## 技术栈

- Kotlin 1.9.22 / Android SDK 34 (target) / 21 (min)
- ViewBinding（非 Jetpack Compose）
- Room 2.6.1 / Retrofit 2.11.0 / Glide 4.16.0 / Coroutines 1.8.1
- JDK 17

## 架构边界（detekt 强制）

- `service/` 禁止 import `ui/`（用 ComponentName 解耦，参见 MusicService）
- `data/` 禁止 import `ui/` 或 `viewmodel/`
- `db/` 禁止 import `ui/` 或 `service/`
- 依赖方向：`ui → viewmodel → service → data → db`（单向，不可逆）

## 文件大小上限

- 单 .kt 文件 > 30KB（约 800 行）→ detekt 警告
- 单 .kt 文件 > 45KB（约 1200 行）→ detekt 错误，阻止合并
- 当前超限文件（减熵拆分进行中）：
  - `MusicRepository.kt` 75.6KB
  - `PlayerActivity.kt` 73.1KB
  - `MusicService.kt` 52.7KB
  - `CacheManager.kt` 48.2KB
  - `MainActivity.kt` 41.9KB

## 已知技术债

1. 5 个 God Object 需继续拆分（已建立减熵模式）
2. MusicService 直接 import PlayerActivity（架构违规，需用 ComponentName 解耦）
3. 单元测试覆盖中（需扩展）

## 机械化检查

运行 `./gradlew detekt` 执行静态分析。
CI（`.github/workflows/ci.yml`）在 push/PR 时执行 4 项 Harness 检查：
1. 调试产物未提交（ui*.xml / dump* / screenshot*）
2. README 与 build.gradle.kts 技术栈一致性
3. 僵尸布局扫描（无引用的 layout）
4. 文件大小上限（45KB error / 30KB warning）

## 禁止行为

- 禁止在 service/ 层 import ui/ 层（detekt ForbiddenImport 强制）
- 禁止提交调试产物（.gitignore + CI 检查1 强制）
- 禁止在 README 声明未启用的技术栈（CI 检查2 强制）

## 相关文件

- detekt 配置：`config/detekt/detekt.yml`
- CI 工作流：`.github/workflows/ci.yml`
- detekt 基线：`app/detekt-baseline.xml`（已知违规，仅约束新代码）
