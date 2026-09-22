# 代码库清理说明（CLEANUP LOG）

> ## 现行清理纪律（2026-09-22 用户拍板，最高效力）
> 1. **删除尺度**：死了 **≥3 个版本** 的实现全部删除；「版本」指发布版本号（当前内部 2.0.x / 对外 1.9.x），判死依据 = 当前 Manifest 与活代码均不再引用。
> 2. **回滚能力**：仓库只需保留 **3~5 个版本** 的回滚能力。git 历史已含 18 个 tag（v0.1.0~v3.9.0）；**当前工作树（teardown+rebuild）必须干净提交并打 tag** 才能形成可回滚基线；外部归档 `D:\melodyflow-android-archive-20260903` 降级为**二级保险**（不再「唯一」）。
> 3. **删除前核验（缺一不可）**：① 引用核验（被 `deliverables/`·`content-strategy/` 文档引用的图删了会破图）；② 覆盖核验（CRC32 逐文件）。核验不过 → 先打包 zip 到**仓库外**再删。
> 4. **免删清单**：`.relbuild-171/`（v1.7.1 重打包树）、`releases/`、`.workbuddy/` 及下方「用户选择保留」资产目录。**但用户可在每轮明确点名删除其中项**（如 2026-09-22 删 OVERVIEW_*.md 等）。

---

## 2026-09-22 清理记录（保守清理 + 源码死代码）

### 删除清单
**源码死代码（确认安全）**
- `app/src/main/java/com/melodyflow/app/adapter/PlaylistAdapter_restored.kt` — 全仓 0 引用，是 `PlaylistAdapter.kt` 的死副本。
- 空包 `ai/`、`bridge/`、`recommendation/` — 各 0 文件，纯残留目录（已 rmdir）。

**根目录确认垃圾（保守范围，用户明确点名）**
- 隐藏工具目录：`.trae/`(~80MB) `.tmp_piano/` `.wrangler/` `.vscode/` `.uploads/`
- 版本概览快照：`OVERVIEW_30934/35/36/39/41/42/43/44/68/69.md`（10 个）
- 对比图（被文档引用，已删但**未留底备份**）：`bg_before.png` `bg_after.png` `player.png` `qa_drawer.png`
- `cosmic-background-prototype.html`

### 引用影响（对比图删除后的破图文档，供追溯）
- `content-strategy/xiaoheizi-promo/*.md`（3 篇小黑盒推广）内嵌上述对比图 → 显示破图。
- `deliverables/QA-*.md`（若干 QA 报告）内嵌上述对比图 → 显示破图。
- 另 `.workbuddy/memory/2026-09-10~20.md` 与 `.relbuild-171/.../DYNAMIC_REPORT.md` 历史日志也引用了这些图（历史记录，无需修复）。
> 说明：以上删除项为用户在「保守清理」选项中**明确点名**，故未保留备份（仓库外 `D:/melodyflow-android-cleanup-backup-20260922.zip` 为空壳 22 字节）。如需恢复，从 git 历史或外部归档 `D:\melodyflow-android-archive-20260903` 取回。

### 保留不动（本轮）
`design/` `docs/` `deliverables/` `content-strategy/` `design-glass/` `design-demos/` `feature-plan/` `scripts/` `ui-design/` `melodyflow-prototype/` `melodyflow-wrapped/` `promo-site/` `preview/` `app-icon-design/` `video_frames/` `FRONTEND_*.md` `LGA_AUDIT_REPORT.md` `promo-site.zip` 等资产目录（受免删清单保护）。

---

## 历史清理（2026-09-10，部分项已于 2026-09-22 删除，见上）

### 一、已删除内容（2026-09-10）
1. 根目录调试与临时文件（未被 git 跟踪，均为一次性产物）：构建日志 `_build*.log`、`_relbuild*.log` 等；UI dump/截图 `ui*.xml`、`_*.png`、`shot_*.png` 等；调试脚本 `qq_poll_test*.py`、`verify-config.py`；其它 `lga-full-pages-preview.md`、`._qa_home.png`、`ui-elements.txt`。
2. 构建缓存与产物（可安全重建）：`build/`、`.gradle/`、`app/build/`、`dist/` 内旧 APK。
3. 探测/临时代码目录：`_verify/`、`.verify/`、`_probe/`、`_lxtest/`、`_removed_frontend_20260903/`。

### 二、确认保留项（不可删）
- 构建必需：`app/`、`baselineprofile/`、`gradle/`、`*.kts`、`gradlew.bat`、`local.properties`、`.gitignore`、`README.md`、`CHANGELOG.md`、`LICENSE`、`agents.md`。
- 发布/重打包依赖：`.relbuild-171/`（v1.7.1 离线发布构建，不可删）、`releases/`、`config/`。
- 用户选择保留的资产目录：见上方「保留不动（本轮）」列表（其中 `OVERVIEW_*.md`、`cosmic-background-prototype.html`、对比图 `bg_*/player.png/qa_drawer.png` 已于 **2026-09-22** 删除）。

### 三、未改动但确认过（2026-09-10）
- `AuraBarsView.kt`：曾被 `AuraSpaceActivity` 引用，属在用代码，未删除。（注：该 Activity 已于 09-03 teardown 删除，此条已随前端拆解失效。）

### 四、后续建议
- 根目录资产目录（docs/design 等）体积仍大，若交付给他人可移出或归档，但按用户选择已保留（2026-09-22 仅删确认垃圾）。
- 删除缓存后下次构建为全量构建，耗时增加属正常。
