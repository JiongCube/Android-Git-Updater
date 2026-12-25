# GitHub 更新管理器（Android）

面向国内网络环境的 Android 端 GitHub 更新管理器：扫描本机已安装 APP 与版本，绑定 GitHub 仓库，校验 Release 更新，多镜像下载稳定版 / 预发布版 / 旧版，直接调起系统安装器；附带 GitHub 仓库浏览、多途径翻译、本地收藏与记录。

- 规格基线：`GitHub更新管理器-开发方案.md`（2026-12-24 汇总定稿）
- 工具链：Gradle `9.3.1` / AGP `9.1.0`（内置 Kotlin）/ Kotlin `2.4.20` / KSP `2.3.16` / Compose BOM `2026.09.00` / compileSdk `37`（需 Android SDK Platform 37.0 + Build-Tools 37.0.0）
- 当前版本：`0.11.0-p10`（主应用，versionCode 12）+ `1.0.0`（可选离线翻译插件 APK）（`minSdk 26` / `targetSdk 36`，Kotlin 2.1.20 + Compose 1.8.2 / BOM 2025.05.01）
- 玻璃渲染：Haze `2.0.1`（`haze-glass` / `haze-blur`；Android 13+ 使用 AGSL RuntimeShader 实时折射、色散与 Glass 材质，Android 12 使用实时模糊）
- Markdown：Markwon `4.6.2`（core / ext-tables / ext-tasklist / ext-strikethrough）
- 包名：`com.github.updatemanager`

## 构建

```bash
export ANDROID_HOME=/opt/android-sdk   # 或修改 local.properties 的 sdk.dir
./gradlew :app:assembleDebug
./gradlew :core:model:test :core:apk:testDebugUnitTest
```

产物：`app/build/outputs/apk/debug/app-debug.apk`，以及便于分发的 `dist/github-update-manager-0.11.0-p10-debug.apk`。
可选离线翻译插件（独立模块 `plugin:offline-translate`）：`./gradlew :plugin:offline-translate:assembleDebug` → `dist/github-update-manager-offline-translate-plugin-1.0.0-debug.apk`。

## 0.11.0-p10 新增

### 默认「清爽无玻璃」主题 + 性能优化
- 新增 `GlassTier.NONE` 与默认预设「清爽无玻璃（默认）」：纯色背景、纯色卡片 + 轻描边、无背景模糊 / 无 AGSL 折射 / 无光斑，开屏与滚动更流畅；需要液态玻璃时可在设置切换 iOS 液态玻璃 / OriginOS / 深色磨砂等预设，或单独打开「启用液态玻璃」开关。
- 旧版本默认（iOS 液态玻璃）用户升级后一次性自动迁移到新默认主题（用户主动选择的其他预设保持不变）；背景在 NONE 档下不渲染 4 枚大模糊光斑，也不采样 hazeSource。
- UI 动画：页面导航加入淡入 + 轻微滑动转场；GlassButton 按压缩放动画；详情页卡片展开/收起 `animateContentSize`；首页与详情列表项 `animateItem`；滚动列表顶部 18dp 渐隐遮罩。

### 界面布局修复（滑动框不再被截断）
- 所有横向滚动的芯片/按钮行（发现页榜单与分类、Issues/Forks 筛选、设置页预设/引擎/间隔/免打扰时段、收藏编辑建议、仓库 topics 等）改为 `FlowRow` 自动换行，不再出现边缘被裁切。
- 首页顶栏操作图标由 5 个收拢为「刷新 + 设置 + 更多菜单（发现仓库 / 下载历史 / 我的收藏 / 应用版本变更 / 单独检测仓库）」，标题与副标题不再被挤成「更新…」「2 个已绑…」。
- 仓库浏览页签由可滚动 `ScrollableTabRow` 改为自动换行的按钮组，避免页签被截断；首页 / 详情页卡片操作行改为可换行布局。

### 检查更新不阻塞 + 缓存优先展示
- 打开应用立即用本地 Release 缓存渲染已绑定应用（不等待网络），随后逐个仓库联网检查并**每完成一个就更新界面**；当前检查进度显示为「正在检查 x/y：仓库名」。
- 检查期间可正常浏览缓存内容、打开详情、绑定/解绑、切换筛选；单个仓库网络失败时保留其缓存内容并附加「刷新失败」提示，不再整块清空。
- 首页新增状态筛选（全部 / 可更新 / 已跳过 / 仅关注 / 其他，带计数）、搜索（应用名 / 包名 / 仓库）与「全部下载」批量下载入口。

### 上次检查时间 / 更新时间
- 首页 Summary 显示「上次检查：MM-dd HH:mm · 已绑定 N 个应用」，检查中显示实时进度；详情页头部显示「上次检查」；设置页检查与通知区块也显示上次检查时间；后台定时检查完成后同样写入。
- 全部检查结束后写入 DataStore（持久化），重启应用后仍保留。

### 测速页直接显示延迟
- 设置 → 多镜像管理：顶部展示「官方直连」当前延迟 / 失败 / 未测速与「当前优先 / 当前靠后」状态；每个镜像行内直接显示「延迟：xxx ms / 失败 / 未测速」（优先取最近一次测速结果，其次取最近请求的健康度延迟），无需翻看结果列表。

### Komi Store 风格推荐与更新内容界面
- 首页新增「为你推荐」横向卡片区：展示热门 Android 开源仓库（全名、简介、★ 数、语言、topics），点击进入仓库浏览；支持「换一批」切换分页；加载失败不影响首页其他内容。
- 新增 `ReleaseNotesSheet` 底部弹层（Komi 风格更新内容界面）：应用名 / 仓库、版本迁移大字（旧 → 新）、稳定/预发布标签、发布时间与安装包信息、可滚动 Markdown 更新日志、底部「下载更新 / 版本详情 / 仓库 / 跳过此版本 / 关闭」。首页卡片「更新内容」与版本时间线「更新内容」均使用该弹层；详情页弹层内还支持「翻译为中文 / 清除译文」。

### 安装结果回执 + 下载任务持久化 + 下载策略
- AppGraph 注册系统包广播（`PACKAGE_ADDED / REPLACED / REMOVED`）：检测到已绑定应用版本变化时自动写入版本变更历史（来源 `install`）、刷新绑定快照与签名指纹、通知首页自动刷新与小组件/磁贴更新。
- 新增 Room 表 `download_tasks`（数据库 v5→v6 迁移）：入队/继续时持久化任务（URL 列表、SHA-256 等），完成/失败/取消/暂停时移除；应用启动时自动恢复上次进程被杀时未完成的任务并断点续传。
- 下载并发上限 2（其余排队）；新增「仅 Wi-Fi 下载」开关（移动数据下会直接失败并提示，不消耗流量）。

### 通知免打扰时段
- 设置 → 检查与通知新增「通知免打扰时段」（开始/结束小时可选，默认 22:00–08:00）：时段内后台检查仍会执行并记录日志，但不会弹出更新通知。

## 0.10.0-p9 新增

### 修复：版本时间线「Row too big to fit into CursorWindow」
- 原因：Release 缓存将整仓 Releases（含全部更新日志）序列化为单行 `releasesJson` 写入 SQLite；大仓库的 JSON 超过 CursorWindow 单行上限（约 2MB）后读取直接抛异常，导致版本时间线显示「无法加载 Release」且版本数为 0。
- 修复：缓存改为 `release_cache_meta`（ETag / 拉取时间）+ `release_cache_entries`（每个 Release 一行）两张表，数据库 v4→v5 迁移时丢弃旧缓存表并重建；单条缓存超过 30 万字符时截断更新日志（保留开头并注明），并在读取/写入缓存外层统一加异常兜底（失败自动忽略缓存并回退网络），写入失败不再影响本次展示。
- 拉取 Release 的网络请求与缓存读写互不阻塞，旧缓存异常不会再冒泡到界面。

### Shizuku 静默安装（实验性）
- 新增依赖 `dev.rikka.shizuku:api/provider 13.1.5`，清单注册 `ShizukuProvider` 与管理器包可见性查询。
- 设置 →「Shizuku 静默安装」：显示 Shizuku 状态（未安装 / 未授权 / 已就绪），支持「请求授权」与启用开关（持久化到 DataStore）。
- 安装流程：开启且 Shizuku 已授权时优先执行 `pm install-create -r -d -S <size>` → 通过 Shizuku 远程进程 stdin 流式写入 `pm install-write` → `pm install-commit`（允许同签名降级）；任一步失败自动放弃会话并回退系统安装器；原有包名/签名/versionCode 校验逻辑完全保留。

### AGSL 真实液态玻璃（Haze 2.0.1 + 工具链升级）
- 工具链升级：Gradle 9.3.1、AGP 9.1.0（AGP 9 内置 Kotlin，移除独立的 kotlin-android 插件）、Kotlin 2.4.20、KSP 2.3.16、Compose BOM 2026.09.00、Room 2.8.5、compileSdk 37 / targetSdk 36（minSdk 26 不变）；各模块迁移到 `compilerOptions` DSL。
- 接入 Haze 2 的 `haze-glass` 与 `haze-blur`：
  - **Android 13+（FULL 档）**：卡片与胶囊顶栏使用 `Modifier.hazeGlass`，由 AGSL RuntimeShader 实现真实边缘折射（refractionStrength / 折射位移 / 折叠强度 / 细节强度）、色散（chromatic aberration，红蓝分离）、镜面高光、环境光响应与边缘阴影，形状与组件圆角完全一致；
  - **Android 12 / REDUCED 档**：使用 `Modifier.hazeBlur` 实时背景模糊 + 三层颜色 tint（表面色 / 强调色 / 高光）+ 噪声颗粒 + 模糊不可用回退；
  - **低版本 / 省电 / SCRIM 档**：保持半透明底板 + sheen + 镜面高光 + 渐变描边。
- 设置中的模糊、不透明度、折射、色散、高光、圆角滑块实时驱动 Glass/Blur 参数（opacity → 合成 tint；refraction → 折射强度/位移；dispersion → 色散强度；highlightStrength → 镜面高光）。

### 已装应用版本变更历史
- 新增 Room 表 `app_version_history`（同一 v5 迁移创建）：检查更新或后台定时检查时，若发现本机已绑定应用的 versionName/versionCode 与上次记录不同（通过系统、其他商店或手动安装升级/降级），自动记录「旧版本 → 新版本、包名、应用名、来源仓库、时间、来源（检查更新 / 后台检查）」。
- 首页新增「应用变更」入口（设置页也有「已装应用版本变更」卡片），列表显示升级/降级徽章、版本号变化与时间，支持清空历史。

### 单独检测某一仓库
- 首页新增「单独检测仓库」：输入任意 `owner/repo` 或 GitHub 链接即可拉取仓库信息并强制刷新 Releases，展示 Star / Fork / 版本数、最新版本（标签、标题、时间、预发布标记）、匹配到的 APK 附件；不写入关注列表、不需要绑定本机应用。
- 如果该仓库已绑定应用，额外显示本机版本与最新版本的对比结论（可更新 / 已是最新 / 无附件）；结果弹窗支持「查看版本」「仅关注」「关闭」。

### 发现页扩展：更多榜单 + 分类
- 榜单由 3 个扩展到 6 个：热门 Android、近期更新、新星崛起、最新收录（7 天内新建）、Kotlin 应用（`language:kotlin`）、F-Droid（`fdroid`）。
- 新增 8 个分类筛选（全部 / 工具 / 游戏 / 影音 / 阅读 / 开发 / 下载·网络 / 启动器·系统），榜单与自定义搜索均可叠加分类关键词。

### Issues / Forks 搜索与筛选
- Issues 页签：新增服务端状态筛选（全部 / Open / 已关闭，重新请求 GitHub API）、类型筛选（全部 / 仅 Issue / 仅 PR）与本地关键词筛选（标题 / 编号 / 作者），显示已加载与当前筛选数量，支持分页加载更多。
- Forks 页签：新增本地关键词筛选（仓库名 / 描述）与排序（最新更新 / 星标最多 / 名称排序），显示总数与筛选后数量，保留分页加载。

## 0.9.0-p8 新增

### 权限引导加入「读取已安装应用列表」
- 清单新增 `QUERY_ALL_PACKAGES`（安装时授予，无运行时弹窗），确保 Android 11+ 能完整扫描本机应用名称、版本、签名；首页自动权限弹窗与设置 → 权限区块新增第 3 项「读取已安装应用列表」，显示当前状态（已授权 / 未授权）与说明。
- 未授权时首页提示条与弹窗会列出该项，点击「去授权」跳转系统应用详情页（部分 OEM 在「权限」中提供读取应用列表开关）；返回首页或设置页时通过生命周期自动刷新状态；自动弹窗条件、全部授予后的自动关闭也同步纳入该项。
- 绑定弹窗的应用选择列表现在可列出全部已安装非系统应用（不再局限于有 launcher 图标的可见应用）。

### 应用自身 OTA 完整流程
- 设置 → 关于与更新：检查到新版本后用 Asset 匹配规则（按本应用包名）挑出最新 Release 的 APK 安装包，展示文件名、大小与是否提供 SHA-256。
- 新增「下载新版本 APK」：走镜像路由（多镜像并发测速 + 自动故障转移）与 GitHub SHA-256 摘要校验，展示实时进度、速度，可取消 / 失败重试；下载完成后解析 APK：包名必须与应用一致、签名指纹必须与本机已装版本一致，校验通过才允许安装。
- 校验通过后显示「安装新版本 x.y.z」，点击经权限检查后调起系统安装器（不会静默安装）；校验失败的 APK 会被阻止并支持重新下载。
- 版本比较修正：基础版本相同时按完整 tag（含 `-pN` 后缀）判断，避免同版本标签（如 `v0.9.0-p8` 与当前 `0.9.0-p8`）误报新版本。

### 镜像配置一键复制 / 导入
- 设置 → 多镜像管理新增「复制镜像配置 JSON」与「从剪贴板导入镜像」：导出当前全部镜像（三类镜像 + 官方优先策略）；导入时校验 JSON 与模板合法性（需 http/https），自动跳过非法模板并提示导入数量。

### 备份文件导出 / 导入（SAF）
- 导出 JSON 备份弹窗新增「保存为文件」：通过系统文件选择器（CreateDocument）把备份保存为 `github-update-manager-backup-*.json`。
- 设置 → 数据与备份新增「从文件导入」：通过系统文件选择器（OpenDocument）读取备份文件并导入（仍支持粘贴文本导入与 Obtainium 配置导入）。

## 0.8.0-p7 新增

### APK 预检详情面板（权限 / 组件 / ABI / SDK）
- `ApkInspector.inspectDetails()` 深度解析本地 APK：权限按保护级别分类（普通 / 危险 / 签名 / 特殊，危险权限红色标出）、四大组件数量与导出的组件清单、原生 ABI（解析 zip 内 `lib/<abi>/*.so`）、minSdk / targetSdk、debuggable 标记、安装位置、包名、版本、签名 SHA-256。
- 「下载历史与回滚」每条记录新增「详情」按钮，弹出可滚动的「APK 预检详情」面板；权限数量与危险权限数、导出组件数会在运行日志中记录。

### 发现仓库页
- 首页顶栏新增搜索图标进入「发现仓库」：内置「热门 Android」「近期更新」「新星崛起」三个榜单（基于 GitHub Search API：`android stars:>500`、`pushed:>30天`、`created:>30天 stars:>100`），支持关键字搜索、清除搜索、分页加载更多与失败重试。
- 结果卡片展示仓库全名、简介、Star / Fork 数、topics、语言与最近更新时间，点击进入现有仓库浏览页；搜索请求继续走镜像路由与健康度记录，并写入运行日志。

### 关于与更新（应用自身 OTA 检查）
- 设置页新增「关于与更新」：显示当前安装的版本名与自身仓库 `JiongCube/Android-Git-Updater`，提供「检查应用自身更新」与「打开版本详情」。
- 检查时拉取自身仓库 Releases（强制刷新），用 `VersionExtractor` + `VersionComparator` 对比当前 versionName 与最新 tag：有新版本时提示「发现新版本 X（当前 Y）」并可直接进入版本详情下载 APK，校验签名后调起系统安装器（不会静默安装）。

### 桌面小组件 + 快捷设置磁贴
- 新增桌面小组件（`UpdateWidgetProvider`，3×1 最小尺寸，可调整大小）：展示最近一次检查的「待更新 N 个 / 已是最新 / 点按检查更新」与「已绑定 X 个 · MM-dd HH:mm 检查」；点击打开应用。
- 新增快捷设置磁贴（`UpdateTileService`，标签「GitHub 更新」）：有待更新时高亮并显示「待更新 N」，否则「已是最新」；点击展开并打开应用。
- 首页刷新与后台定时检查（Worker）都会通过 `HomeWidgetTrigger` 上报「待更新数 + 已绑定数」，持久化到 SharedPreferences 并即时刷新全部小组件与磁贴；尚未检查时组件显示「尚未检查」。

## 0.7.0-p6 新增

### 下载前预检面板
- 版本时间线点击任意附件的「下载」先弹出「下载前预检」：文件大小 / 类型 / SHA-256 摘要（是否由 Release 提供）、Release 标题、标签版本相对本机版本的高低（高于 / 相同 / 低于 / 未知 / 未绑定）、已知签名指纹（历史记录）、候选下载线路顺序，以及需要先卸载、未绑定仅保存等风险提示；确认后才真正入队下载。暂停中任务仍直接继续。
- 详情页下载完成后的校验升级：与首页一致地通过签名指纹库校验（首次记录 / 一致 / 不一致），**包名不符或签名不一致时阻止安装**；versionCode 更低时提供「卸载旧版本」动作，卸载返回后再点安装。

### 仅关注仓库（不绑定本机应用）
- 绑定弹窗新增「仅关注仓库（不绑定应用）」入口：只需填入仓库地址即可跟踪最新 Release，不要求本机安装对应 APP。
- 首页新增「仅关注」卡片（紫色徽章）：展示仓库最新版本、标题、时间、发布产物数量与匹配到的附件；支持版本详情、仓库浏览、取消关注与预发布开关，不参与「待更新」计数，后台检查也会跳过。
- 数据层 `AppBindingEntity` 新增 `trackOnly` 字段（Room v3→v4 非破坏性迁移），仅关注绑定的 `packageName` 使用合成值 `repo:owner/repo`，不干扰已装应用绑定逻辑。

### 已装应用反查仓库
- 绑定流程选择应用后，自动以应用名调用 GitHub Search API（`/search/repositories`）搜索可能的仓库，按 Star 降序展示前 6 个（名称、简介、★ 数），点击即可填入仓库地址；失败或未命中时不影响手动输入。
- 搜索请求同样走镜像路由与健康度记录，并在运行日志中记录命中数量。

### 我的收藏（分组 + 备注）
- 首页顶栏新增收藏入口（心形图标）：按分组标签分组展示已收藏仓库；支持编辑备注（最长 200 字）与分组标签（内置 常用 / 待更新 / 工具 / 游戏 / 归档 快捷选项）、打开仓库、移除收藏。
- 收藏数据结构 `FavoriteRepoEntity` 的 `note` / `groupLabel` 字段启用（实际落库更新）。

### 下载历史与旧版回滚
- 每次下载完成自动归档到下载历史（APK 会解析实际版本名与 versionCode，另存文件路径、大小、SHA-256、完成时间）；首页新增「下载历史与回滚」页面，展示每条记录的文件是否存在、版本与本机已装版本的升降关系。
- 历史记录支持「校验并安装」：重新解析 APK、校验包名与签名指纹；本机版本更高时提示属于降级回滚并引导先卸载再安装；可单条删除记录或清空历史（不删除 APK 文件）。

### 多镜像并发竞速选路
- 下载开始前若有多个候选地址（官方 + 已启用镜像），并行发起 `Range: bytes=0-0` 轻量探测（单次 6 秒超时，最多 4 个并发），按首包耗时从快到慢重排下载顺序；失败地址排至末尾，全部失败时保持原顺序并按原逻辑逐个故障转移。运行日志记录每个镜像的探测耗时。

### 更新日志版本差异对比
- 版本卡片新增「对比上一版 +新增 −删除」按钮：与列表中上一版本（通常是上一发布）的更新日志做行级对比，弹窗用绿色 `+` / 红色 `−` 展示新增与删除的行；内容相同时提示一致。

## 0.6.0-p5 新增

### 顶部标题栏胶囊化 + 状态栏安全区修复
- `GlassTopBar` 改为悬浮胶囊玻璃栏：四角 30dp 圆角、左右 12dp + 上下留白，不再贴满屏幕顶部被状态栏裁切；带 Haze 实时模糊、sheen、左上镜面高光与渐变描边。
- 四个页面（首页 / 版本详情 / 仓库浏览 / 设置）根布局改为显式 `windowInsetsPadding(WindowInsets.safeDrawing)`，并将 Scaffold 的 `contentWindowInsets` 置零避免双重内边距；状态栏、挖孔、手势导航区均不再遮挡标题栏或内容。

### 液态玻璃效果增强
- 背景升级为淡蓝/紫/青渐变 + 四枚高饱和氛围光斑（ambient、accent、pink、cyan），给 Haze 模糊提供更丰富的层次与色彩。
- `glassHazeStyle` 改为三层 tint（表面色 + 低透明强调色 + 白色高光）+ 更高噪声颗粒；不透明度下限降至 30%，预设更通透（42%–56%），模糊半径提高（26–34dp）。
- 玻璃卡片/顶栏叠加：纵向 sheen、左上角径向镜面高光、白色→强调色→白色渐变描边（1.2dp）、更高投影；SCRIM / 低版本仍回退半透明底板并保留高光描边。
- 预设参数同步调整：iOS 液态玻璃（opacity 0.42 / blur 34dp）、OriginOS 透亮（0.56 / 26dp）、深色磨砂（0.42 / 30dp）、省电纯色不变。

### 离线翻译插件（独立 APK，可选安装）
- 新增独立应用模块 `plugin:offline-translate`（包名 `com.github.updatemanager.offlineplugin`，版本 1.0.0），**不声明 INTERNET 权限**、无运行时权限，体积约 0.8MB。
- 插件提供导出 Service `OfflineTranslateService`（Action `com.github.updatemanager.action.OFFLINE_TRANSLATE`，含 `CATEGORY_DEFAULT`），通过 `Messenger + Bundle` 协议通信：请求 `requestId / text / targetLanguage`，响应 `requestId / ok / text / error`；翻译在独立 HandlerThread 执行。
- 插件内置离线术语/短语引擎 `GlossaryTranslator`（约 200 条常见 Release 更新日志用语，英文 → 简体中文；保留 Markdown 结构、跳过行内 `代码` 与 ```代码块```）；插件自带信息页说明用途、协议与隐私。
- 主应用新增 `OfflinePluginClient`（通过 `<queries>` 中的插件包名与 Action 发现并绑定，超时 20s、异常统一转 IO 错误）与 `OfflinePluginProvider`（取代原占位实现，引擎 `OFFLINE_OPUS` 显示为「离线翻译插件（独立 APK）」）；`TranslatorConfig.offlinePluginEnabled` 控制是否启用，未安装/停用时自动跳过。
- 设置 → 多途径翻译新增：插件检测状态与「重新检测插件」、启用开关；首选引擎芯片改为「离线插件」；安装说明见设置页提示。安装插件后，即使不配置任何在线 Key，离线降级链也可返回术语译文。
- 宿主清单只新增 `<package android:name="com.github.updatemanager.offlineplugin"/>` 与插件 Action 的 `<queries>`，仍不申请 `QUERY_ALL_PACKAGES`。

## 0.5.0-p4 新增

### 跳过此版本
- 更新卡片新增「跳过此版本（tag）」入口：按「应用 + 仓库」记录忽略的 Release tag（Room 新表 `skipped_versions`，数据库 v2→v3 非破坏性迁移）；后续新版本仍会正常提醒。
- 被跳过的候选卡片显示「已跳过」徽章（灰色）与说明，提供「取消跳过此版本」；首页待更新计数不含已跳过项；后台检查同样尊重跳过记录。
- 设置 → 缓存管理新增「已跳过版本」统计与清空；解绑应用时自动清除对应跳过记录；一键清空缓存不会动跳过记录。

### 后台定时检查 + 更新通知（WorkManager）
- `UpdateCheckWorker`（CoroutineWorker）周期任务：联网约束下轻量扫描已绑定应用、强制刷新各仓库 Releases（带 ETag/缓存与镜像路由），按稳定/预发布配置、Asset 规则与跳过版本计算可更新项，不弹页面。
- 发现可更新应用时发送系统通知（BigText 列出「应用 旧版本 → 新版本」，点击回到应用）；Android 13+ 未授予通知权限时跳过通知并写入日志。
- `UpdateCheckScheduler` 以唯一周期任务（`periodic_update_check`）管理：设置页「检查与通知」新增开关与间隔选择（1 / 3 / 6 / 12 / 24 小时），使用 `ExistingPeriodicWorkPolicy.UPDATE` 更新配置，指数退避（30 分钟起），关闭开关即取消任务。
- 设置页提供「立即运行一次后台检查」按钮：投递一次 `OneTimeWorkRequest` 验证 WorkManager、通知与日志链路，不影响周期调度。
- 设置项持久化到 DataStore：`background_check_enabled`、`auto_check_hours`；Android 16 JobScheduler/WorkManager 配额与 OriginOS 自启动/省电限制可能延迟执行，UI 已注明。

### Asset 匹配规则可视化管理
- 设置页新增「Asset 匹配规则」区块：列出全部规则（名称、仓库正则、文件名正则、排除正则），支持删除自定义/导入规则；「添加规则」对话框提供名称、仓库正则、资产文件名正则、排除正则可视化配置并校验正则合法性（无效时提示并阻止保存）。
- 导入的 Obtainium 规则与内置打分规则（`.apk` 后缀 + 包名/仓库名相关度 + arm64/universal 权重）协同生效，自定义规则优先。

### 安装前校验提示增强
- 首页下载完成后的安装确认框补充：APK 包名/版本名/versionCode、格式化签名 SHA-256 指纹、签名校验结论（首次记录/与历史一致/不一致阻止）、本机当前版本与 versionCode、保存位置（自定义目录或应用目录）。
- 所有跳过版本/后台检查/规则增删/定时设置变更均写入运行日志。

## 0.4.0-p3 新增

### 权限自动弹窗引导
- 首页首次进入若缺少「通知权限」或「安装未知应用」权限，自动弹出权限引导框，逐项说明用途并提供「允许 / 去授权」按钮；返回页面时通过生命周期监听自动刷新授权状态。
- 首页保留「权限未完整授予」提示条，点击可再次打开引导；本次进程选择「稍后再说」后不再自动打扰，设置页新增「权限」区块可随时重新授权。
- 通知权限：Android 13+ 直接调用系统运行时权限弹窗；被拒绝后按钮切换为打开应用通知设置。安装未知应用：跳转系统 `ACTION_MANAGE_UNKNOWN_APP_SOURCES` 授权页。

### 译文持久缓存（同内容免联网复用）
- 译文缓存改为按「原文内容 SHA-256 + 目标语言 + 引擎」持久化（Room 新表 `translation_content_cache`，数据库 v1→v2 迁移，保留原有数据）。
- 相同内容（即使来自不同 Release 或不同仓库）再次出现时直接复用缓存：不联网、不消耗翻译接口额度。
- 进入版本时间线时自动从本地恢复已缓存的译文并展示（仍可切换查看原文/译文）；点击翻译时若命中缓存会提示「无需联网」。
- 设置页「缓存管理」可查看译文缓存条数与最近条目（引擎、语言、原文长度、时间、原文预览），支持单条删除或清空全部。

### 完善的缓存管理与运行日志
- **缓存管理**（设置 → 缓存管理）：展示并可单独清理 Release 缓存（仓库数 + 占用）、译文缓存（条数 + 列表）、下载文件（数量/占用 + 文件列表）、下载历史、签名指纹库、日志文件；支持刷新统计与一键清空缓存（不影响已关注仓库、应用绑定与签名指纹库）。
- 下载文件列表支持单文件删除（进行中的任务文件受保护）与全部清空；一键清空只清理 Release/译文缓存、应用下载目录文件与下载历史。
- **日志中心**：`AppLogger` 内存环形缓冲（最近 1000 条）+ `LogStore` 文件持久化（`files/logs/app.log`，512KB 轮转，保留 `app.log.1`），启动时回读历史日志；记录网络请求与缓存降级、镜像失败、下载入队/暂停/恢复/完成/失败、导出目录失败、翻译命中缓存/引擎调用/失败、安装校验结果、权限跳转、镜像测速、备份导入导出、缓存清理等关键事件，不记录任何 PAT / API Key。
- 设置页可查看最近 5 条日志、打开全部日志（最近 300 条，按级别着色）、复制全部日志文本、清空日志。

> 按需求暂缓：离线翻译（Opus-MT / ML Kit）本阶段未实现，保留占位。

## 0.3.0-p2 新增

### 修复与体验
- **「包含预发布版本」开关 UI 修复**：从拥挤的按钮行中拆出为独立整行（标题 + 状态副标题 + 开关，整行可点）；切换时本地立即更新开关与文案，刷新期间禁用开关；更新卡片固定按应用名排序，切换预发布不再导致卡片跳动或开关回弹。
- **已安装应用图标**：更新卡片、绑定应用选择列表通过 `PackageManager.getApplicationIcon` 加载真实图标（`toBitmap` 转 Compose `Image`），获取失败时回退首字母徽标。

### 版本详情页发布产物
- 每个 Release 的**全部附件**逐条展示：文件名（APK 加粗并标注「可安装」）、大小、Content-Type。
- 每个附件独立操作：下载 / 暂停 / 继续 / 取消 / 失败重试；APK 完成后显示「安装」（校验包名、versionCode、签名并提示安装），非 APK 产物完成后显示保存位置。
- 头部新增「查看 README」按钮，直达该仓库 README 页签；仓库浏览支持 `repo?repo=...&tab=README|RELEASES|...` 路由参数。

### 自定义下载目录
- 设置 →「下载与存储」：通过系统目录选择器（`OpenDocumentTree`）选择目录并持久化授权；新下载完成后额外复制到所选目录（如 `Download/GitHubUpdateManager`），断点续传仍在应用私有目录进行、安装仍用内部文件，不受影响；可一键恢复默认。
- 下载完成状态会显示保存位置（自定义目录或默认 `Android/data/.../files/apk`）。

### Google 翻译
- 新增 `GoogleTranslateProvider`：官方 **Google Cloud Translation v2** REST 接口（自填 API Key，Keystore 加密存储），未使用 `translate.googleapis.com` 等非官方端点。
- 翻译引擎链更新为：Azure → Google → 自定义端点（LibreTranslate 协议）→ 离线 Opus-MT → ML Kit；未配置 Key 的引擎自动跳过，设置页新增 Google Key 输入。

### 镜像测速与自动优选
- `MirrorSpeedTester`：对 API / 网页 / 资产三类分别并行探测官方与所有启用镜像（含自定义镜像）；HEAD 探测，405/501 时降级 Range GET；关闭自动重定向，测到镜像入口本身延迟。
- 设置页「测速并自动选择最快镜像」：按实测延迟重排每类镜像优先级，并逐类决定官方优先或镜像优先（新增 `officialFirstByKind`）；展示最近一次测速明细与「最快」标记；失败镜像排在末尾。
- 自定义镜像继续支持按类型添加（名称 + `{url}` 模板）、启用开关、删除，并同样参与测速排序。

## P1 新增

### 1. 液态玻璃（Haze 1.6.10）

- `AppHazeHost`：在 `MainActivity` 根节点创建 `HazeState` 并经 `LocalHazeState` 下发；`GlassBackground` 的渐变底色 + 三枚氛围光斑作为 `hazeSource` 模糊源。
- `GlassCard` / `GlassTopBar`：`clip(形状) + hazeEffect(state, HazeStyle)`，实时模糊其后的渐变光斑；叠加上部高光渐变（sheen）与渐变描边，顶部栏采用底部圆角悬浮玻璃条样式。
- `ThemeConfig` → `HazeStyle` 映射：
  - `opacity` → 玻璃底色 tint alpha（可读性下限 35%，预设 56%–72%）+ 高不透明度 `fallbackTint`；
  - `blurRadius` → Haze `blurRadius`（Reduced 档封顶 16dp，Scrim 档为 0）；
  - `highlightStrength` → 白色高光 tint + 上层 sheen 强度 + 描边亮度；
  - `dispersion` → Haze 噪点材质 `noiseFactor`（0.03–0.26）；
  - `darkTheme` / `accentColor` → 玻璃底色、文本、高光与描边配色。
- 性能降级：`GlassTierResolver` 判定 FULL（API 33+ 实时模糊）/ REDUCED（API 31–32，弱化参数）/ SCRIM（API ≤30 或省电，半透明纯色 + 描边），`HazeState.blurEnabled` 同步控制；`省电纯色` 预设自动走 Scrim。
- 设置页可实时调节模糊、不透明度、圆角、高光、字号并立即看到 Haze 效果；旧文字说明已更新为 Haze 实时模糊状态。

### 2. Markdown（Markwon 4.6.2）

- `MarkdownText`（`ui:theme`）：`AndroidView` + `TextView` + `Markwon.setMarkdown`，支持标题、列表、链接、引用、行内代码 / 代码块、删除线、表格、任务列表。
- 主题联动：`MarkwonTheme` 的链接色 / 引用条 / 代码底色 / 分隔线 / 列表符号随 `ThemeConfig` 深浅色与强调色重建（`remember(darkTheme, accentColor)`）。
- 接入位置：
  - 版本时间线 Release 更新日志（默认 10 行折叠，展开后完整渲染；有译文时渲染译文，可切换原文 / 译文）；
  - 仓库浏览 README 页签完整渲染；
  - Releases 列表项保留轻量纯文本摘要，避免长列表重复解析。

## 模块结构

| 模块 | 职责 |
| --- | --- |
| `app` | Application、手动依赖容器 `AppGraph`、MainActivity、Compose Navigation、FileProvider |
| `core:model` | 纯 Kotlin 领域模型（Release、候选更新、镜像配置、ThemeConfig、翻译配置、仓库地址解析） |
| `core:network` | Retrofit + OkHttp 的 GitHub REST 客户端、认证拦截器、ETag/304 与缓存降级、镜像路由与健康度 |
| `core:apk` | PackageManager 扫描、APK Manifest 解析、签名 SHA-256、Asset 匹配打分、版本比较与更新判定 |
| `core:storage` | Room、DataStore 设置、Keystore 密钥存储、JSON 备份 |
| `core:download` | OkHttp 流式下载（Range 续传、暂停/恢复、失败换镜像、SHA-256 校验）、前台下载服务、安装/卸载引导 |
| `core:translate` | `TranslatorProvider` 抽象、Azure AI Translator、LibreTranslate 协议自定义端点、离线/ML Kit 占位、按段降级与缓存 |
| `ui:theme` | ThemeConfig 主题引擎、玻璃降级判定、Haze 玻璃组件（卡片/顶栏/胶囊/按钮/输入框）、Markwon `MarkdownText`、格式化工具 |
| `feature:home` | 更新首页：汇总卡、更新卡片列表、绑定/解绑（应用搜索）、下载进度、安装校验提示 |
| `feature:detail` | 版本时间线：稳定/预发布着色、Markwon 更新日志折叠/展开、翻译、按版本下载 |
| `feature:repo` | 仓库浏览：概览 / README（Markwon）/ Releases / Forks / 贡献者 / Issues |
| `feature:settings` | 主题与玻璃参数、PAT、镜像管理、翻译引擎与 Key、备份/导入、缓存清理 |

## P0 基础能力（保持可用）

- 扫描非系统应用（名称、versionName、`versionCode`、签名 SHA-256、安装时间）；不申请 `QUERY_ALL_PACKAGES`。
- 仓库地址解析（完整链接 / `github.com/owner/repo` / `owner/repo` / `@owner/repo`）；应用选择带搜索。
- `UpdateResolver` 按稳定/预发布通道选目标版本；区分可更新 / 预发布 / 已是最新 / 无 APK 附件 / 检查失败。
- 下载：Range 断点续传、暂停/恢复/取消、失败自动切换镜像、前台服务进度通知、可选 `sha256:` digest 校验。
- 安装安全：APK 包名不一致 / 签名指纹与历史不一致 → 阻止；`versionCode` 更低 → 提示「先卸载（会丢数据）再安装」并调起卸载；引导「安装未知应用」权限；FileProvider 调起系统安装器。
- 网络：匿名 60/h + PAT 5000/h；Release 列表 `ETag / If-None-Match` + 10 分钟 TTL + 断网缓存降级；API / 网页 / 资产三类镜像模板，官方优先 + 故障转移 + 健康度面板。
- 翻译：Azure AI Translator、Google Cloud Translation（v2）、LibreTranslate 协议自定义端点；代码块保留、长文本分段、`(releaseId, 语言, 引擎)` 缓存；离线 Opus-MT / ML Kit 为占位。
- 数据：Room 本地记录；PAT / Azure Key / 自定义端点 Key 走 Android Keystore；JSON 导出/导入不含密钥；导入 Obtainium 配置生成 Asset 规则；清空缓存。

## 当前边界与后续阶段

- **AGSL 折射 / 色散**：当前液态玻璃为 Haze 实时背景模糊 + 噪点材质 + 高光 tint/描边/上层 sheen，未使用 AGSL 折射着色器。Haze `2.0.1+`（含 Haze 2.x 新材质）与 compose-liquid-glass 类库要求 Compose 1.12 / Kotlin 2.4，高于当前工程工具链（Compose 1.8.2 / Kotlin 2.1.20）；如需要真实折射/色散，可在后续整体升级 AGP/Kotlin/Compose 后接入。
- **README 图片**：未集成 Markwon 图片插件与图片加载库（远程图片不显示，其余 Markdown 正常）。
- **列表交互**：Forks / Issues 暂未提供搜索与排序，Releases 列表摘要仍为纯文本预览。
- **版本判定**：列表页基于 tag 粗筛；APK 下载后以 Manifest `versionCode` 复核并决定安装提示。
- **翻译**：离线 Opus-MT 与 ML Kit 仅留接口与占位，需 P2 下载/集成模型。
- **后台与通知**：尚未接入 WorkManager/JobScheduler 定时检查、跳过版本、通知策略；仅下载阶段使用前台服务通知。
- **其他**：收藏分组标签、旧版 APK 归档与回滚、APK 预检面板、桌面小组件/快捷磁贴、Shizuku 降级安装、OAuth Device Flow 均为后续阶段。
- **测试**：`core:model` 4 项、`core:apk` 6 项 JVM 单测通过；网络、下载、UI 尚未覆盖自动化测试。

## 关键约定

1. 认证：匿名默认 + 可选 PAT；`AuthMode.OAuthDeviceFlow` 只保留数据模型，不内置 clientId。
2. 数据：REST API + 原生渲染；Release 列表使用 `ETag / If-None-Match` + TTL + 断网缓存。
3. 镜像模板使用 `{url}` 占位；APK 安装前以签名指纹一致为安全底线，不跳过校验。
4. 参考 Obtainium 的配置格式与产品思路，全部 Kotlin 自行实现，未复制其 GPL-3.0 代码。
5. `local.properties` 为沙箱构建路径配置，已列入 `.gitignore`，提交前请按本机环境修改。
