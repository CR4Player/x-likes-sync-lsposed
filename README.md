# X 永久红心同步 (`x-likes-sync-lsposed`)

面向新版 Android **X (`com.twitter.android` 12.x Jetpack Compose)** 的 LSPosed 模块，与 [`gallery-dl-manager`](https://github.com/CR4Player/gallery-dl-manager) 的「Twitter / X 永久红心同步」接口对接。

当你在 X 客户端刷到早期点赞过的推文（受限于 X 历史时间线游标/缓存显示为空心）时，模块会自动将其修正为已点赞状态，并保护这些历史归档记录不被误点取消；新点赞的推文也会自动回传到 NAS。

---

## 技术方案（为什么走 OkHttp / GraphQL 层）

新版 X（如 `12.46.1-prod.01`）已全面采用 `com.x.*` + Jetpack Compose `LazyColumn` 重构，传统的 `RecyclerView` / `TweetView` 视图树 Hook 已不再适用。本模块采用与 `XBlocker` 相同的稳定入口（**路线 A**）：

1. **Hook 入口**：反射定位并 Hook `okhttp3.internal.connection.RealCall#getResponseWithInterceptorChain$okhttp()`，不打包任何第三方 OkHttp/DexKit 依赖，体积仅 ~73 KB。
2. **补亮历史红心（`afterHookedMethod`）**：
   - 拦截 `https://api.x.com/graphql/*` 与 `https://api.twitter.com/graphql/*` 的 JSON 响应。
   - 递归遍历 JSON 对象，**仅当对象自身的 `rest_id` / `id_str` 命中本地归档集合时**，才将其 `perspective.favorited` / `legacy.favorited` 从 `false` 改为 `true`。
   - 外层推文与内嵌 `quoted_tweet_results` 严格独立判定，不会把引用推文的点赞状态串到主推文上。
3. **防误取消保护（`beforeHookedMethod`）**：
   - 记录并持久化被本模块补亮过红心的 `tweet_id`（`cacheDir/xlikes_patched.bin`）。
   - 当误触这些补亮红心触发 `UnfavoriteMutation` / `UnfavoriteTweet` 时，拦截请求并返回安全的本地 GraphQL 响应，同时弹出 Toast 提示，避免误删远端喜欢记录。
4. **新点赞自动回传**：
   - 监听 `FavoriteMutation` / `FavoriteTweet` 成功响应（HTTP 2xx），立即写入本地 `gdlm_ids.bin` 并异步 `POST /api/archive/twitter-ids`（`source: "browser"`）回传 NAS；离线时自动加入待补传队列，下次联网同步时补传。
5. **跨进程配置与索引共享**：
   - 同步逻辑运行在模块自身 App 进程内，规避目标 App 对内网明文 HTTP 的 `network_security_config` 限制以及 Android 17 `XSharedPreferences` 读取问题。
   - 通过导出 `SyncProvider`（`content://com.gdlm.xlikessync.provider`）结合 `Binder` + `ParcelFileDescriptor` 只读共享排序后的二进制索引 `gdlm_ids.bin`（`GDLM` 头 + `long[]` 二分查找），并校验调用方 UID 仅放行 `com.twitter.android`。

---

## 模块兼容性与共存

- **LSPosed 环境**：已在 **LSPosed v2.2.2 (7954) / API 102**（Android 17 / SDK 37）验证，采用原生兼容的 Xposed API 82 入口（`assets/xposed_init`）。
- **与 `XBlocker` 共存**：**无需禁用**。两者均在 `RealCall#getResponseWithInterceptorChain$okhttp()` 依次串行处理标准 `okhttp3.Response`，互不冲突。
- **与 `Re:X` 共存**：**无需禁用**。`Re:X` 负责 Compose 主题色、图标与底部操作栏布局定制，本模块仅处理网络层数据状态，零冲突。

---

## 使用方法

1. **安装与激活**
   - 安装 `xlikessync-<version>.apk`（可从 GitHub Actions Artifact / Releases 下载，或本地构建）。
   - 打开 **LSPosed 管理器** → 模块 → 启用 **X 永久红心同步** → 作用域仅勾选 **X (`com.twitter.android`)**。
2. **配置 NAS 同步**
   - 打开桌面上的 **「X 永久红心同步」** App。
   - 填写 `gallery-dl-manager` 地址（例如 `http://192.168.1.10:8766`）与同步 Token（在 `gallery-dl-manager` 网页端的 Twitter 同步设置中获取）。
   - 点击 **保存配置** → **立即同步**（也支持直接导入 X 官方存档中的 `like.js`）。
3. **重启 X 生效**
   - 在模块内点击 **强停重启 X**（或手动划掉 X 重开）。

---

## 构建方式

本项目采用无 Gradle 轻量构建链（`aapt2 -> javac -> d8 -> merge -> zipalign -> apksigner`）。

### GitHub Actions 自动构建

推送到 `main` 分支或打 `v*` 标签会自动触发 `.github/workflows/build-apk.yml` 构建 APK 并上传 Artifact（打 `v*` 标签时自动创建 GitHub Release）。

如需使用固定签名证书覆盖安装，可在仓库 **Settings → Secrets and variables → Actions** 中配置以下 Secrets（未配置时 CI 会生成临时签名证书）：

| Secret 名称 | 说明 |
| --- | --- |
| `KEYSTORE_BASE64` | `.jks` 签名证书的 Base64 编码 |
| `KEYSTORE_PASS` | Keystore 密码 |
| `KEY_ALIAS` | Key 别名 |
| `KEY_PASS` | Key 密码 |

### 本地构建

- **Linux / macOS**：
  ```bash
  chmod +x module/build.sh
  bash module/build.sh
  ```
- **Windows (PowerShell)**：
  ```powershell
  cd module
  pwsh -NoProfile -File .\build.ps1
  ```

---

## 排查日志

通过 `adb` 查看 X 进程内的模块日志：

```sh
adb shell 'su -c "f=$(ls -t /data/adb/lspd/log/modules_*.log | head -1); grep -a XLikesSync \"$f\""'
```
