# GitHub 更新管理器（Android）

> 面向国内网络环境的 Android 端 GitHub 开源应用更新管理器：扫描本机已装应用，绑定 GitHub 仓库，自动检查 Release，多镜像竞速下载并校验签名后调起系统安装。

[![Platform](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4.20-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![Version](https://img.shields.io/badge/Version-1.0.0-blue)](https://github.com/JiongCube/Android-Git-Updater/releases)
[![Min SDK](https://img.shields.io/badge/minSdk-26-important)](https://developer.android.com)

---

## 目录

- [功能特性](#功能特性)
- [下载与安装](#下载与安装)
- [OAuth 登录配置教程](#oauth-登录配置教程)
- [使用指南](#使用指南)
- [权限说明](#权限说明)
- [技术栈与项目结构](#技术栈与项目结构)
- [构建与测试](#构建与测试)
- [隐私与安全](#隐私与安全)
- [常见问题](#常见问题)
- [参考与致谢](#参考与致谢)

---

## 功能特性

### 应用更新管理

- **扫描本机应用**：列出已安装的非系统应用（名称、包名、`versionName`、`versionCode`、签名指纹、图标），无需手动输入包名。
- **绑定 GitHub 仓库**：支持 `owner/repo`、`@owner/repo`、完整 GitHub 链接；选择应用后可按应用名自动反查可能的仓库；也可只「关注仓库」而不绑定本机应用。
- **Release 检查**：自动区分正式版 / 预发布版（每个应用可单独开关预发布通道），支持跳过某个版本（后续新版本仍会提醒，可随时取消）。
- **单应用检查**：首页每张应用卡片都带有刷新按钮与「检查更新」操作，只强制刷新该仓库 Releases，不影响其他应用。
- **缓存优先 + 渐进刷新**：打开应用先展示本地缓存，再并发检查各仓库（最多 3 个并发），每完成一个立即更新界面；网络失败时保留缓存内容并标注失败原因。
- **更新时间**：首页、设置页与详情页展示「上次检查时间」，所有检查结果持久化。
- **全部下载**：一键下载当前全部可更新应用；下载队列最多同时进行 2 个任务，其余排队。
- **下载持久化与断点续传**：下载任务落库，进程被杀或重启后自动恢复未完成任务；支持暂停、继续、取消、失败重试。
- **版本变更历史**：检测本机已绑定应用的版本变化（无论通过本应用、其他商店或手动安装），记录旧版本 → 新版本、时间与来源。
- **下载历史与回滚**：自动归档每次下载的 APK（版本、大小、SHA-256、路径），支持重新校验并安装或降级回滚。
- **自更新（OTA）**：设置 → 关于与更新可检查应用自身新版本，经镜像下载、SHA-256 与签名校验后安装。

### 安装安全

- 下载完成后解析 APK：**包名必须与绑定应用一致**，否则阻止安装。
- **签名指纹校验**：首次记录应用的签名 SHA-256，之后每次下载 / 安装前比对；指纹不一致直接阻止安装，防止镜像或第三方重打包篡改。
- `versionCode` 校验：低于本机版本时提示先卸载（并说明会丢失应用数据），不会盲目覆盖。
- 可选 SHA-256 摘要校验（Release 提供 digest 时自动启用）。
- **Shizuku 静默安装（实验性）**：已安装并授权 Shizuku 时可优先静默安装（`pm install-create / install-write / install-commit`），任一步失败自动回退系统安装器；默认关闭，设置中可启用。
- 下载前 / 安装前预检：展示文件大小、SHA-256、签名指纹、目标版本与当前版本升降关系，以及风险提示。
- APK 详情预检：列出权限（按保护级别分类）、导出的四大组件、原生 ABI、minSdk / targetSdk、debuggable 标记。

### 针对国内网络的优化

- **三类镜像独立配置**：API / 网页 / Release 资产分别管理，内置 `gh-proxy.com`、`gh-proxy.org`、`ghproxy.vip`、`ghproxy.net`、`ghfast.top` 等加速线路，并支持自定义模板（`{url}` 占位）。
- **API 请求对冲（Hedged Requests）**：首选端点超过 800ms 未返回时，自动并行启动下一个镜像竞速，取最先成功的结果并取消其余请求；官方 API 认证失败或触发限额时直接结束，不产生无效请求。
- **多镜像并发测速选路**：下载前对候选地址并行发起 `Range: bytes=0-0` 探测，按首包延迟排序，最快线路优先；失败自动切换下一个地址。
- **一键测速排序**：设置 → 多镜像管理可测试官方与全部镜像延迟，自动重排优先级，并在每个镜像行内直接显示延迟。
- **认证令牌隔离**：`PAT` / OAuth 令牌只发送给 GitHub 官方 `api.github.com`，**绝不会发送给第三方加速镜像**。
- **连接复用与 HTTP/2**：复用连接池与 HTTP/2 多路复用，减少高延迟链路上的握手开销；失败自动重试与镜像降级。
- **缓存与 ETag**：Release 列表使用 `ETag / If-None-Match` + TTL，304 时复用缓存，节省 API 额度；单个 Release 缓存拆表存储，避免超大更新日志导致 SQLite `CursorWindow` 崩溃。
- **仅 Wi-Fi 下载**：移动数据下拒绝启动下载并提示，避免消耗流量。

### 发现、推荐与更新内容

- **首页「为你推荐」**：横向卡片展示热门 Android 开源仓库，可「换一批」，点击进入仓库浏览。
- **发现页**：内置 6 个榜单（热门 Android、近期更新、新星崛起、最新收录、Kotlin 应用、F-Droid）与 8 个分类筛选，支持关键词搜索与分页。
- **仓库浏览**：概览 / README / Releases / Forks / Contributors / Issues 页签；README 使用 Markwon 渲染 Markdown；Issues 支持状态、类型、关键词筛选，Forks 支持搜索与排序。
- **Komi 风格更新内容弹层**：首页卡片与版本时间线点击「更新内容」弹出底部面板，展示应用名、版本迁移、发布时间、附件信息、可滚动的 Markdown 更新日志，以及下载 / 详情 / 仓库 / 跳过等操作。
- **单独检测仓库**：输入任意仓库地址即可拉取最新 Release 与匹配附件，不写入关注列表；如果已绑定本机应用，会同时对比当前版本并给出结论。
- **版本时间线与更新日志对比**：稳定版 / 预发布版区分展示，支持与上一版本更新日志做行级 `+ 新增 / − 删除` 对比。
- **我的收藏**：收藏仓库，支持备注与分组标签。

### 翻译

- **多引擎翻译**：Azure AI Translator、Google Cloud Translation（v2）、任意 LibreTranslate 协议自定义端点、离线神经翻译（Opus-MT）、词表插件、ML Kit 占位（按配置自动降级）。
- **译文持久缓存**：以「原文内容 SHA-256 + 目标语言 + 引擎」为键缓存，相同内容（即使来自不同 Release）再次出现时直接复用，不联网、不消耗翻译额度。
- **Markdown 结构保留**：代码块原样保留，长文本按段落分块翻译。
- **离线神经翻译（Opus-MT en→zh，可选）**：端侧推理、零联网、零 GMS。模型为 Helsinki-NLP `opus-mt-en-zh` 的 ONNX 量化版（encoder + decoder + Unigram 分词器，合计约 114 MB），经 `onnxruntime` 在本机运行，译文自然度显著优于词表插件；从「设置 → 多途径翻译」一键下载（国内优先 `hf-mirror.com`，失败自动回退官方直连，带进度与取消、字节精确校验），未下载时自动降级到词表插件，功能不中断。
- **离线词表插件（独立 APK，可选）**：不声明 `INTERNET` 权限、零网络、零 GMS。内置 1000 余条更新日志术语/短语、常见句式模板与中文语序调整，保留 Markdown、代码块、链接、版本号与 issue 编号。

### 其他

- **后台定时检查（WorkManager）**：支持 1 / 3 / 6 / 12 / 24 小时间隔，联网约束；发现更新时发送系统通知（BigText 列出应用与版本），点击回到应用。
- **通知免打扰时段**：可设置免打扰起止时间，时段内仍检查并记录日志，但不发通知。
- **桌面小组件 + 快捷设置磁贴**：展示待更新数量与上次检查时间，点按打开应用；磁贴在有更新时高亮。
- **权限自动引导**：首次进入自动弹窗说明通知、安装未知应用、读取已安装应用列表三项权限，返回页面自动刷新状态。
- **主题与性能**：默认「清爽无玻璃」主题（纯色卡片、无实时模糊，滚动更流畅）；可切换 iOS 液态玻璃（Android 13+ 使用 Haze 2 AGSL 折射 / 色散 / 高光）、OriginOS 透亮、深色磨砂、省电纯色等预设。
- **动画与布局**：页面转场、按钮按压缩放、列表项动画、详情卡片展开动画；横向筛选统一使用 `FlowRow` 自动换行，避免滑到一半被截断。
- **备份与迁移**：JSON 导出 / 导入（不含任何密钥），支持保存到文件与从文件导入；兼容导入 Obtainium 配置生成 Asset 匹配规则。
- **镜像配置分享**：一键复制 / 粘贴导入镜像配置 JSON。
- **缓存与日志中心**：分类查看与清理 Release 缓存、译文缓存、下载文件、下载历史、签名库、跳过记录；运行日志环形缓冲 + 文件持久化，可在应用内查看 / 复制 / 清空（不记录任何密钥）。

---

## 下载与安装

从 [Releases](https://github.com/JiongCube/Android-Git-Updater/releases) 下载最新产物：

| 文件 | 说明 |
| --- | --- |
| `github-update-manager-<版本>-debug.apk` | 主应用（必须安装） |
| `github-update-manager-offline-translate-plugin-<版本>-debug.apk` | 离线翻译插件（可选；不安装不影响主应用） |

> APK 构建产物仅通过 **Releases 附件**发布，不再提交到源码仓库（`dist/` 目录已加入 `.gitignore`）。如需历史版本，请前往 Releases 页面查找对应附件。

- 系统要求：Android 8.0+（API 26+），推荐 Android 13+ 以获得完整液态玻璃效果。
- 安装后请按引导授予通知、安装未知应用权限，并允许读取已安装应用列表。
- 当前为 debug 签名构建，适合侧载测试与个人使用；如自行构建 release，请配置自己的签名。

---

## OAuth 登录配置教程

应用同时支持 **GitHub 应用（GitHub App，推荐）** 与 **OAuth App** 的 Device Flow（设备码流程）：不需要 `Client Secret`，也不需要配置回调地址接收验证码。你只需要在 GitHub 创建应用、启用设备流，然后把 **Client ID** 填进应用即可。

### 方式一：GitHub 应用（推荐，对应新版「创建 GitHub 应用」页面）

1. 打开 <https://github.com/settings/apps/new>（GitHub **Settings → Developer settings → GitHub Apps → New GitHub App**）。
2. 按下表逐项填写：

   | 页面字段 | 填写内容 |
   | --- | --- |
   | GitHub 应用名称 `*` | 任意**不以 `GitHub` 开头、不含 GitHub 商标**的名称，例如 `ReleaseRadar`（备选：`RepoPulse`、`Updraft`、`ReleaseLens`；被占用就加数字或后缀） |
   | 描述 | 可留空或随意填写 |
   | 首页网址 `*` | `https://github.com/JiongCube/Android-Git-Updater` |
   | 识别和授权用户 → 重定向 URI | **留空**（设备流不使用回调；若页面强制必填，填 `http://localhost`） |
   | 允许通配符匹配 | 不勾选 |
   | 用户授权令牌过期 | 保持勾选即可（推荐；应用会自动用刷新令牌续期）；取消勾选则获得不过期的长期令牌 |
   | 安装过程中请求用户授权（OAuth） | 不勾选 |
   | 启用设备流 | **必须勾选** |
   | 安装后 → 设置网址 | 留空 |
   | Webhook → 活动 | **取消勾选**（否则 Webhook URL 会变为必填，本应用不需要 Webhook） |
   | Webhook URL / 秘密 | 保持留空 |
   | 权限 → 存储库权限 | 展开后把「内容 / Contents」设为 **只读**；需要使用应用内 Issues 页签再把「议题 / Issues」设为 **只读**；「元数据 / Metadata」会自动为只读 |
   | 权限 → 账户 / 组织 / 企业权限 | 不需要设置 |
   | 订阅活动 | 全部不勾选 |
   | 这个 GitHub 应用可以安装在哪里 | 选择 **仅此账户**（推荐） |

3. 点击 **创建 GitHub 应用**。
4. 创建后进入该应用的设置页，复制 **客户端 ID（Client ID）**（通常以 `Iv23li` 等开头）。**不要生成或保存 Client Secret**，也不需要把应用安装到仓库；设备流不需要 Secret。
5. 打开 App → **设置 → GitHub 认证**，把 Client ID 粘贴到 OAuth 输入框，点击 **OAuth 一键登录**。
6. 应用会显示形如 `XXXX-XXXX` 的 **验证码** 并自动轮询授权状态：
   - 点击 **打开授权页**（跳转 GitHub 设备授权页），或手动打开 <https://github.com/login/device>；
   - 点击 **复制验证码** 后粘贴并继续；
   - 登录 GitHub 账号并点击 **Authorize** 授权。
7. 回到应用后会自动完成登录，状态变为「已通过 OAuth 登录」。

> 说明：GitHub 应用的权限由注册页设置的细粒度权限决定，不再通过 `scope` 申请；如果之后修改了权限，可能需要在 GitHub 的 **Settings → Applications** 中重新批准该应用。读取私有仓库仍建议使用 PAT，细粒度 PAT 只需给目标仓库 `Contents: Read-only`。

### 方式二：OAuth App（经典页面）

1. GitHub **Settings → Developer settings → OAuth Apps → New OAuth App**（<https://github.com/settings/developers>）。
2. 填写 Application name（如 `ReleaseRadar`，同样不要以 `GitHub` 开头）、Homepage URL（如仓库地址）、Authorization callback URL 填 `http://localhost`，点击 **Register application**。
3. 进入应用详情页，勾选 **Enable Device Flow** 并点击 **Update application** 保存。
4. 复制页面上的 **Client ID**（如 `Ov23li...` / `Iv1...`），粘贴到应用内登录即可。
5. 如果该 OAuth App 开启了访问令牌过期，刷新令牌需要 `Client Secret`，本应用不保存 Secret；遇到这种情况建议直接使用上面的 GitHub 应用，或关闭 OAuth App 的令牌过期。

### 令牌过期与自动续期

- GitHub 应用默认访问令牌有效期 **8 小时**，刷新令牌 **6 个月**；应用会在访问令牌过期前 **5 分钟**自动续期，并在收到 401 时强制刷新重试一次，无需手动操作。
- 若刷新令牌失效或被撤销，应用会清除本地 OAuth 会话并回退匿名访问，重新点击「OAuth 一键登录」即可。
- 若创建时取消勾选「用户授权令牌过期」，则直接使用长期访问令牌。
- 令牌（访问令牌、刷新令牌、Client ID）保存于 Android Keystore 加密存储，不写入日志、JSON 备份或系统备份，且只发送给 `api.github.com`。
- 设备码默认 15 分钟有效；过期或被拒绝授权后重新发起即可。
- 官方文档：[GitHub App 设备流](https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/generating-a-user-access-token-for-a-github-app)、[OAuth App 设备流](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps#device-flow)。

### 备选：使用 PAT

1. 打开 <https://github.com/settings/personal-access-tokens>（Fine-grained tokens）或 <https://github.com/settings/tokens>（Classic）。
2. 公开仓库只读场景：Fine-grained token 无需选择仓库权限即可读取公开信息；Classic token 可直接生成（不勾选任何 scope）。
3. 复制以 `ghp_` 或 `github_pat_` 开头的令牌，粘贴到 **设置 → GitHub 认证 → PAT** 输入框并保存。

---

## 使用指南

### 1. 首次授权

首次打开应用会弹出权限引导，包含三项：

1. **通知权限**：后台检查发现更新时发送通知（Android 13+ 需要运行时授权）。
2. **安装未知应用**：下载 APK 后调起系统安装器。
3. **读取已安装应用列表**：扫描本机应用名称、版本与签名（`QUERY_ALL_PACKAGES`，安装时授予）。

返回应用后状态会自动刷新；也可以在「设置 → 权限」中随时重新授权。

### 2. 绑定应用

1. 首页点击「添加应用」或摘要卡片的绑定入口。
2. 选择本机已安装应用，应用会自动按名称反查可能的仓库；也可手动输入 `owner/repo` 或 GitHub 链接。
3. 可选择「包含预发布版本」；保存后首页立即展示最新 Release 状态。
4. 只想跟踪仓库而不绑定本机应用时，使用「仅关注仓库」。

### 3. 检查、下载与安装

- 首页顶部刷新按钮检查全部应用；应用卡片右上角刷新图标或「检查更新」只检查当前应用。
- 可更新卡片提供「下载更新 / 下载预发布版」；「更新内容」打开 Komi 风格更新日志弹层；「版本详情」进入完整版本时间线。
- 下载完成后自动进行 APK 校验，通过后点击安装；签名不一致或包名不符会被阻止。
- 在「设置 → 关于与更新」中可检查并更新应用自身。

### 4. 多镜像与测速

- 设置 → **多镜像管理**：查看 API / 网页 / Release 资产三类镜像的启用状态、实测延迟与健康度。
- 点击 **测速并自动选择最快镜像** 后，将按延迟自动重排优先级，并决定每一类是否官方优先。
- 内置镜像不可用时，可自定义模板（如 `https://your-proxy.example/{url}`），`{url}` 会替换为完整 GitHub 地址；配置可通过 JSON 复制 / 导入分享。

### 5. 翻译与离线引擎

- 设置 → **多途径翻译**：选择首选引擎，填写 Azure / Google / 自定义端点配置；翻译结果自动缓存。
- 设置 → **多途径翻译 → 离线神经翻译（Opus-MT）**：点击「下载模型」联网拉取约 114 MB 的端侧神经模型（可查看百分比进度、随时取消），完成后离线翻译自动优先使用神经引擎、无需改动其他设置；「删除模型」可释放空间并回落词表插件。
- 安装独立离线插件 APK 后，可在同页看到「离线翻译插件（独立 APK）」状态，并将其设为首选或作为在线引擎失败后的离线降级。

---

## 权限说明

| 权限 | 用途 | 是否运行时申请 |
| --- | --- | --- |
| `INTERNET` | 访问 GitHub API、镜像下载、在线翻译 | 否 |
| `ACCESS_NETWORK_STATE` | 判断 Wi-Fi / 移动网络、仅 Wi-Fi 下载策略 | 否 |
| `POST_NOTIFICATIONS` | 后台检查更新通知、下载进度通知 | Android 13+ 是 |
| `REQUEST_INSTALL_PACKAGES` | 调起系统安装器安装已校验的 APK | 跳转系统授权页 |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC` | 前台下载服务，保证退到后台继续下载 | 否 |
| `QUERY_ALL_PACKAGES` | 读取已安装应用列表、版本与签名，用于更新比对 | 安装时授予（部分 OEM 需在系统设置确认） |

应用不申请存储读写权限：自定义下载目录通过系统 SAF 目录选择器授权；不申请定位、通讯录、相机等无关权限。

---

## 技术栈与项目结构

### 技术栈

| 类别 | 选型 |
| --- | --- |
| 语言 / 构建 | Kotlin 2.4.20 · Gradle 9.3.1 · AGP 9.1.0（内置 Kotlin）· KSP 2.3.16 |
| UI | Jetpack Compose（BOM 2026.09.00）· Material 3 · Navigation Compose |
| 玻璃效果 | Haze 2.0.1（`haze-glass` AGSL 实时折射 / 色散 / 高光，`haze-blur` 实时模糊，低版本自动降级） |
| Markdown | Markwon 4.6.2（tables / tasklist / strikethrough） |
| 网络 | OkHttp 4.12.0 · Retrofit 2.11.0 · kotlinx.serialization 1.8.1 |
| 存储 | Room 2.8.5 · DataStore Preferences 1.1.7 · Android Keystore（EncryptedSharedPreferences） |
| 后台 / 组件 | WorkManager 2.10.1 · AppWidget · Quick Settings Tile |
| 安装 | 系统安装器（FileProvider）· Shizuku API / Provider 13.1.5（可选静默安装） |
| 编译配置 | compileSdk 37 · targetSdk 36 · minSdk 26 · JVM 17 |

### 模块结构

| 模块 | 职责 |
| --- | --- |
| `:app` | Application、依赖容器 `AppGraph`、MainActivity、导航、后台 Worker、桌面小组件、快捷磁贴 |
| `:core:model` | 纯 Kotlin 领域模型（Release、候选更新、镜像配置、主题配置、翻译配置、仓库地址解析） |
| `:core:network` | GitHub REST 客户端、OAuth Device Flow、认证拦截器（令牌仅发官方）、ETag 缓存、镜像路由、请求对冲、测速 |
| `:core:apk` | PackageManager 扫描、APK 清单解析、签名 SHA-256、Asset 匹配打分、版本比较与更新判定 |
| `:core:storage` | Room 数据库与迁移、DataStore 设置、Keystore 密钥存储、备份导入导出 |
| `:core:download` | 流式下载（Range 续传、暂停 / 恢复、镜像竞速与故障转移、SHA-256 校验）、下载服务、Shizuku / 系统安装 |
| `:core:translate` | 翻译引擎抽象、Azure / Google / LibreTranslate 实现、Opus-MT 端侧神经翻译（Unigram 分词 + ONNX Runtime 推理 + 模型下载）、离线插件客户端、按内容哈希缓存与降级链 |
| `:ui:theme` | 主题引擎、Haze 玻璃组件、Markwon 渲染、Komi 风格更新内容弹层、格式化工具 |
| `:feature:home` | 首页：汇总、推荐、筛选搜索、应用卡片、单应用检查、批量下载、绑定弹窗、下载历史、收藏、版本变更 |
| `:feature:detail` | 版本时间线、下载前预检、Markdown 更新日志、翻译与差异对比 |
| `:feature:repo` | 仓库浏览（概览 / README / Releases / Forks / Contributors / Issues）与发现页 |
| `:feature:settings` | 主题、GitHub 认证（PAT / OAuth）、权限、Shizuku、多镜像、翻译、缓存、日志、数据备份、自更新 |
| `:plugin:offline-translate` | 独立离线翻译插件 APK（无 INTERNET 权限，通过 Messenger 协议与主应用通信） |

---

## 构建与测试

环境要求：JDK 17+、Android SDK Platform 37 与 Build-Tools 37.0.0，设置 `ANDROID_HOME`（或在 `local.properties` 写入 `sdk.dir`）。

```bash
export ANDROID_HOME=/opt/android-sdk   # 按本机 SDK 路径修改

# 主应用 debug APK
./gradlew :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk

# 可选离线翻译插件 APK
./gradlew :plugin:offline-translate:assembleDebug
# 产物：plugin/offline-translate/build/outputs/apk/debug/offline-translate-debug.apk

# 单元测试
./gradlew :core:model:test :core:apk:testDebugUnitTest :plugin:offline-translate:testDebugUnitTest
```

> 首次构建需联网下载 Gradle 依赖；如使用代理或镜像源，请在 `~/.gradle/init.gradle` 或 `gradle.properties` 中自行配置。

---

## 隐私与安全

- **无账号体系、无遥测、无广告**：应用不收集、不上传任何用户数据。
- **密钥本地加密**：PAT、OAuth 令牌、翻译服务 API Key 保存在 Android Keystore 加密的 `EncryptedSharedPreferences` 中，不进入日志、JSON 导出与系统备份。
- **令牌最小暴露**：认证头仅附加到 `api.github.com`；所有第三方镜像请求均不携带任何令牌。
- **签名是安全底线**：镜像或下载链路受到篡改时，APK 签名指纹 / SHA-256 校验会阻止安装。
- **明文备份可导可控**：JSON 备份仅包含应用绑定、关注仓库、收藏、规则与设置，不包含任何密钥，由用户主动选择保存位置。
- **第三方镜像声明**：内置镜像均为第三方公共服务，可用性与稳定性不受本应用控制；可在设置中随时停用或替换为自建镜像。

---

## 常见问题

<details>
<summary><b>OAuth 登录提示 device_flow_disabled 或拿不到设备码？</b></summary>

回到 GitHub 应用/OAuth App 设置页，确认已勾选 **启用设备流 / Enable Device Flow** 并保存；修改后稍等片刻再重试。Client ID 需要完整复制（GitHub 应用常以 `Iv23li` 开头，格式不限）。
</details>

<details>
<summary><b>提示 401 / 403 或 API 限额？</b></summary>

匿名访问限制为 60 次/小时。请配置 PAT 或 OAuth 登录（5000 次/小时）。若 PAT 返回 401，检查令牌是否过期、是否完整；私有仓库需要 PAT 且具备对应权限。若 GitHub 应用返回 403，检查应用设置里是否授予了「内容 / Contents」只读（以及「议题 / Issues」只读），修改权限后到 GitHub **Settings → Applications** 重新批准；OAuth 令牌过期会自动续期，刷新令牌失效时重新登录即可。
</details>

<details>
<summary><b>下载完成但无法安装？</b></summary>

1. 确认已授予「安装未知应用」权限；
2. 若提示签名不一致或包名不符，说明 APK 与本机已装版本不匹配，应用会阻止安装，请确认下载源与仓库；
3. 若目标 `versionCode` 低于本机版本，需要先卸载旧版本（会丢失该应用数据）；
4. 部分 OEM 系统会二次拦截，按系统提示允许即可。
</details>

<details>
<summary><b>某些镜像下载 404 或很慢？</b></summary>

不同镜像对 API / 资产 / 网页的支持程度不同，且可能临时失效。到「设置 → 多镜像管理」执行「测速并自动选择最快镜像」，或停用不可用镜像、添加自己的代理模板；下载失败时会自动切换下一个候选地址。
</details>

<details>
<summary><b>离线翻译没有生效？</b></summary>

离线翻译有两档，按优先级自动降级：①**离线神经翻译（Opus-MT）**——需先在「设置 → 多途径翻译」下载约 114 MB 的模型，就绪后优先使用、译文更自然；②**词表插件**——安装独立插件 APK 后在「设置 → 多途径翻译」点击「重新检测插件」并启用，本质是术语 / 短语 + 句式模板翻译，适合更新日志，长句专业翻译建议配置在线引擎。二者都无需网络权限，未就绪时主应用回落到在线引擎或内置占位引擎。
</details>

<details>
<summary><b>为什么默认没有液态玻璃？</b></summary>

实时模糊与 AGSL 折射在部分中低端设备上会带来滚动掉帧。默认使用「清爽无玻璃」纯色主题，需要时可在「设置 → 主题与玻璃」切换预设或开启液态玻璃；Android 13+ 可获得完整折射 / 色散效果。
</details>

<details>
<summary><b>后台检查不按时执行？</b></summary>

后台检查基于 WorkManager，受系统省电策略与 OEM 自启动管理影响（尤其是 Android 16 与部分国产 ROM）。可在系统设置中将本应用设为「不限制电池」并允许自启动；也可随时在应用内手动刷新。
</details>

---

## 参考与致谢

- [Obtainium](https://github.com/ImranR98/Obtainium)：应用更新来源管理与配置格式思路参考（本项目为独立 Kotlin 实现，未复制其 GPL-3.0 代码）。
- [Komi Store](https://github.com/komi-store)：首页推荐与更新内容界面的产品思路启发。
- [Haze](https://github.com/chrisbanes/haze)：Android 实时模糊与 AGSL 液态玻璃效果库。
- [Markwon](https://github.com/noties/Markwon)：Android Markdown 渲染。
- [Shizuku](https://github.com/RikkaApps/Shizuku)：免 Root 的 ADB 权限调用能力。
- [OkHttp](https://square.github.io/okhttp/) / [Retrofit](https://square.github.io/retrofit/) / [Room](https://developer.android.com/jetpack/androidx/releases/room) / [WorkManager](https://developer.android.com/topic/libraries/architecture/workmanager)。

---

<p align="center">
  本项目与 GitHub 官方无关，也不是任何第三方应用商店的官方客户端。<br/>
  使用第三方镜像下载时请自行评估风险，应用内签名校验仅作为最后一道防线。
</p>
