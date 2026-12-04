# X 永久红心同步 (`x-likes-sync-lsposed`)

面向 Android **LSPosed (API 82+)** 的 X (Twitter) 客户端模块，与 NAS 上的 `gallery-dl-manager` 归档服务配合：

- **自动补亮历史红心**：拦截 X 客户端 GraphQL 响应（`perspective.favorited` / `legacy.favorited`），按精确推文 `rest_id` / `id_str` 恢复已归档的历史点赞红心状态。
- **防误取消历史点赞**：记录本次由模块补亮的推文 ID 集合，触发 `UnfavoriteMutation` 时拦截请求防止误删远端记录。
- **新点赞实时回传 NAS**：捕获原生 `FavoriteMutation`（支持 Apollo stringified `variables` JSON）后写入本地归档并异步 `POST /api/archive/twitter-ids`，离线时自动排队补传。
- **Miuix 0.9.3 UI**：基于 Jetpack Compose + HyperOS Miuix 设计语言，提供「概览 / 同步 / 设置」三页悬浮底栏，支持 AMOLED 纯黑与动态莫奈取色。
- **Android 17 包可见性适配**：通过 `SyncProvider` + `BridgeVisibility` (`DeviceProtectedStorage`) 解决 Android 11+ / Android 17 `targetSdk 36` 下模块配置与 28,000+ 归档 ID 高效共享。
- **模块进程死了也能补亮**：hook 直接读取模块写在 `DeviceProtectedStorage` 里的 `gdlm_ids.bin` 与一份开关缓存，`SyncProvider` 只作为刷新通道；ACK 与开机/覆盖安装后自动重新授权 URI，因此不再需要让模块进程常驻后台。

## 模块共存说明

- `Re:X`：主要修改客户端本地 UI View 与布局，不改网络响应。
- `XBlocker`：拦截 `OkHttp3 / GraphQL` 并移除匹配过滤规则的条目。
- `x-likes-sync-lsposed`：仅将命中本地归档的推文 `favorited` 修正为 `true` 并按需拦截 `UnfavoriteMutation`，可安全与 `Re:X`、`XBlocker` 同时启用。

## 签名与发布

发布的 APK 默认使用仓库内 `keystore/xlikes.jks` 签名（自用签名，口令写在 `app/build.gradle.kts`
的默认分支里）。CI 只有当 `KEYSTORE_BASE64` / `KEYSTORE_PASS` / `KEY_ALIAS` / `KEY_PASS`
四个 secret **全部**配置时才改用 secret 里的密钥；缺任何一个都回退到仓库这份，避免出现
「签名配置存在但口令为空、AGP 静默产出未签名包」的情况。

已知限制：仓库里的签名是 v1（JAR signing），不是 v2/v3。本机没有 Android SDK，
`apksigner` 与 `zipalign` 不可用，而 R8 缩包后包里仍有 `lib/*/libandroidx.graphics.path.so`，
`jarsigner` 又会打乱 zipalign 的页对齐，导致设了 `extractNativeLibs=false` 的包在安装时报
`Failed to extract native libraries, res=-2`，真机上装不上。

注意签名方案的差异：`jarsigner` 只能写 v1（JAR）签名，而 Android 在收集证书时会直接拒绝
这份包（`Failed to collect certificates ... Attempt to get length of null array`）；AGP 用
`apksigner` 写出的是 v2/v3 签名，可以正常安装。实测同一个 APK：CI 产物 `adb install` 成功，
本地 `jarsigner` 重签的版本被拒。所以本地只做源码校验与 javac 静态检查，装机一律用 CI 的产物。

因此 `app/build.gradle.kts` 里显式写了 `packaging { jniLibs { useLegacyPackaging = true } }`，
让 native 库走「安装时解压」的路径，不依赖 APK 内的页对齐。等有 Android SDK 的机器可用时，
可以换成未解压式打包（`useLegacyPackaging = false`），那样启动更快。

## 后台与存活

X 的进程一启动，hook 就会接管，此时不依赖模块进程：

1. **冷启动即生效**：`HookRuntime.init()` 在安装 hook 之前先读 `DeviceProtectedStorage` 里的 `gdlm_ids.bin` 和 `xlikes_settings.properties`，所以第一个 GraphQL 响应就能被正确补亮。
2. **30 秒 provider 轮询**：`SyncProvider` 仍负责触发 NAS 同步、写回 `gdlm_ids.bin` 并递增版本号；它答不上来（模块被冻结或 force-stop）时，hook 退回到文件镜像并保持最后一次已知开关。
3. **10 秒镜像兜底**：provider 不可达期间，hook 用 `stat` + 内容比对判断 `gdlm_ids.bin` 是否变化，变化才重读，开销可以忽略。
4. **不需要 root**：整条链路只读模块自己的 `DeviceProtectedStorage`，没有 daemon、没有 `su`、没有常驻 service。HyperOS 把模块进程杀掉不会影响补亮，只会推迟下一次 NAS 同步，直到模块进程重新被拉起（打开设置页或 X 触发 provider 时）。
5. **别 force-stop 模块**：force-stop 会把 ContentProvider 一起停掉，NAS 同步随之停摆，直到下次打开设置页。想让同步长期不被打断，用系统的「锁定后台 / 自启动」即可，不需要 root。

## 设置页的刷新策略

设置页是**只读快照**，不做定时轮询，也没有下拉刷新：

1. 首次进入时读一次 `xlikes_stats.xml`、`gdlm_ids.bin` 与 `xlikes_history.json`。
2. 从后台切回前台（`ON_RESUME`）时再读一次。这一条是必需的：同步器跑在自己的单线程 executor 上，从设置页发起的同步会在页面退出后继续执行并把结果写进历史文件。
3. 页面内的操作（改设置、测连接、立即同步、刷新档案、清空历史）各自在完成时刷新一次。

X 进程内的计数器（扫描 / 补亮 / 防误删 / 回传）在设置页停留期间不会变化——它们只由 hook 在 X 进程里推进，而 X 与设置页互斥。因此下拉刷新、定时轮询和顶栏刷新按钮都没有意义，已移除。

## 滚动回弹

Miuix 默认的回弹可以让列表离开原位最多三分之一屏高，短列表被拉一下就跑得很远。设置页里的滚动不再越界：拖动到列表尽头后页面主体纵向拉伸，松手用弹簧收回，横向翻页不受影响（纵向的越界量由页面吃掉，横向的仍然交给 pager）。

- 拉伸只作用于顶栏与底栏之间的页面主体，两条栏固定不动；否则整窗一起位移，像是从机身里脱出来。
- 拉伸的进度以手指累计拖动的距离为准，回弹动画缩短的也是这个距离。上一轮回弹没结束就再次按下时，动画就地停下、从当前长度接着拉，不会先跳回原长再拉长。

## 历史页

- 三个分页（补亮 / 防误删 / 回传）的胶囊里直接带条数，标签本身就是筛选器；没有「全部」页，因为每条记录只可能属于其中一类。
- 行内第一行是这条推本身：hook 在改写红心时顺手抄下的正文，单行显示、超出用省略号截断；纯图片 / 纯视频的推没有正文，直接显示 `[图片]` / `[视频]`，一眼就能认出是哪条。没有正文可用的旧记录显示「未采集到正文」。
- 每行固定三行高：正文两行（`minLines = 2`，一行字的推也占满两行）、账号一行。左侧只有正文是 15sp，账号 11sp 与右侧时间同字号，视觉重心始终落在正文上。
- 右侧自上而下三件：胶囊（次数或回传结果）、推文发布时间、记录写入时间；最后一行与左侧账号同一行、底部对齐，所以正文换行不会把右侧排布带歪。
- 胶囊按页区分：补亮为 `补全 N 次`（灰）、防误删为 `阻止 N 次`（琥珀）、回传为 `已回传` / `已拒绝` / `回传失败`（不带次数，一条推只会回传一次）。
- 两个时间都带年份（`yyyy-MM-dd HH:mm`）且用等宽字体，否则同一屏里上下两行的数字会参差。补全的对象正是往年的旧推，没有年份的日期没有意义。
- 行与行之间有一条左右各缩进 16dp 的 1dp 分隔线，避免上一行的账号和下一行的正文被看成一块。
- 同一条推的正文、作者、发布时间只抓一次：`TweetMeta.isComplete()` 判定齐全后，后续响应不再覆盖，也不会因为某次响应只带作者就把已存的正文冲掉。
- 正文与作者随记录一起通过 `put_tweet_meta` 传给模块存档（`xlikes_tweet_meta.json`，上限 2000 条），只用于历史页展示；补亮本身仍然只依赖 ID。
- GraphQL operation 名（如 `UserProfileOriginalsTimelineQuery`）仍然写进存储的 `detail` 里供排查，但不再显示——它只反映这条红心是在哪个时间线被补的，对使用者没有意义。
- **保留条数与清空入口移到了设置页**（「历史记录」一节），默认 300 条，可选 100–2000 条；调小后下一次读取即裁掉最早记录，不影响 NAS 归档。

## 构建与测试

项目采用标准 Android Gradle 结构（AGP `8.13.2` · Kotlin `2.3.20` · Gradle `8.13`）：

- 推送到 `main` 分支或 `v*` Tag 会自动触发 GitHub Actions 工作流（`.github/workflows/build-apk.yml`）运行 `./gradle testReleaseUnitTest assembleRelease` 并产出 `xlikessync-apk` 构建产物。
- 本地有 Android SDK / Gradle 8.13 环境时，可直接运行：
  - 单元测试：`gradle testReleaseUnitTest`
  - 构建 Release APK：`gradle assembleRelease`
- 如通过 CI 下载未签名产物进行覆盖安装，请使用持久化签名证书（`keystore/xlikes.jks`）通过 `apksigner` 重签名后再 `adb install -r`，以保留已配置的 NAS 地址、Token 与本地归档。
