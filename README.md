# X 永久红心同步 (`x-likes-sync-lsposed`)

面向 Android **LSPosed (API 82+)** 的 X (Twitter) 客户端模块，与 NAS 上的 `gallery-dl-manager` 归档服务配合：

- **自动补亮历史红心**：拦截 X 客户端 GraphQL 响应（`perspective.favorited` / `legacy.favorited`），按精确推文 `rest_id` / `id_str` 恢复已归档的历史点赞红心状态。
- **防误取消历史点赞**：记录本次由模块补亮的推文 ID 集合，触发 `UnfavoriteMutation` 时拦截请求防止误删远端记录。
- **新点赞实时回传 NAS**：捕获原生 `FavoriteMutation`（支持 Apollo stringified `variables` JSON）后写入本地归档并异步 `POST /api/archive/twitter-ids`，离线时自动排队补传。
- **Miuix 0.9.3 UI**：基于 Jetpack Compose + HyperOS Miuix 设计语言，提供「概览 / 同步 / 设置」三页悬浮底栏，支持 AMOLED 纯黑与动态莫奈取色。
- **Android 17 包可见性适配**：通过 `SyncProvider` + `BridgeVisibility` (`DeviceProtectedStorage`) 解决 Android 11+ / Android 17 `targetSdk 36` 下模块配置与 28,000+ 归档 ID 高效共享。

## 模块共存说明

- `Re:X`：主要修改客户端本地 UI View 与布局，不改网络响应。
- `XBlocker`：拦截 `OkHttp3 / GraphQL` 并移除匹配过滤规则的条目。
- `x-likes-sync-lsposed`：仅将命中本地归档的推文 `favorited` 修正为 `true` 并按需拦截 `UnfavoriteMutation`，可安全与 `Re:X`、`XBlocker` 同时启用。

## 构建与测试

项目采用标准 Android Gradle 结构（AGP `8.13.2` · Kotlin `2.3.20` · Gradle `8.13`）：

- 推送到 `main` 分支或 `v*` Tag 会自动触发 GitHub Actions 工作流（`.github/workflows/build-apk.yml`）运行 `./gradle testReleaseUnitTest assembleRelease` 并产出 `xlikessync-apk` 构建产物。
- 本地有 Android SDK / Gradle 8.13 环境时，可直接运行：
  - 单元测试：`gradle testReleaseUnitTest`
  - 构建 Release APK：`gradle assembleRelease`
- 如通过 CI 下载未签名产物进行覆盖安装，请使用持久化签名证书（`keystore/xlikes.jks`）通过 `apksigner` 重签名后再 `adb install -r`，以保留已配置的 NAS 地址、Token 与本地归档。
