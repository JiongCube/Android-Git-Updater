package com.github.updatemanager.offlineplugin

data class GlossaryResult(val ok: Boolean, val text: String, val error: String? = null)

/**
 * 内置离线翻译引擎（英文 → 简体中文），零网络、零模型文件、不依赖 GMS。
 *
 * 相比逐词替换，本版本增加：
 * - 句式模板：Added X / Fixed X / Improved X / Updated X to Y / Bumped X from A to B 等常见更新日志句式；
 * - 完整保留 Markdown 结构（标题、列表、任务列表、引用、表格分隔线、粗体/斜体标记）；
 * - 保护代码块、`行内代码`、链接地址、裸 URL、HTML 标签、版本号、issue/PR 编号、@用户 与文件名；
 * - 中文标点与空格清理，纯未知英文行保持原样，不产生半中半英的乱序输出；
 * - 1000 余条开发 / Android / 网络 / 更新日志术语与短语。
 */
object GlossaryTranslator {

    private val PHRASES: List<Pair<String, String>> = listOf(
        // ================= 多词短语（优先匹配） =================
        "breaking changes" to "破坏性变更",
        "breaking change" to "破坏性变更",
        "bug fixes and improvements" to "问题修复与体验优化",
        "minor bug fixes" to "细节问题修复",
        "new features" to "新功能",
        "new feature" to "新功能",
        "new contributors" to "新贡献者",
        "first-time contributors" to "首次贡献者",
        "bug fixes" to "问题修复",
        "bug fix" to "问题修复",
        "crash fix" to "崩溃修复",
        "security fixes" to "安全修复",
        "security fix" to "安全修复",
        "security issue" to "安全问题",
        "security issues" to "安全问题",
        "security vulnerabilities" to "安全漏洞",
        "what's changed" to "更新内容",
        "whats changed" to "更新内容",
        "what's new" to "新内容",
        "whats new" to "新内容",
        "full changelog" to "完整更新日志",
        "release notes" to "发布说明",
        "release note" to "发布说明",
        "release candidate" to "候选版本",
        "release asset" to "Release 附件",
        "release assets" to "Release 附件",
        "release build" to "正式构建",
        "debug build" to "调试构建",
        "under the hood" to "底层优化",
        "for more information" to "更多信息",
        "more information" to "更多信息",
        "see the changelog" to "查看更新日志",
        "see changelog" to "查看更新日志",
        "full changelog:" to "完整更新日志：",
        "thanks to" to "感谢",
        "special thanks" to "特别感谢",
        "thank you" to "感谢",
        "contributed by" to "贡献者",
        "fixed a crash" to "修复了崩溃",
        "fixed crash" to "修复崩溃",
        "fix crash" to "修复崩溃",
        "crash on startup" to "启动时崩溃",
        "app crashes" to "应用崩溃",
        "edge-to-edge" to "沉浸式边到边",
        "rate limit" to "速率限制",
        "rate limits" to "速率限制",
        "api rate limit" to "API 速率限制",
        "access token" to "访问令牌",
        "refresh token" to "刷新令牌",
        "personal access token" to "个人访问令牌",
        "api key" to "接口密钥",
        "client id" to "Client ID",
        "device flow" to "设备码流程",
        "oauth app" to "OAuth 应用",
        "pull request" to "拉取请求",
        "pull requests" to "拉取请求",
        "submit a pull request" to "提交拉取请求",
        "source code" to "源代码",
        "open source" to "开源",
        "issue tracker" to "问题跟踪器",
        "dark mode" to "深色模式",
        "dark theme" to "深色主题",
        "light mode" to "浅色模式",
        "light theme" to "浅色主题",
        "high contrast" to "高对比度",
        "color scheme" to "配色方案",
        "material you" to "Material You",
        "material design" to "Material Design",
        "material 3" to "Material 3",
        "jetpack compose" to "Jetpack Compose",
        "custom mirror" to "自定义镜像",
        "custom mirrors" to "自定义镜像",
        "mirror speed test" to "镜像测速",
        "download directory" to "下载目录",
        "download progress" to "下载进度",
        "download speed" to "下载速度",
        "download manager" to "下载管理器",
        "background check" to "后台检查",
        "foreground service" to "前台服务",
        "signature verification" to "签名校验",
        "signing key" to "签名密钥",
        "signing certificate" to "签名证书",
        "package name" to "包名",
        "app icon" to "应用图标",
        "launcher icon" to "启动图标",
        "splash screen" to "启动屏",
        "user interface" to "用户界面",
        "bottom sheet" to "底部弹层",
        "navigation bar" to "导航栏",
        "status bar" to "状态栏",
        "markdown rendering" to "Markdown 渲染",
        "liquid glass" to "液态玻璃",
        "glass effect" to "玻璃效果",
        "translation cache" to "翻译缓存",
        "translation engine" to "翻译引擎",
        "translation service" to "翻译服务",
        "offline translation" to "离线翻译",
        "offline mode" to "离线模式",
        "online mode" to "在线模式",
        "offline plugin" to "离线插件",
        "skip version" to "跳过版本",
        "skipped versions" to "已跳过版本",
        "skip this version" to "跳过此版本",
        "minimum sdk" to "最低 SDK",
        "target sdk" to "目标 SDK",
        "version code" to "版本号（versionCode）",
        "version name" to "版本名（versionName）",
        "build system" to "构建系统",
        "build script" to "构建脚本",
        "unit tests" to "单元测试",
        "unit test" to "单元测试",
        "code coverage" to "代码覆盖率",
        "github actions" to "GitHub Actions",
        "dependency updates" to "依赖更新",
        "dependency injection" to "依赖注入",
        "dependencies" to "依赖",
        "documentation" to "文档",
        "performance improvements" to "性能优化",
        "performance improvement" to "性能优化",
        "performance" to "性能",
        "stability and performance" to "稳定性与性能",
        "stability" to "稳定性",
        "accessibility" to "无障碍体验",
        "localization" to "多语言本地化",
        "migration guide" to "迁移指南",
        "known issues" to "已知问题",
        "known issue" to "已知问题",
        "known bug" to "已知问题",
        "work in progress" to "开发中",
        "coming soon" to "即将推出",
        "please report" to "请反馈",
        "report an issue" to "反馈问题",
        "report bugs" to "反馈问题",
        "open an issue" to "提交问题",
        "now available" to "现已可用",
        "now supports" to "现已支持",
        "no longer" to "不再",
        "instead of" to "而不是",
        "as well as" to "以及",
        "such as" to "例如",
        "based on" to "基于",
        "due to" to "由于",
        "in order to" to "以便",
        "more than" to "超过",
        "less than" to "少于",
        "at least" to "至少",
        "up to" to "最多",
        "a variety of" to "多种",
        "lots of" to "大量",
        "and more" to "等",
        "is now available" to "现已可用",
        "is now supported" to "现已支持",
        "has been fixed" to "已修复",
        "has been removed" to "已移除",
        "has been updated" to "已更新",
        "has been improved" to "已优化",
        "has been added" to "已新增",
        "has been changed" to "已更改",
        "has been deprecated" to "已弃用",
        "in this release" to "本次发布",
        "this release" to "本版本",
        "this version" to "本版本",
        "next version" to "下一版本",
        "old version" to "旧版本",
        "previous version" to "上一版本",
        "latest version" to "最新版本",
        "new version" to "新版本",
        "check for updates" to "检查更新",
        "update check" to "检查更新",
        "auto update" to "自动更新",
        "automatic update" to "自动更新",
        "request timeout" to "请求超时",
        "network request" to "网络请求",
        "network requests" to "网络请求",
        "network stack" to "网络栈",
        "tech stack" to "技术栈",
        "memory leak" to "内存泄漏",
        "memory leaks" to "内存泄漏",
        "memory usage" to "内存占用",
        "battery life" to "电池续航",
        "battery consumption" to "电量消耗",
        "startup time" to "启动速度",
        "load time" to "加载时间",
        "response time" to "响应时间",
        "data loss" to "数据丢失",
        "data store" to "数据存储",
        "database" to "数据库",
        "edge case" to "边界情况",
        "edge cases" to "边界情况",
        "work in progress:" to "开发中：",
        "works with" to "适用于",
        "compatible with" to "兼容",
        "available for" to "适用于",
        "if you find this project useful" to "如果觉得本项目有用",
        "consider giving it a star" to "欢迎点个 Star",
        "long press" to "长按",
        "double tap" to "双击",
        "split screen" to "分屏",
        "picture-in-picture" to "画中画",
        "qr code" to "二维码",
        "f-droid" to "F-Droid",
        "google play" to "Google Play",
        "wear os" to "Wear OS",
        "privacy policy" to "隐私政策",
        "pro version" to "专业版",
        "progress bar" to "进度条",
        "scroll bar" to "滚动条",
        "bottom navigation" to "底部导航",
        "top bar" to "顶栏",
        "app bar" to "应用栏",
        "search bar" to "搜索栏",
        "input field" to "输入框",
        "text field" to "文本框",
        "toggle button" to "切换按钮",
        "floating action button" to "悬浮操作按钮",
        "loading indicator" to "加载指示器",
        "animate content size" to "内容尺寸动画",
        "android 16" to "Android 16",
        "android 15" to "Android 15",
        "android 14" to "Android 14",
        "android 13" to "Android 13",
        "android 12" to "Android 12",
        "android 11" to "Android 11",
        "android 10" to "Android 10",

        // ================= 常用动词 / 更新日志 =================
        "added" to "新增",
        "adds" to "添加",
        "add" to "添加",
        "added support" to "新增支持",
        "fixed" to "已修复",
        "fixes" to "修复",
        "fix" to "修复",
        "improved" to "已优化",
        "improves" to "优化",
        "improve" to "优化",
        "improvement" to "优化",
        "improvements" to "优化",
        "optimized" to "已优化",
        "optimize" to "优化",
        "optimizes" to "优化",
        "updated" to "已更新",
        "updates" to "更新",
        "update" to "更新",
        "removed" to "已移除",
        "removes" to "移除",
        "remove" to "移除",
        "deleted" to "已删除",
        "delete" to "删除",
        "deletes" to "删除",
        "replaced" to "已替换",
        "replace" to "替换",
        "replaces" to "替换",
        "changed" to "已更改",
        "change" to "变更",
        "changes" to "变更",
        "deprecated" to "已弃用",
        "deprecate" to "弃用",
        "deprecation" to "弃用",
        "supported" to "支持",
        "supports" to "支持",
        "support" to "支持",
        "introduced" to "引入",
        "introduce" to "引入",
        "migrated" to "已迁移",
        "migrate" to "迁移",
        "migration" to "迁移",
        "refactored" to "已重构",
        "refactor" to "重构",
        "renamed" to "已重命名",
        "reverted" to "已回滚",
        "revert" to "回滚",
        "resolved" to "已解决",
        "resolve" to "解决",
        "enabled" to "已启用",
        "disabled" to "已停用",
        "enable" to "启用",
        "disable" to "停用",
        "allowed" to "允许",
        "allows" to "允许",
        "allow" to "允许",
        "prevented" to "已阻止",
        "prevents" to "防止",
        "prevent" to "防止",
        "reduced" to "减少了",
        "reduces" to "减少",
        "reduce" to "减少",
        "increased" to "提高了",
        "increases" to "提高",
        "increase" to "提高",
        "upgraded" to "已升级",
        "upgrade" to "升级",
        "upgrades" to "升级",
        "downgraded" to "已降级",
        "downgrade" to "降级",
        "bumped" to "已升级",
        "bump" to "升级",
        "bumps" to "升级",
        "moved" to "已移动",
        "move" to "移动",
        "moves" to "移动",
        "renamed to" to "重命名为",
        "made" to "制作",
        "makes" to "使",
        "make" to "使",
        "keeps" to "保持",
        "keep" to "保持",
        "provides" to "提供",
        "provide" to "提供",
        "includes" to "包含",
        "include" to "包含",
        "included" to "已包含",
        "including" to "包括",
        "excludes" to "排除",
        "exclude" to "排除",
        "requires" to "需要",
        "require" to "需要",
        "required" to "必需",
        "recommends" to "推荐",
        "recommend" to "推荐",
        "recommended" to "推荐",
        "ensures" to "确保",
        "ensure" to "确保",
        "avoids" to "避免",
        "avoid" to "避免",
        "tries" to "尝试",
        "try" to "尝试",
        "uses" to "使用",
        "using" to "使用",
        "use" to "使用",
        "works" to "有效",
        "working" to "可用",
        "started" to "已开始",
        "start" to "开始",
        "starts" to "启动",
        "stop" to "停止",
        "stopped" to "已停止",
        "finished" to "已完成",
        "finish" to "完成",
        "completed" to "已完成",
        "complete" to "完成",
        "fail" to "失败",
        "failed" to "失败",
        "failure" to "失败",
        "success" to "成功",
        "successful" to "成功",
        "successfully" to "已成功",
        "handled" to "已处理",
        "handles" to "处理",
        "handle" to "处理",
        "processing" to "处理中",
        "detected" to "已检测",
        "detects" to "检测",
        "detect" to "检测",
        "detection" to "检测",
        "scanned" to "已扫描",
        "scanner" to "扫描器",
        "scan" to "扫描",
        "parsed" to "已解析",
        "parser" to "解析器",
        "parse" to "解析",
        "rendered" to "已渲染",
        "rendering" to "渲染",
        "render" to "渲染",
        "displayed" to "已显示",
        "displays" to "显示",
        "display" to "显示",
        "shown" to "已显示",
        "shows" to "显示",
        "show" to "显示",
        "hidden" to "已隐藏",
        "hides" to "隐藏",
        "hide" to "隐藏",
        "visible" to "可见",
        "invisible" to "不可见",
        "opened" to "已打开",
        "opens" to "打开",
        "open" to "打开",
        "opening" to "打开",
        "closed" to "已关闭",
        "closes" to "关闭",
        "close" to "关闭",
        "closing" to "关闭",
        "selected" to "已选择",
        "selects" to "选择",
        "select" to "选择",
        "choose" to "选择",
        "chosen" to "所选",
        "deselect" to "取消选择",
        "confirmed" to "已确认",
        "confirm" to "确认",
        "cancelled" to "已取消",
        "canceled" to "已取消",
        "cancel" to "取消",
        "applied" to "已应用",
        "applies" to "应用",
        "apply" to "应用",
        "reset" to "重置",
        "resets" to "重置",
        "restarted" to "已重启",
        "restart" to "重启",
        "launched" to "已启动",
        "launch" to "启动",
        "launcher" to "启动器",
        "startup" to "启动",
        "exited" to "已退出",
        "exit" to "退出",
        "quit" to "退出",
        "saved" to "已保存",
        "saves" to "保存",
        "save" to "保存",
        "copied" to "已复制",
        "copies" to "复制",
        "copy" to "复制",
        "pasted" to "已粘贴",
        "paste" to "粘贴",
        "shared" to "已分享",
        "shares" to "分享",
        "share" to "分享",
        "exported" to "已导出",
        "exports" to "导出",
        "export" to "导出",
        "imported" to "已导入",
        "imports" to "导入",
        "import" to "导入",
        "restore" to "恢复",
        "backup" to "备份",
        "backed up" to "已备份",
        "synced" to "已同步",
        "syncs" to "同步",
        "sync" to "同步",
        "synchronization" to "同步",
        "switches" to "切换",
        "switch" to "开关",
        "toggles" to "切换",
        "toggle" to "切换",
        "refreshed" to "已刷新",
        "refreshes" to "刷新",
        "refresh" to "刷新",
        "reload" to "重新加载",
        "reloaded" to "已重新加载",
        "cleared" to "已清空",
        "creates" to "创建",
        "created" to "已创建",
        "create" to "创建",
        "built" to "已构建",
        "builds" to "构建",
        "build" to "构建",
        "compiled" to "已编译",
        "compile" to "编译",
        "tested" to "已测试",
        "tests" to "测试",
        "testing" to "测试",
        "test" to "测试",
        "verified" to "已验证",
        "verify" to "校验",
        "verification" to "校验",
        "checks" to "检查",
        "checked" to "已检查",
        "checking" to "检查中",
        "check" to "检查",
        "reports" to "报告",
        "reported" to "已报告",
        "report" to "报告",
        "releases" to "发布",
        "released" to "已发布",
        "release" to "发布",
        "published" to "已发布",
        "publish" to "发布",
        "installs" to "安装",
        "installed" to "已安装",
        "install" to "安装",
        "installation" to "安装",
        "installer" to "安装器",
        "uninstalled" to "已卸载",
        "uninstall" to "卸载",
        "downloaded" to "已下载",
        "downloads" to "下载",
        "downloading" to "下载中",
        "download" to "下载",
        "upload" to "上传",
        "uploaded" to "已上传",
        "retried" to "已重试",
        "retries" to "重试",
        "retry" to "重试",
        "resumed" to "已恢复",
        "resumes" to "继续",
        "resume" to "继续",
        "paused" to "已暂停",
        "pause" to "暂停",
        "waits" to "等待",
        "wait" to "等待",
        "skipped" to "已跳过",
        "skip" to "跳过",
        "rollback" to "回滚",
        "rolled back" to "已回滚",

        // ================= 名词 / 界面 / 功能 =================
        "crash" to "崩溃",
        "crashes" to "崩溃",
        "crashed" to "崩溃",
        "crashing" to "崩溃",
        "bug" to "问题",
        "bugs" to "问题",
        "error" to "错误",
        "errors" to "错误",
        "issue" to "问题",
        "issues" to "问题",
        "problem" to "问题",
        "problems" to "问题",
        "warning" to "警告",
        "warnings" to "警告",
        "vulnerability" to "漏洞",
        "vulnerabilities" to "漏洞",
        "typo" to "拼写错误",
        "typos" to "拼写错误",
        "regression" to "回归问题",
        "feature" to "功能",
        "features" to "功能",
        "option" to "选项",
        "options" to "选项",
        "setting" to "设置",
        "settings" to "设置",
        "preference" to "偏好设置",
        "preferences" to "偏好设置",
        "screen" to "界面",
        "screens" to "界面",
        "page" to "页面",
        "pages" to "页面",
        "dialog" to "对话框",
        "dialogs" to "对话框",
        "popup" to "弹窗",
        "tooltip" to "提示",
        "button" to "按钮",
        "buttons" to "按钮",
        "card" to "卡片",
        "cards" to "卡片",
        "list" to "列表",
        "lists" to "列表",
        "tab" to "标签页",
        "tabs" to "标签页",
        "title" to "标题",
        "header" to "头部",
        "footer" to "底部",
        "sidebar" to "侧边栏",
        "toolbar" to "工具栏",
        "menu" to "菜单",
        "drawer" to "侧栏",
        "panel" to "面板",
        "section" to "区块",
        "row" to "行",
        "column" to "列",
        "grid" to "网格",
        "table" to "表格",
        "badge" to "徽章",
        "banner" to "横幅",
        "chip" to "标签",
        "slider" to "滑块",
        "input" to "输入",
        "output" to "输出",
        "field" to "字段",
        "progress" to "进度",
        "spinner" to "加载指示器",
        "animation" to "动画",
        "animations" to "动画",
        "transition" to "过渡动画",
        "ripple" to "水波纹",
        "layout" to "布局",
        "responsive" to "响应式",
        "adaptive" to "自适应",
        "dynamic" to "动态",
        "padding" to "内边距",
        "margin" to "外边距",
        "spacing" to "间距",
        "width" to "宽度",
        "height" to "高度",
        "size" to "大小",
        "scale" to "缩放",
        "zoom" to "缩放",
        "rotate" to "旋转",
        "flip" to "翻转",
        "layer" to "图层",
        "overlay" to "浮层",
        "border" to "边框",
        "outline" to "描边",
        "shadow" to "阴影",
        "gradient" to "渐变",
        "palette" to "调色板",
        "transparent" to "透明",
        "transparency" to "透明度",
        "opacity" to "不透明度",
        "blur" to "模糊",
        "glass" to "玻璃",
        "glassmorphism" to "玻璃拟态",
        "rounded" to "圆角",
        "corner" to "圆角",
        "icon" to "图标",
        "icons" to "图标",
        "image" to "图片",
        "images" to "图片",
        "font" to "字体",
        "color" to "颜色",
        "colors" to "颜色",
        "theme" to "主题",
        "themes" to "主题",
        "style" to "样式",
        "styles" to "样式",
        "design" to "设计",
        "response" to "响应",
        "app" to "应用",
        "apps" to "应用",
        "application" to "应用",
        "applications" to "应用",
        "package" to "软件包",
        "packages" to "软件包",
        "apk" to "APK",
        "repository" to "仓库",
        "repositories" to "仓库",
        "repo" to "仓库",
        "repos" to "仓库",
        "github" to "GitHub",
        "git" to "Git",
        "commit" to "提交",
        "commits" to "提交",
        "branch" to "分支",
        "tag" to "标签",
        "tags" to "标签",
        "fork" to "Fork",
        "forks" to "Fork",
        "star" to "Star",
        "stars" to "Star",
        "milestone" to "里程碑",
        "contributor" to "贡献者",
        "contributors" to "贡献者",
        "maintainer" to "维护者",
        "maintainers" to "维护者",
        "author" to "作者",
        "community" to "社区",
        "feedback" to "反馈",
        "sponsor" to "赞助",
        "donate" to "捐赠",
        "license" to "许可证",
        "privacy" to "隐私",
        "telemetry" to "遥测",
        "analytics" to "统计分析",
        "tracking" to "跟踪",
        "ads" to "广告",
        "ad-free" to "无广告",
        "premium" to "高级版",
        "free" to "免费",
        "permission" to "权限",
        "permissions" to "权限",
        "notification" to "通知",
        "notifications" to "通知",
        "channel" to "渠道",
        "widget" to "小组件",
        "widgets" to "小组件",
        "tile" to "磁贴",
        "shortcut" to "快捷方式",
        "shortcuts" to "快捷方式",
        "gesture" to "手势",
        "gestures" to "手势",
        "swipe" to "滑动",
        "scroll" to "滚动",
        "bookmark" to "书签",
        "favorites" to "收藏",
        "favorite" to "收藏",
        "history" to "历史",
        "cache" to "缓存",
        "cached" to "已缓存",
        "clear cache" to "清空缓存",
        "database" to "数据库",
        "query" to "查询",
        "server" to "服务器",
        "client" to "客户端",
        "endpoint" to "端点",
        "endpoints" to "端点",
        "proxy" to "代理",
        "proxies" to "代理",
        "connection" to "连接",
        "connections" to "连接",
        "timeout" to "超时",
        "certificate" to "证书",
        "failover" to "故障转移",
        "fallback" to "回退",
        "network" to "网络",
        "api" to "接口",
        "apis" to "接口",
        "sdk" to "SDK",
        "key" to "密钥",
        "keys" to "密钥",
        "token" to "令牌",
        "tokens" to "令牌",
        "plugin" to "插件",
        "plugins" to "插件",
        "extension" to "扩展",
        "extensions" to "扩展",
        "integration" to "集成",
        "integrated" to "已集成",
        "module" to "模块",
        "modules" to "模块",
        "library" to "库",
        "libraries" to "库",
        "framework" to "框架",
        "runtime" to "运行时",
        "background task" to "后台任务",
        "queue" to "队列",
        "worker" to "工作线程",
        "thread" to "线程",
        "threads" to "线程",
        "async" to "异步",
        "task" to "任务",
        "tasks" to "任务",
        "job" to "任务",
        "schedule" to "调度",
        "scheduled" to "已调度",
        "periodic" to "周期性",
        "interval" to "间隔",
        "frequency" to "频率",
        "configuration" to "配置",
        "config" to "配置",
        "configured" to "已配置",
        "log" to "日志",
        "logs" to "日志",
        "logging" to "日志记录",
        "restore" to "恢复",
        "search" to "搜索",
        "filter" to "筛选",
        "filters" to "筛选",
        "sort" to "排序",
        "loading" to "加载中",
        "available" to "可用",
        "unavailable" to "不可用",
        "now" to "现已",
        "version" to "版本",
        "versions" to "版本",
        "language" to "语言",
        "languages" to "语言",
        "translation" to "翻译",
        "translations" to "翻译",
        "translate" to "翻译",
        "translated" to "已翻译",
        "mirror" to "镜像",
        "mirrors" to "镜像",
        "offline" to "离线",
        "online" to "在线",
        "background" to "后台",
        "foreground" to "前台",
        "service" to "服务",
        "services" to "服务",
        "system" to "系统",
        "android" to "Android",
        "device" to "设备",
        "devices" to "设备",
        "user" to "用户",
        "users" to "用户",
        "developer" to "开发者",
        "developers" to "开发者",
        "security" to "安全",
        "file" to "文件",
        "files" to "文件",
        "folder" to "文件夹",
        "folders" to "文件夹",
        "path" to "路径",
        "storage" to "存储",
        "media" to "媒体",
        "audio" to "音频",
        "video" to "视频",
        "music" to "音乐",
        "player" to "播放器",
        "playback" to "播放",
        "gallery" to "图库",
        "camera" to "相机",
        "photo" to "照片",
        "screenshot" to "截图",
        "screenshots" to "截图",
        "demo" to "演示",
        "example" to "示例",
        "examples" to "示例",
        "guide" to "指南",
        "tutorial" to "教程",
        "docs" to "文档",
        "window" to "窗口",
        "windows" to "窗口",
        "keyboard" to "键盘",
        "mouse" to "鼠标",
        "touch" to "触控",
        "fullscreen" to "全屏",
        "full-screen" to "全屏",
        "picture-in-picture" to "画中画",
        "landscape" to "横屏",
        "portrait" to "竖屏",
        "orientation" to "方向",
        "brightness" to "亮度",
        "volume" to "音量",
        "vibration" to "振动",
        "haptic" to "触感反馈",
        "sound" to "声音",
        "silent" to "静音",
        "mute" to "静音",
        "timer" to "定时器",
        "alarm" to "闹钟",
        "clock" to "时钟",
        "calendar" to "日历",
        "weather" to "天气",
        "location" to "位置",
        "map" to "地图",
        "barcode" to "条形码",
        "clipboard" to "剪贴板",
        "cut" to "剪切",
        "undo" to "撤销",
        "redo" to "重做",
        "edit" to "编辑",
        "editor" to "编辑器",
        "preview" to "预览",
        "view" to "视图",
        "viewer" to "查看器",
        "readme" to "README",
        "changelog" to "更新日志",
        "checksum" to "校验和",
        "checksums" to "校验和",
        "signature" to "签名",
        "certificate" to "证书",
        "beta" to "测试版",
        "alpha" to "内测版",
        "canary" to "金丝雀版",
        "pre-release" to "预发布",
        "prerelease" to "预发布",
        "stable" to "稳定版",
        "nightly" to "每日构建",
        "draft" to "草稿",
        "hotfix" to "紧急修复",
        "patch" to "补丁",
        "minor" to "次要",
        "major" to "主要",
        "initial" to "初始",
        "first" to "首个",
        "last" to "最后",
        "latest" to "最新",
        "old" to "旧",
        "older" to "更旧",
        "newer" to "更新",
        "new" to "新",
        "tiny" to "微小",
        "small" to "小",
        "large" to "大",
        "fast" to "快速",
        "faster" to "更快",
        "slow" to "缓慢",
        "reliable" to "可靠",
        "reliability" to "可靠性",
        "better" to "更好",
        "best" to "最佳",
        "simple" to "简单",
        "simpler" to "更简单",
        "clean" to "清爽",
        "cleaner" to "更清爽",
        "modern" to "现代",
        "proper" to "正确",
        "properly" to "正确地",
        "correctly" to "正确地",
        "incorrectly" to "错误地",
        "automatically" to "自动",
        "automatic" to "自动",
        "auto" to "自动",
        "manually" to "手动",
        "manual" to "手动",
        "full" to "完整",
        "partial" to "部分",
        "optional" to "可选",
        "required" to "必需",
        "experimental" to "实验性",
        "advanced" to "高级",
        "basic" to "基础",
        "detailed" to "详细",
        "details" to "详情",
        "summary" to "摘要",
        "note" to "注意",
        "notes" to "说明",
        "important" to "重要",
        "custom" to "自定义",
        "customize" to "自定义",
        "default" to "默认",
        "reset" to "重置",
        "select" to "选择",
        "all" to "全部",
        "some" to "一些",
        "several" to "若干",
        "many" to "许多",
        "multiple" to "多个",
        "single" to "单个",
        "first" to "第一",
        "second" to "第二",
        "last" to "最后",
        "next" to "下一个",
        "previous" to "上一个",
        "current" to "当前",
        "local" to "本地",
        "remote" to "远程",
        "internal" to "内部",
        "external" to "外部",
        "public" to "公开",
        "private" to "私有",
        "global" to "全局",
        "shared" to "共享",
        "separate" to "独立",
        "independent" to "独立",
        "native" to "原生",
        "web" to "网页",
        "online" to "在线",
        "android" to "Android",
        "kotlin" to "Kotlin",
        "java" to "Java",
        "gradle" to "Gradle",
        "compose" to "Compose",
        "room" to "Room",
        "okhttp" to "OkHttp",
        "retrofit" to "Retrofit",
        "haze" to "Haze",
        "markwon" to "Markwon",
        "shizuku" to "Shizuku",
        "workmanager" to "WorkManager",

        // ================= 功能词 / 连接词 =================
        "a" to "",
        "an" to "",
        "the" to "",
        "is" to "为",
        "are" to "为",
        "was" to "已",
        "were" to "已",
        "be" to "为",
        "been" to "已",
        "being" to "正在",
        "has" to "已",
        "have" to "已",
        "had" to "已",
        "will" to "将",
        "would" to "将",
        "can" to "可以",
        "could" to "可以",
        "should" to "应",
        "may" to "可能",
        "might" to "可能",
        "must" to "必须",
        "do" to "",
        "does" to "",
        "did" to "",
        "not" to "不",
        "no" to "无",
        "yes" to "是",
        "and" to "和",
        "or" to "或",
        "but" to "但",
        "if" to "如果",
        "then" to "然后",
        "else" to "否则",
        "when" to "当",
        "while" to "同时",
        "where" to "其中",
        "which" to "其",
        "that" to "该",
        "this" to "此",
        "these" to "这些",
        "those" to "那些",
        "it" to "它",
        "its" to "其",
        "their" to "其",
        "they" to "它们",
        "them" to "它们",
        "your" to "你的",
        "you" to "你",
        "we" to "我们",
        "our" to "我们的",
        "us" to "我们",
        "for" to "用于",
        "with" to "与",
        "without" to "无需",
        "from" to "从",
        "to" to "至",
        "into" to "到",
        "onto" to "到",
        "in" to "在",
        "on" to "在",
        "at" to "在",
        "by" to "由",
        "about" to "关于",
        "over" to "超过",
        "after" to "之后",
        "before" to "之前",
        "during" to "期间",
        "through" to "通过",
        "via" to "通过",
        "per" to "每",
        "of" to "的",
        "as" to "作为",
        "than" to "比",
        "more" to "更",
        "most" to "最",
        "less" to "更少",
        "very" to "非常",
        "only" to "仅",
        "also" to "也",
        "still" to "仍然",
        "again" to "再次",
        "already" to "已经",
        "just" to "刚刚",
        "too" to "也",
        "both" to "两者",
        "each" to "每个",
        "every" to "每个",
        "other" to "其他",
        "others" to "其他",
        "another" to "另一个",
        "such" to "此类",
        "same" to "相同",
        "different" to "不同",
        "here" to "此处",
        "there" to "此处",
        "please" to "请",
        "thanks" to "感谢",
        "thank" to "感谢",
        "e.g." to "例如",
        "etc." to "等",
        "i.e." to "即",
        "vs." to "对比",
        "vs" to "对比",
        "v" to "对比",
    ).distinctBy { it.first.lowercase() }.sortedByDescending { it.first.length }

    private val lookup: Map<String, String> = PHRASES.associate { it.first.lowercase() to it.second }

    private val wordRegex: Regex = Regex(
        "(?i)(?<![A-Za-z0-9_])(?:" +
            PHRASES.joinToString("|") { Regex.escape(it.first) } +
            ")(?![A-Za-z0-9_])",
    )

    private val PLACEHOLDER = Regex("\uE000(\\d+)\uE001")
    private val LINK = Regex("(!?)\\[([^\\]]*)]\\(([^)\\s]+)(\\s+\"[^\"]*\")?\\)")
    private val INLINE_CODE = Regex("`[^`\\n]+`")
    private val FENCE = Regex("```[\\s\\S]*?```")
    private val URL = Regex("https?://[^\\s<>()]+")
    private val HTML_TAG = Regex("</?[A-Za-z][^>]*>")
    private val VERSION = Regex("(?<![A-Za-z0-9_])v?\\d+(?:\\.\\d+){1,3}(?:[-+][A-Za-z0-9._-]+)?(?![A-Za-z0-9_])")
    private val REF = Regex("(?<![A-Za-z0-9_])(?:#[0-9]+|@[A-Za-z0-9_-]+)")
    private val FILE_NAME = Regex(
        "(?<![A-Za-z0-9_/])[A-Za-z0-9_.-]+\\.(?:kt|kts|java|apk|aab|json|xml|md|txt|gradle|png|jpg|jpeg|svg|webp|zip|tar|gz|sh|bat|py|js|ts|tsx|go|rs|c|cpp|h|so|jar|yml|yaml|toml|properties)(?![A-Za-z0-9_])",
    )
    private val LINE_PREFIX = Regex(
        "^(\\s*(?:(?:#{1,6}\\s+)|(?:>\\s?)|(?:(?:[-*+]|\\d+[.)])\\s+(?:\\[[ xX]]\\s+)?))*)",
    )
    private val TRAILING_PUNCT = Regex("([.!]+)\\s*$")
    private val CJK = Regex("[\\u4e00-\\u9fff]")

    val entryCount: Int get() = PHRASES.size

    val supportedNote: String
        get() = "内置 $entryCount 条常见更新日志术语/短语与常见句式模板（英文 → 简体中文），保留 Markdown 结构、代码块、链接、版本号与 issue 编号；全程离线、不联网，无需 Google 服务。"

    fun translate(text: String, targetLanguage: String): GlossaryResult {
        if (text.isBlank()) return GlossaryResult(true, text)
        if (!targetLanguage.lowercase().startsWith("zh")) return GlossaryResult(true, text)
        return runCatching { GlossaryResult(true, translateMarkdown(text)) }
            .getOrElse { GlossaryResult(false, "", it.message ?: "离线翻译失败") }
    }

    internal fun translateMarkdown(text: String): String {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        // 先保护代码围栏（主应用已按 ``` 分段传入，这里兼容直接调用）
        val fences = mutableListOf<String>()
        var withPlaceholders = FENCE.replace(normalized) { match ->
            addPlaceholder(fences, match.value)
        }
        val lines = withPlaceholders.split("\n")
        val translated = lines.joinToString("\n") { line ->
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> line
                Regex("^[-*_\\s|:]+$").matches(trimmed) -> line // 分隔线 / 表格分隔行
                else -> {
                    val prefixMatch = LINE_PREFIX.find(line)
                    val prefix = prefixMatch?.value.orEmpty()
                    val body = line.removePrefix(prefix)
                    if (body.isBlank()) line else prefix + translateSegment(body)
                }
            }
        }
        return restorePlaceholders(translated, fences)
    }

    private fun translateSegment(raw: String): String {
        val saved = mutableListOf<String>()
        val protectedText = protectInline(raw, saved)
        val trimmed = protectedText.trim()
        if (trimmed.isEmpty()) return raw

        val trailing = TRAILING_PUNCT.find(trimmed)
        val suffix = when {
            trailing == null -> ""
            trailing.groupValues[1].contains('!') -> "！"
            else -> "。"
        }
        val core = if (trailing != null) trimmed.removeRange(trailing.range) else trimmed

        val translatedCore = translateCore(core)
        if (translatedCore == null) return restorePlaceholders(protectedText, saved)
        val finished = cleanup(translatedCore) + suffix
        return restorePlaceholders(finished, saved)
    }

    /** 返回 null 表示整行没有可翻译内容，保留原样。 */
    private fun translateCore(core: String): String? {
        if (core.isBlank()) return null
        applyTemplate(core)?.let { return it }
        val worded = cleanup(translateWords(core))
        return if (CJK.containsMatchIn(worded)) worded else null
    }

    private fun protectInline(text: String, saved: MutableList<String>): String {
        var result = LINK.replace(text) { match ->
            val bang = match.groupValues[1]
            val label = match.groupValues[2]
            val target = match.groupValues[3] + match.groupValues[4]
            if (bang.isNotEmpty()) {
                addPlaceholder(saved, match.value)
            } else {
                val translatedLabel = translateSegment(label)
                addPlaceholder(saved, "[$translatedLabel]($target)")
            }
        }
        fun protect(regex: Regex, transform: (String) -> String = { it }) {
            result = regex.replace(result) { match -> addPlaceholder(saved, transform(match.value)) }
        }
        protect(INLINE_CODE)
        protect(URL)
        protect(HTML_TAG)
        protect(VERSION)
        protect(REF)
        protect(FILE_NAME)
        return result
    }

    private fun addPlaceholder(saved: MutableList<String>, value: String): String {
        val index = saved.size
        saved += value
        return "\uE000$index\uE001"
    }

    private fun restorePlaceholders(text: String, saved: MutableList<String>): String {
        var result = text
        var guard = 0
        while (guard++ < 6 && PLACEHOLDER.containsMatchIn(result)) {
            val next = PLACEHOLDER.replace(result) { match ->
                saved.getOrNull(match.groupValues[1].toIntOrNull() ?: -1) ?: match.value
            }
            if (next == result) break
            result = next
        }
        return result
    }

    private fun translateWords(text: String): String =
        wordRegex.replace(text) { match -> lookup[match.value.lowercase()] ?: match.value }

    private fun trRaw(value: String): String = translateWords(value).let(::cleanup)

    /** 翻译从句并按中文语序调整「动作 + in/with + 对象」结构。 */
    private fun trClause(value: String): String {
        val trimmed = value.trim()
        val loc = Regex("^(.+?)\\s+(?:in|on|under|within)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(trimmed)
        if (loc != null) {
            return "在${trRaw(loc.groupValues[2])}中${trRaw(loc.groupValues[1])}"
        }
        val withVal = Regex("^(.+?)\\s+with\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(trimmed)
        if (withVal != null) {
            return "使用${trRaw(withVal.groupValues[2])}${trRaw(withVal.groupValues[1])}"
        }
        return trRaw(trimmed)
    }

    private fun applyTemplate(core: String): String? {
        fun match(pattern: String, block: (MatchResult) -> String): String? {
            val m = Regex(pattern, RegexOption.IGNORE_CASE).matchEntire(core) ?: return null
            val out = block(m)
            val cleaned = cleanup(out)
            return if (CJK.containsMatchIn(cleaned)) cleaned else null
        }
        match("^(?:added|add|adds|introduced|introduce)\\s+support\\s+for\\s+(.+)$") { m ->
            "新增对 ${trRaw(m.groupValues[1])} 的支持"
        }?.let { return it }
        match("^(?:added|add|adds|introduced|introduce)\\s+(.+)$") { m ->
            "新增 ${trRaw(m.groupValues[1])}"
        }?.let { return it }
        match("^(?:fixed|fix|fixes)\\s+(?:a\\s+|an\\s+|the\\s+)?crash\\s+(?:when|on|in|with)\\s+(.+)$") { m ->
            "修复${trClause(m.groupValues[1])}时的崩溃"
        }?.let { return it }
        match("^(?:fixed|fix|fixes)\\s+(?:a\\s+|an\\s+|the\\s+)?(?:bug|issue|problem)\\s+where\\s+(.+)$") { m ->
            "修复${trClause(m.groupValues[1])}的问题"
        }?.let { return it }
        match("^(?:fixed|fix|fixes)\\s+(?:a\\s+|an\\s+|the\\s+)?(?:bug|issue|problem)\\s+with\\s+(.+)$") { m ->
            "修复${trRaw(m.groupValues[1])}相关的问题"
        }?.let { return it }
        match("^(?:fixed|fix|fixes)\\s+(.+)$") { m ->
            "修复 ${trRaw(m.groupValues[1])}"
        }?.let { return it }
        match("^(?:improved|improve|improves|optimized|optimize|optimizes)\\s+(.+)$") { m ->
            "优化 ${trRaw(m.groupValues[1])}"
        }?.let { return it }
        match("^(?:bumped|bump|bumps|upgraded|upgrade|upgrades)\\s+(.+?)\\s+from\\s+(.+?)\\s+to\\s+(.+)$") { m ->
            "将 ${trRaw(m.groupValues[1])} 从 ${trRaw(m.groupValues[2])} 升级至 ${trRaw(m.groupValues[3])}"
        }?.let { return it }
        match("^(?:bumped|bump|bumps|upgraded|upgrade|upgrades)\\s+(.+?)\\s+to\\s+(.+)$") { m ->
            "将 ${trRaw(m.groupValues[1])} 升级至 ${trRaw(m.groupValues[2])}"
        }?.let { return it }
        match("^(?:updated|update|updates)\\s+(.+?)\\s+to\\s+(.+)$") { m ->
            "将 ${trRaw(m.groupValues[1])} 更新至 ${trRaw(m.groupValues[2])}"
        }?.let { return it }
        match("^(?:updated|update|updates)\\s+(.+)$") { m ->
            "更新 ${trRaw(m.groupValues[1])}"
        }?.let { return it }
        match("^(?:removed|remove|removes|deleted|delete|deletes)\\s+(.+)$") { m ->
            "移除 ${trRaw(m.groupValues[1])}"
        }?.let { return it }
        match("^(?:deprecated|deprecate|deprecates)\\s+(.+)$") { m ->
            "弃用 ${trRaw(m.groupValues[1])}"
        }?.let { return it }
        match("^(?:replaced|replace|replaces)\\s+(.+?)\\s+with\\s+(.+)$") { m ->
            "用 ${trRaw(m.groupValues[2])} 替换 ${trRaw(m.groupValues[1])}"
        }?.let { return it }
        match("^(?:migrated|migrate|migrates)\\s+(.+?)\\s+to\\s+(.+)$") { m ->
            "将 ${trRaw(m.groupValues[1])} 迁移至 ${trRaw(m.groupValues[2])}"
        }?.let { return it }
        match("^(?:reduced|reduce|reduces)\\s+(.+?)\\s+by\\s+(.+)$") { m ->
            "将 ${trRaw(m.groupValues[1])} 减少了 ${trRaw(m.groupValues[2])}"
        }?.let { return it }
        match("^(?:increased|increase|increases)\\s+(.+?)\\s+by\\s+(.+)$") { m ->
            "将 ${trRaw(m.groupValues[1])} 增加了 ${trRaw(m.groupValues[2])}"
        }?.let { return it }
        match("^(?:you can now|users can now|now you can)\\s+(.+)$") { m ->
            "现在可以 ${trRaw(m.groupValues[1])}"
        }?.let { return it }
        match("^(.+?)\\s+can now\\s+(.+)$") { m ->
            "${trRaw(m.groupValues[1])} 现在可以 ${trRaw(m.groupValues[2])}"
        }?.let { return it }
        match("^(.+?)\\s+now supports\\s+(.+)$") { m ->
            "${trRaw(m.groupValues[1])} 现已支持 ${trRaw(m.groupValues[2])}"
        }?.let { return it }
        match("^(.+?)\\s+is now\\s+(available|supported|fixed|removed|deprecated)$") { m ->
            val verb = when (m.groupValues[2].lowercase()) {
                "available" -> "现已可用"
                "supported" -> "现已支持"
                "fixed" -> "已修复"
                "removed" -> "已移除"
                else -> "已弃用"
            }
            "${trRaw(m.groupValues[1])} $verb"
        }?.let { return it }
        match("^(.+?)\\s+is\\s+deprecated$") { m ->
            "${trRaw(m.groupValues[1])} 已弃用"
        }?.let { return it }
        match("^(?:please)\\s+(.+)$") { m ->
            "请 ${trRaw(m.groupValues[1])}"
        }?.let { return it }
        match("^(?:now supports|supports|support)\\s+for\\s+(.+)$") { m ->
            "支持 ${trRaw(m.groupValues[1])}"
        }?.let { return it }
        match("^(?:now supports|supports|support)\\s+(.+)$") { m ->
            "支持 ${trRaw(m.groupValues[1])}"
        }?.let { return it }
        match("^(?:no longer)\\s+(.+)$") { m ->
            "不再 ${trRaw(m.groupValues[1])}"
        }?.let { return it }
        return null
    }

    private fun cleanup(text: String): String {
        var out = text
        out = out.replace(Regex("(?<=[\\u4e00-\\u9fff])\\s+(?=[\\u4e00-\\u9fff])"), "")
        out = out.replace(Regex("\\s+([，。！？；：、）》】”’])"), "$1")
        out = out.replace(Regex("([（《【“‘])\\s+"), "$1")
        out = out.replace(Regex("(?<=[\\u4e00-\\u9fff])\\s*,\\s*"), "，")
        out = out.replace(Regex("(?<=[\\u4e00-\\u9fff])\\s*;\\s*"), "；")
        out = out.replace(Regex("(?<=[\\u4e00-\\u9fff])\\s*:\\s*"), "：")
        out = out.replace(Regex("(?<=[\\u4e00-\\u9fff])\\s*!\\s*"), "！")
        out = out.replace(Regex("(?<=[\\u4e00-\\u9fff])\\s*\\?\\s*"), "？")
        out = out.replace(Regex("(?<=[，。！？；：、])\\s+(?=[\\u4e00-\\u9fff])"), "")
        out = out.replace(Regex("[ \\t]{2,}"), " ")
        return out.trim()
    }
}
