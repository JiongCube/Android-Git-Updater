package com.github.updatemanager.feature.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.updatemanager.core.apk.ApkInspector
import com.github.updatemanager.core.apk.ApkScanner
import com.github.updatemanager.core.apk.ApkSignatures
import com.github.updatemanager.core.apk.AssetMatcher
import com.github.updatemanager.core.apk.UpdateResolver
import com.github.updatemanager.core.apk.VersionExtractor
import com.github.updatemanager.core.download.DownloadCenter
import com.github.updatemanager.core.download.DownloadRequest
import com.github.updatemanager.core.download.startDownloadNotification
import com.github.updatemanager.core.model.AppBinding
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.DownloadProgress
import com.github.updatemanager.core.model.DownloadStatus
import com.github.updatemanager.core.model.HomeWidgetTrigger
import com.github.updatemanager.core.model.InstalledApp
import com.github.updatemanager.core.model.AssetRule
import com.github.updatemanager.core.model.MirrorKind
import com.github.updatemanager.core.model.PackageEventBus
import com.github.updatemanager.core.model.ReleaseInfo
import com.github.updatemanager.core.model.RepoRef
import com.github.updatemanager.core.model.RepoRefParser
import com.github.updatemanager.core.model.RepoSummary
import com.github.updatemanager.core.model.SignatureVerdict
import com.github.updatemanager.core.model.UpdateCandidate
import com.github.updatemanager.core.model.UpdateStatus
import com.github.updatemanager.core.network.GithubRepository
import com.github.updatemanager.core.storage.AppVersionHistoryRepository
import com.github.updatemanager.core.storage.AssetRuleRepository
import com.github.updatemanager.core.storage.SettingsStore
import com.github.updatemanager.core.storage.SignatureRepository
import com.github.updatemanager.core.storage.SkippedVersionRepository
import com.github.updatemanager.core.storage.WatchRepository
import com.github.updatemanager.core.storage.db.SkippedVersionEntity
import com.github.updatemanager.core.storage.isTrackOnlyBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

enum class PromptStatus { READY, DOWNGRADE, ALREADY_INSTALLED, INVALID_APK, PACKAGE_MISMATCH, SIGNATURE_MISMATCH }

enum class HomeFilter(val label: String) {
    ALL("全部"),
    UPDATABLE("可更新"),
    SKIPPED("已跳过"),
    TRACK_ONLY("仅关注"),
    OTHER("其他"),
}

data class InstallPrompt(
    val taskId: String,
    val apkPath: String,
    val packageName: String,
    val appLabel: String,
    val apkVersionName: String,
    val apkVersionCode: Long,
    val installedVersionCode: Long,
    val signatureVerdict: SignatureVerdict,
    val status: PromptStatus,
    val message: String,
)

/** 「单独检测某一仓库」的结果：仅查询该仓库 Releases，不要求绑定应用、也不写入关注列表。 */
data class RepoQuickCheckResult(
    val repoFullName: String,
    val description: String = "",
    val stars: Int = 0,
    val forks: Int = 0,
    val releaseCount: Int = 0,
    val latestTag: String = "",
    val latestTitle: String = "",
    val latestPublishedAt: String? = null,
    val latestPrerelease: Boolean = false,
    val assetName: String? = null,
    val assetSize: Long = 0L,
    val boundPackageName: String = "",
    val boundSummary: String? = null,
)

data class HomeUiState(
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val candidates: List<UpdateCandidate> = emptyList(),
    val bindings: List<AppBinding> = emptyList(),
    val error: String? = null,
    val message: String? = null,
    val downloads: Map<String, DownloadProgress> = emptyMap(),
    val showBindDialog: Boolean = false,
    val availableApps: List<InstalledApp> = emptyList(),
    val selectedApp: InstalledApp? = null,
    val repoInput: String = "",
    val bindIncludePrerelease: Boolean = false,
    val bindError: String? = null,
    val bindTrackOnly: Boolean = false,
    val repoSuggestions: List<RepoSummary> = emptyList(),
    val suggestingRepos: Boolean = false,
    val installPrompt: InstallPrompt? = null,
    val quickCheckOpen: Boolean = false,
    val quickCheckInput: String = "",
    val quickCheckLoading: Boolean = false,
    val quickCheckError: String? = null,
    val quickCheckResult: RepoQuickCheckResult? = null,
    val homeFilter: HomeFilter = HomeFilter.ALL,
    val searchQuery: String = "",
    val lastCheckAt: Long = 0L,
    val refreshProgress: String? = null,
    val recommendations: List<RepoSummary> = emptyList(),
    val recLoading: Boolean = false,
    val recPage: Int = 0,
    val recError: String? = null,
    /** 正在单独检查更新的应用包名集合（卡片内显示转圈）。 */
    val checkingPackages: Set<String> = emptySet(),
) {
    val pendingCount: Int
        get() = candidates.count {
            it.status == UpdateStatus.UPDATE_AVAILABLE || it.status == UpdateStatus.PRERELEASE_AVAILABLE
        }
}

class HomeViewModel(
    private val appContext: Context,
    private val scanner: ApkScanner,
    private val inspector: ApkInspector,
    private val watchRepo: WatchRepository,
    private val github: GithubRepository,
    private val signatureRepo: SignatureRepository,
    private val assetRuleRepo: AssetRuleRepository,
    private val skippedRepo: SkippedVersionRepository,
    private val versionHistoryRepo: AppVersionHistoryRepository,
    private val settingsStore: SettingsStore,
) : ViewModel() {

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private val processedCompletions = ConcurrentHashMap.newKeySet<String>()

    init {
        viewModelScope.launch {
            watchRepo.observeBindings().collect { bindings ->
                _state.update { it.copy(bindings = bindings) }
            }
        }
        viewModelScope.launch {
            DownloadCenter.manager.tasks.collect { tasks ->
                _state.update { it.copy(downloads = tasks) }
                tasks.values.forEach { task ->
                    when {
                        task.status == DownloadStatus.COMPLETED && !task.filePath.isNullOrBlank() -> {
                            if (processedCompletions.add(task.taskId)) {
                                launch { handleDownloaded(task, File(task.filePath)) }
                            }
                        }
                        task.status == DownloadStatus.FAILED -> {
                            processedCompletions.remove(task.taskId)
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            settingsStore.lastCheckAt.collect { at -> _state.update { it.copy(lastCheckAt = at) } }
        }
        // 系统安装/卸载广播后自动刷新本机版本与候选状态
        viewModelScope.launch {
            PackageEventBus.events.collect { tick ->
                if (tick > 0L && !_state.value.refreshing) refresh(forceRefresh = false)
            }
        }
        // 推荐应用（不阻塞首屏检查）
        viewModelScope.launch { loadRecommendationsInternal(next = false) }
        refresh(forceRefresh = true)
    }

    fun setHomeFilter(filter: HomeFilter) = _state.update { it.copy(homeFilter = filter) }

    fun setSearchQuery(query: String) = _state.update { it.copy(searchQuery = query) }

    // region 推荐 / 开屏缓存与渐进刷新

    fun nextRecommendations() {
        viewModelScope.launch { loadRecommendationsInternal(next = true) }
    }

    private suspend fun loadRecommendationsInternal(next: Boolean) {
        if (_state.value.recLoading) return
        val page = if (next) (_state.value.recPage + 1) % 4 else _state.value.recPage
        _state.update { it.copy(recLoading = true, recError = null, recPage = page) }
        try {
            val items = github.searchRepositories(
                query = "android in:name,description,topics stars:>300",
                limit = 8,
                sort = "stars",
                order = "desc",
                page = page + 1,
            )
            _state.update { it.copy(recLoading = false, recommendations = items) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLogger.warn("Home", "加载推荐应用失败", e.message)
            _state.update { it.copy(recLoading = false, recError = e.message ?: "推荐加载失败") }
        }
    }

    /** 用本地 Release 缓存快速构造候选（不联网），供开屏/刷新期间立即展示。 */
    private suspend fun cachedCandidate(
        binding: AppBinding,
        installedByPkg: Map<String, InstalledApp>,
        rules: List<AssetRule>,
        skipped: Map<String, SkippedVersionEntity>,
    ): UpdateCandidate? {
        val ref = RepoRefParser.parse(binding.repoFullName) ?: return null
        val releases = github.getCachedReleases(ref) ?: return null
        val trackOnly = isTrackOnlyBinding(binding)
        val installedApp = if (trackOnly) null else installedByPkg[binding.packageName]
        val includePre = watchRepo.findWatch(ref.fullName)?.includePrerelease ?: false
        val app = installedApp ?: InstalledApp(
            packageName = binding.packageName,
            label = binding.appLabel.ifBlank { if (trackOnly) ref.name else binding.packageName },
            versionName = binding.installedVersionName,
            versionCode = binding.installedVersionCode,
            signerSha256 = binding.signerSha256,
        )
        return mapCandidate(binding, ref, app, installedApp, releases, includePre, trackOnly, rules, skipped)
    }

    private fun mapCandidate(
        binding: AppBinding,
        ref: RepoRef,
        app: InstalledApp,
        installedApp: InstalledApp?,
        releases: List<ReleaseInfo>,
        includePrerelease: Boolean,
        trackOnly: Boolean,
        rules: List<AssetRule>,
        skipped: Map<String, SkippedVersionEntity>,
    ): UpdateCandidate {
        if (trackOnly) {
            return buildTrackOnlyCandidate(binding, ref, app, releases, includePrerelease, rules)
        }
        val resolved = UpdateResolver.resolve(app, ref, releases, includePrerelease, rules)
        val skip = skipped["${app.packageName}@${ref.fullName}"]
        return when {
            installedApp == null -> resolved.copy(
                status = UpdateStatus.UNKNOWN,
                message = "本机未安装该应用（或系统不可见），无法确认当前版本",
            )
            skip != null && resolved.releaseTag == skip.tagName &&
                (resolved.status == UpdateStatus.UPDATE_AVAILABLE || resolved.status == UpdateStatus.PRERELEASE_AVAILABLE) ->
                resolved.copy(
                    status = UpdateStatus.SKIPPED,
                    message = "已跳过版本 ${skip.tagName}（后续新版本仍会提醒，可取消跳过）",
                )
            else -> resolved
        }
    }

    /** 检查单个绑定仓库（联网）；返回候选，失败返回 ERROR 候选。 */
    private suspend fun checkBinding(
        binding: AppBinding,
        installedByPkg: Map<String, InstalledApp>,
        rules: List<AssetRule>,
        skipped: Map<String, SkippedVersionEntity>,
        forceRefresh: Boolean,
    ): UpdateCandidate? {
        val ref = RepoRefParser.parse(binding.repoFullName) ?: return null
        val trackOnly = isTrackOnlyBinding(binding)
        val installedApp = if (trackOnly) null else installedByPkg[binding.packageName]
        if (installedApp != null) {
            recordVersionChangeIfAny(binding, installedApp, ref.fullName, "check")
            watchRepo.refreshBindingSnapshot(installedApp)
            if (!installedApp.signerSha256.isNullOrBlank()) {
                signatureRepo.verify(installedApp.packageName, installedApp.signerSha256, "installed")
            }
        }
        val includePre = watchRepo.findWatch(ref.fullName)?.includePrerelease ?: false
        val app = installedApp ?: InstalledApp(
            packageName = binding.packageName,
            label = binding.appLabel.ifBlank { if (trackOnly) ref.name else binding.packageName },
            versionName = binding.installedVersionName,
            versionCode = binding.installedVersionCode,
            signerSha256 = binding.signerSha256,
        )
        return try {
            val releases = github.getReleases(ref, forceRefresh)
            watchRepo.markChecked(ref.fullName, null)
            mapCandidate(binding, ref, app, installedApp, releases, includePre, trackOnly, rules, skipped)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val msg = e.message ?: "拉取 Release 失败"
            watchRepo.markChecked(ref.fullName, msg)
            UpdateCandidate(
                packageName = app.packageName,
                appLabel = app.label,
                repoFullName = ref.fullName,
                installedVersionName = app.versionName,
                installedVersionCode = app.versionCode,
                status = UpdateStatus.ERROR,
                message = msg,
                trackOnly = trackOnly,
            )
        }
    }

    fun refresh(forceRefresh: Boolean = true) {
        if (_state.value.refreshing) return
        viewModelScope.launch {
            AppLogger.info("Home", "开始检查更新", if (forceRefresh) "强制刷新网络数据" else "优先使用本地缓存")
            _state.update {
                it.copy(
                    loading = it.candidates.isEmpty(),
                    refreshing = true,
                    error = null,
                    refreshProgress = "准备检查…",
                )
            }
            try {
                val installed = scanner.scan(includeSystem = false)
                val installedByPkg = installed.associateBy { it.packageName }
                val bindings = watchRepo.observeBindings().first()
                val rules = assetRuleRepo.rules()
                val skipped = runCatching { skippedRepo.getAll() }
                    .getOrDefault(emptyList())
                    .associateBy { "${it.packageName}@${it.repoFullName}" }

                // 1) 先用本地缓存立即展示（不联网），检查期间界面可正常浏览、打开详情、绑定/解绑
                val merged = LinkedHashMap<String, UpdateCandidate>()
                for (binding in bindings) {
                    val cached = cachedCandidate(binding, installedByPkg, rules, skipped)
                    if (cached != null) merged[cached.packageName] = cached
                }
                if (merged.isNotEmpty()) {
                    _state.update {
                        it.copy(
                            candidates = merged.values.sortedBy { c -> c.appLabel.lowercase() },
                            loading = false,
                        )
                    }
                }

                // 2) 最多 3 个仓库并发检查，每完成一个就刷新界面（不必等全部结束）
                var firstError: String? = null
                val total = bindings.size
                val progressCounter = AtomicInteger(0)
                coroutineScope {
                    val gate = Semaphore(3)
                    bindings.map { binding ->
                        launch {
                            gate.withPermit {
                                val order = progressCounter.incrementAndGet()
                                _state.update {
                                    it.copy(refreshProgress = "正在检查 $order/$total：${binding.appLabel.ifBlank { binding.repoFullName }}")
                                }
                                val candidate = checkBinding(binding, installedByPkg, rules, skipped, forceRefresh)
                                if (candidate != null) {
                                    val previous = merged[candidate.packageName]
                                    if (candidate.status == UpdateStatus.ERROR && previous != null) {
                                        // 网络刷新失败时保留缓存内容，只补充失败提示
                                        merged[candidate.packageName] = previous.copy(
                                            message = listOfNotNull(previous.message, "刷新失败：${candidate.message}").joinToString(" · "),
                                        )
                                        if (firstError == null) firstError = candidate.message
                                    } else {
                                        merged[candidate.packageName] = candidate
                                        if (candidate.status == UpdateStatus.ERROR && firstError == null) firstError = candidate.message
                                    }
                                    _state.update {
                                        it.copy(
                                            candidates = merged.values.sortedBy { c -> c.appLabel.lowercase() },
                                            loading = false,
                                        )
                                    }
                                }
                            }
                        }
                    }.joinAll()
                }
                val activePkgs = bindings.map { it.packageName }.toSet()
                val finalList = merged.values
                    .filter { it.packageName in activePkgs }
                    .sortedBy { it.appLabel.lowercase() }
                val pending = finalList.count { it.status == UpdateStatus.UPDATE_AVAILABLE || it.status == UpdateStatus.PRERELEASE_AVAILABLE }
                val now = System.currentTimeMillis()
                runCatching { settingsStore.setLastCheckAt(now) }
                AppLogger.info(
                    "Home",
                    "检查更新完成",
                    "绑定 ${bindings.size} 个应用，可更新 $pending 个，已跳过 ${finalList.count { it.status == UpdateStatus.SKIPPED }} 个" +
                        if (firstError != null) "，部分失败：$firstError" else "",
                )
                HomeWidgetTrigger.notifySummary(pending, bindings.size)
                _state.update {
                    it.copy(
                        candidates = finalList,
                        bindings = bindings,
                        loading = false,
                        refreshing = false,
                        error = firstError,
                        refreshProgress = null,
                        lastCheckAt = now,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLogger.error("Home", "检查更新失败", e)
                _state.update {
                    it.copy(
                        loading = false,
                        refreshing = false,
                        refreshProgress = null,
                        error = e.message ?: "检查更新失败",
                    )
                }
            }
        }
    }

    /**
     * 单独检查某一个已绑定应用：强制刷新该仓库 Releases（走镜像路由与 ETag），
     * 只更新对应卡片，不阻塞/不影响其他应用，并记录检查时间。
     */
    fun checkSingle(candidate: UpdateCandidate) {
        val pkg = candidate.packageName
        if (pkg in _state.value.checkingPackages) return
        _state.update { it.copy(checkingPackages = it.checkingPackages + pkg) }
        viewModelScope.launch {
            try {
                val bindings = watchRepo.observeBindings().first()
                val binding = bindings.firstOrNull { it.packageName == pkg }
                    ?: bindings.firstOrNull { it.repoFullName == candidate.repoFullName && it.trackOnly == candidate.trackOnly }
                if (binding == null) {
                    _state.update { it.copy(message = "${candidate.appLabel} 已解绑，无法检查") }
                    return@launch
                }
                val installed = if (candidate.trackOnly) null else scanner.find(pkg)
                val installedByPkg = if (installed != null) mapOf(pkg to installed) else emptyMap()
                val rules = assetRuleRepo.rules()
                val skipped = runCatching { skippedRepo.getAll() }
                    .getOrDefault(emptyList())
                    .associateBy { "${it.packageName}@${it.repoFullName}" }
                val checked = checkBinding(binding, installedByPkg, rules, skipped, forceRefresh = true)
                if (checked == null) {
                    _state.update { it.copy(message = "${candidate.appLabel} 检查失败：无法解析仓库地址") }
                    return@launch
                }
                val previous = _state.value.candidates.firstOrNull { it.packageName == pkg }
                val mergedCandidate = if (checked.status == UpdateStatus.ERROR && previous != null) {
                    previous.copy(message = listOfNotNull(previous.message, "刷新失败：${checked.message}").joinToString(" · "))
                } else {
                    checked
                }
                val now = System.currentTimeMillis()
                val summary = when (checked.status) {
                    UpdateStatus.UPDATE_AVAILABLE, UpdateStatus.PRERELEASE_AVAILABLE ->
                        "发现新版本 ${checked.targetVersionName ?: checked.releaseTag ?: ""}".trim()
                    UpdateStatus.UP_TO_DATE -> "已是最新版本"
                    UpdateStatus.NO_ASSET -> "最新版本没有匹配的 APK 附件"
                    UpdateStatus.SKIPPED -> "当前版本已跳过"
                    UpdateStatus.TRACK_ONLY -> "已刷新最新版本 ${checked.targetVersionName ?: checked.releaseTag ?: ""}".trim()
                    UpdateStatus.UNKNOWN -> "本机未检测到该应用"
                    UpdateStatus.ERROR -> "检查失败：${checked.message ?: "网络错误"}"
                }
                _state.update { s ->
                    s.copy(
                        candidates = s.candidates
                            .map { if (it.packageName == pkg) mergedCandidate else it }
                            .sortedBy { it.appLabel.lowercase() },
                        lastCheckAt = now,
                        message = "${candidate.appLabel}：$summary",
                    )
                }
                runCatching { settingsStore.setLastCheckAt(now) }
                AppLogger.info("Home", "单独检查完成：${candidate.appLabel}", "$summary（${candidate.repoFullName}）")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLogger.warn("Home", "单独检查失败：${candidate.appLabel}", e.message)
                _state.update { it.copy(message = "${candidate.appLabel} 检查失败：${e.message ?: "未知错误"}") }
            } finally {
                _state.update { it.copy(checkingPackages = it.checkingPackages - pkg) }
            }
        }
    }

    /** 检测绑定记录中的应用版本是否发生变化（例如用户通过外部安装器升级/降级），写入版本变更历史。 */
    private suspend fun recordVersionChangeIfAny(
        binding: AppBinding,
        installed: InstalledApp,
        repoFullName: String,
        source: String,
    ) {
        val prevCode = binding.installedVersionCode
        val prevName = binding.installedVersionName
        if (prevCode <= 0L) return
        if (prevCode == installed.versionCode && (prevName.isBlank() || prevName == installed.versionName)) return
        runCatching {
            versionHistoryRepo.record(
                packageName = installed.packageName,
                appLabel = installed.label,
                repoFullName = repoFullName,
                previousVersionName = prevName,
                previousVersionCode = prevCode,
                newVersionName = installed.versionName,
                newVersionCode = installed.versionCode,
                source = source,
            )
        }.onFailure { AppLogger.warn("History", "记录版本变更失败", it.message) }
        AppLogger.info(
            "History",
            "检测到应用版本变化：${installed.label}",
            "$prevName($prevCode) → ${installed.versionName}(${installed.versionCode})，来源=$source",
        )
    }

    /** 构造「仅关注仓库」卡片：取最新可展示的 Release，按 Asset 规则挑选可下载附件（仅用于展示/跳转详情）。 */
    private fun buildTrackOnlyCandidate(
        binding: AppBinding,
        ref: RepoRef,
        app: InstalledApp,
        releases: List<ReleaseInfo>,
        includePrerelease: Boolean,
        rules: List<com.github.updatemanager.core.model.AssetRule>,
    ): UpdateCandidate {
        val usable = releases.filter { !it.draft && (includePrerelease || !it.prerelease) }
        val base = UpdateCandidate(
            packageName = binding.packageName,
            appLabel = app.label.ifBlank { ref.name },
            repoFullName = ref.fullName,
            installedVersionName = "",
            installedVersionCode = 0L,
            includePrerelease = includePrerelease,
            status = UpdateStatus.TRACK_ONLY,
            trackOnly = true,
        )
        val target = usable.maxByOrNull { it.publishedAt ?: it.createdAt ?: "" }
            ?: return base.copy(message = "仓库暂无 Release" + if (releases.any { !it.draft }) "（仅有预发布版本，已按设置忽略）" else "")
        val asset = AssetMatcher.select(target, ref.fullName, null, rules)
        return base.copy(
            releaseId = target.id,
            releaseTag = target.tagName,
            releaseTitle = target.displayTitle,
            releasePublishedAt = target.publishedAt ?: target.createdAt,
            releasePrerelease = target.prerelease,
            targetVersionName = VersionExtractor.fromRelease(target.tagName, target.name),
            asset = asset,
            assetCount = target.assets.size,
            releaseBody = target.body,
            message = buildString {
                append("仅关注仓库 · ${target.assets.size} 个发布产物")
                if (asset != null) append(" · 匹配：${asset.name}") else append(" · 未匹配到 APK 附件")
            },
        )
    }

    // region 单独检测仓库

    fun openQuickCheck() = _state.update {
        it.copy(
            quickCheckOpen = true,
            quickCheckInput = "",
            quickCheckLoading = false,
            quickCheckError = null,
            quickCheckResult = null,
        )
    }

    fun closeQuickCheck() = _state.update {
        it.copy(quickCheckOpen = false, quickCheckLoading = false, quickCheckError = null, quickCheckResult = null)
    }

    fun setQuickCheckInput(value: String) = _state.update { it.copy(quickCheckInput = value, quickCheckError = null) }

    /** 只检测输入仓库：拉取仓库信息 + 强制刷新 Releases，匹配 APK 附件，并在已绑定时对比本机版本；不会新增关注。 */
    fun runQuickCheck() {
        if (_state.value.quickCheckLoading) return
        val ref = RepoRefParser.parse(_state.value.quickCheckInput)
        if (ref == null) {
            _state.update { it.copy(quickCheckError = "地址无法识别，请输入 owner/repo、@owner/repo 或完整 GitHub 链接") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(quickCheckLoading = true, quickCheckError = null, quickCheckResult = null) }
            try {
                val repoInfo = runCatching { github.getRepo(ref) }.getOrNull()
                val releases = github.getReleases(ref, forceRefresh = true)
                val rules = assetRuleRepo.rules()
                val visible = releases.filter { !it.draft }
                val target = visible.maxByOrNull { it.publishedAt ?: it.createdAt ?: "" }
                val asset = target?.let { AssetMatcher.select(it, ref.fullName, null, rules) }
                val bindings = watchRepo.observeBindings().first()
                val binding = bindings.firstOrNull { it.repoFullName == ref.fullName && !isTrackOnlyBinding(it) }
                var boundPackage = ""
                var boundSummary: String? = null
                if (binding != null) {
                    boundPackage = binding.packageName
                    val installed = scanner.find(binding.packageName)
                    if (installed != null) {
                        val includePre = watchRepo.findWatch(ref.fullName)?.includePrerelease ?: false
                        val resolved = UpdateResolver.resolve(installed, ref, releases, includePre, rules)
                        boundSummary = "已绑定「${installed.label}」（本机 ${installed.versionName} / ${installed.versionCode}）：" + when (resolved.status) {
                            UpdateStatus.UPDATE_AVAILABLE, UpdateStatus.PRERELEASE_AVAILABLE ->
                                "可更新至 ${resolved.targetVersionName ?: resolved.releaseTag ?: "新版本"}" +
                                    (resolved.asset?.let { "（${it.name}）" } ?: "")
                            UpdateStatus.UP_TO_DATE -> "已是最新"
                            UpdateStatus.NO_ASSET -> "最新版本没有匹配到可下载的 APK 附件"
                            else -> resolved.message ?: resolved.status.name
                        }
                    } else {
                        boundSummary = "已绑定应用 ${binding.appLabel.ifBlank { binding.packageName }}，但本机未安装"
                    }
                } else if (bindings.any { it.repoFullName == ref.fullName }) {
                    boundSummary = "该仓库当前为「仅关注」状态（未绑定本机应用）"
                }
                val result = RepoQuickCheckResult(
                    repoFullName = ref.fullName,
                    description = repoInfo?.description.orEmpty(),
                    stars = repoInfo?.stargazersCount ?: 0,
                    forks = repoInfo?.forksCount ?: 0,
                    releaseCount = visible.size,
                    latestTag = target?.tagName.orEmpty(),
                    latestTitle = target?.displayTitle.orEmpty(),
                    latestPublishedAt = target?.let { it.publishedAt ?: it.createdAt },
                    latestPrerelease = target?.prerelease == true,
                    assetName = asset?.name,
                    assetSize = asset?.size ?: 0L,
                    boundPackageName = boundPackage,
                    boundSummary = boundSummary,
                )
                AppLogger.info(
                    "Home",
                    "单独检测仓库完成：${ref.fullName}",
                    "共 ${visible.size} 个版本，最新=${target?.tagName ?: "-"}，附件=${asset?.name ?: "无"}",
                )
                _state.update { it.copy(quickCheckLoading = false, quickCheckResult = result) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLogger.warn("Home", "单独检测仓库失败：${ref.fullName}", e.message)
                _state.update { it.copy(quickCheckLoading = false, quickCheckError = e.message ?: "检测失败") }
            }
        }
    }

    /** 将当前检测的仓库加入「仅关注」。 */
    fun watchQuickCheckRepo() {
        val ref = RepoRefParser.parse(_state.value.quickCheckInput) ?: return
        viewModelScope.launch {
            watchRepo.bindTrackOnly(ref, includePrerelease = false)
            AppLogger.info("Home", "单独检测后关注仓库", ref.fullName)
            _state.update { it.copy(quickCheckOpen = false, quickCheckResult = null, message = "已关注仓库 ${ref.fullName}") }
            refresh(forceRefresh = false)
        }
    }

    // endregion

    // region 绑定流程

    fun openBindDialog() {
        _state.update {
            it.copy(
                showBindDialog = true,
                selectedApp = null,
                repoInput = "",
                bindError = null,
                bindIncludePrerelease = false,
                bindTrackOnly = false,
                repoSuggestions = emptyList(),
                suggestingRepos = false,
                availableApps = emptyList(),
            )
        }
        viewModelScope.launch {
            val bound = _state.value.bindings.map { it.packageName }.toSet()
            val apps = runCatching { scanner.scan(includeSystem = false) }.getOrDefault(emptyList())
                .filter { it.packageName !in bound }
            _state.update { it.copy(availableApps = apps) }
        }
    }

    fun closeBindDialog() = _state.update { it.copy(showBindDialog = false) }

    fun selectAppForBinding(app: InstalledApp) {
        _state.update { it.copy(selectedApp = app, bindTrackOnly = false, bindError = null, repoSuggestions = emptyList()) }
        suggestRepos(app)
    }

    /** 不绑定本机应用，仅关注一个 GitHub 仓库的 Release。 */
    fun startTrackOnlyBinding() = _state.update {
        it.copy(
            selectedApp = null,
            bindTrackOnly = true,
            repoInput = "",
            bindError = null,
            bindIncludePrerelease = false,
            repoSuggestions = emptyList(),
            suggestingRepos = false,
        )
    }

    fun backToAppPicker() = _state.update {
        it.copy(
            selectedApp = null,
            bindTrackOnly = false,
            bindError = null,
            repoSuggestions = emptyList(),
            suggestingRepos = false,
        )
    }

    fun setRepoInput(value: String) = _state.update { it.copy(repoInput = value, bindError = null) }

    fun applyRepoInput(fullName: String) = _state.update { it.copy(repoInput = fullName, bindError = null) }

    fun setBindIncludePrerelease(value: Boolean) = _state.update { it.copy(bindIncludePrerelease = value) }

    /** 按应用名（回退为包名末段）调用 GitHub Search 反查可能的仓库。 */
    private fun suggestRepos(app: InstalledApp) {
        val query = app.label.trim().ifBlank { app.packageName.substringAfterLast('.') }
        if (query.length < 2) {
            _state.update { it.copy(repoSuggestions = emptyList(), suggestingRepos = false) }
            return
        }
        _state.update { it.copy(suggestingRepos = true, repoSuggestions = emptyList()) }
        viewModelScope.launch {
            val results = runCatching { github.searchRepositories(query, 6) }.getOrDefault(emptyList())
            AppLogger.info("Home", "已装应用反查仓库：${app.label}", "关键词 \"$query\"，命中 ${results.size} 个仓库")
            _state.update { it.copy(suggestingRepos = false, repoSuggestions = results) }
        }
    }

    fun confirmBind() {
        val state = _state.value
        val ref = RepoRefParser.parse(state.repoInput)
        if (ref == null) {
            _state.update { it.copy(bindError = "地址无法识别，请输入 owner/repo、@owner/repo 或完整 GitHub 链接") }
            return
        }
        if (state.bindTrackOnly) {
            AppLogger.info("Home", "仅关注仓库", "${ref.fullName}, 含预发布=${state.bindIncludePrerelease}")
            viewModelScope.launch {
                watchRepo.bindTrackOnly(ref, state.bindIncludePrerelease)
                _state.update {
                    it.copy(
                        showBindDialog = false,
                        bindTrackOnly = false,
                        repoInput = "",
                        repoSuggestions = emptyList(),
                        message = "已关注仓库 ${ref.fullName}（仅关注，不绑定本机应用）",
                    )
                }
                refresh(forceRefresh = true)
            }
            return
        }
        val app = state.selectedApp ?: return
        AppLogger.info("Home", "绑定应用到仓库", "${app.packageName} -> ${ref.fullName}, 含预发布=${state.bindIncludePrerelease}")
        viewModelScope.launch {
            watchRepo.bind(app, ref, state.bindIncludePrerelease)
            _state.update {
                it.copy(
                    showBindDialog = false,
                    selectedApp = null,
                    repoInput = "",
                    repoSuggestions = emptyList(),
                    message = "已绑定 ${app.label} → ${ref.fullName}",
                )
            }
            refresh(forceRefresh = true)
        }
    }

    fun unbind(candidate: UpdateCandidate) {
        viewModelScope.launch {
            if (candidate.trackOnly) {
                watchRepo.unbindTrackOnly(candidate.repoFullName)
                _state.update { it.copy(message = "已取消关注 ${candidate.repoFullName}") }
            } else {
                watchRepo.unbindApp(candidate.packageName)
                skippedRepo.clear(candidate.packageName)
                _state.update { it.copy(message = "已解绑 ${candidate.appLabel}") }
            }
            refresh(forceRefresh = false)
        }
    }

    fun togglePrerelease(candidate: UpdateCandidate) {
        val next = !candidate.includePrerelease
        // 立即更新开关状态，避免用户点击后等待刷新导致开关回弹/闪烁
        _state.update { state ->
            state.copy(
                candidates = state.candidates.map {
                    if (it.packageName == candidate.packageName) it.copy(includePrerelease = next) else it
                },
            )
        }
        AppLogger.info("Home", "切换预发布开关：${candidate.appLabel}", "includePrerelease=$next")
        viewModelScope.launch {
            watchRepo.setIncludePrerelease(candidate.repoFullName, next)
            _state.update {
                it.copy(message = if (next) "已开启「${candidate.appLabel}」的预发布版本" else "已关闭「${candidate.appLabel}」的预发布版本")
            }
            refresh(forceRefresh = false)
        }
    }

    // endregion

    // region 跳过版本

    /** 跳过当前候选版本：后续新版本发布时仍会提醒；可在卡片上取消跳过。 */
    fun skipCurrentVersion(candidate: UpdateCandidate) {
        if (candidate.trackOnly) return
        val tag = candidate.releaseTag ?: return
        val waitingStatus = if (candidate.releasePrerelease) UpdateStatus.PRERELEASE_AVAILABLE else UpdateStatus.UPDATE_AVAILABLE
        _state.update { s ->
            s.copy(
                candidates = s.candidates.map {
                    if (it.packageName == candidate.packageName) {
                        it.copy(status = UpdateStatus.SKIPPED, message = "已跳过版本 $tag（后续新版本仍会提醒，可取消跳过）")
                    } else {
                        it
                    }
                },
            )
        }
        viewModelScope.launch {
            skippedRepo.skip(candidate.packageName, candidate.repoFullName, tag, candidate.targetVersionName)
            AppLogger.info("Home", "已跳过版本：${candidate.appLabel}", "repo=${candidate.repoFullName}, tag=$tag")
            _state.update { it.copy(message = "已跳过 ${candidate.appLabel} 的版本 $tag，后续新版本仍会提醒") }
            refresh(forceRefresh = false)
        }
    }

    fun unskipVersion(candidate: UpdateCandidate) {
        val restored = if (candidate.releasePrerelease) UpdateStatus.PRERELEASE_AVAILABLE else UpdateStatus.UPDATE_AVAILABLE
        _state.update { s ->
            s.copy(
                candidates = s.candidates.map {
                    if (it.packageName == candidate.packageName) it.copy(status = restored, message = null) else it
                },
            )
        }
        viewModelScope.launch {
            skippedRepo.clear(candidate.packageName)
            AppLogger.info("Home", "取消跳过版本：${candidate.appLabel}")
            _state.update { it.copy(message = "已取消跳过 ${candidate.appLabel}") }
            refresh(forceRefresh = false)
        }
    }

    // endregion

    // region 下载与安装

    fun taskId(candidate: UpdateCandidate): String =
        "home:${candidate.repoFullName}:${candidate.releaseId}:${candidate.asset?.id}"

    fun download(candidate: UpdateCandidate) {
        if (candidate.trackOnly) return
        val asset = candidate.asset ?: return
        val taskId = taskId(candidate)
        val existing = DownloadCenter.manager.tasks.value[taskId]
        if (existing != null && existing.status == DownloadStatus.PAUSED) {
            if (DownloadCenter.manager.resume(taskId)) startDownloadNotification(appContext, taskId)
            return
        }
        if (existing != null && existing.status != DownloadStatus.FAILED) return
        val urls = github.mirrorRouter.endpoints(MirrorKind.ASSET, asset.downloadUrl).map { it.url }
        val request = DownloadRequest(
            taskId = taskId,
            packageName = candidate.packageName,
            repoFullName = candidate.repoFullName,
            assetName = asset.name,
            urls = urls,
            expectedSha256 = asset.digest,
        )
        if (DownloadCenter.manager.enqueue(request)) {
            startDownloadNotification(appContext, taskId)
        }
    }

    /** 一键下载当前所有可更新应用（并发上限由 DownloadManager 控制为 2 个）。 */
    fun downloadAllUpdatable() {
        val targets = _state.value.candidates.filter { c ->
            !c.trackOnly && c.asset != null &&
                (c.status == UpdateStatus.UPDATE_AVAILABLE || c.status == UpdateStatus.PRERELEASE_AVAILABLE) &&
                DownloadCenter.manager.tasks.value[taskId(c)]?.let {
                    it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELED
                } ?: true
        }
        if (targets.isEmpty()) {
            _state.update { it.copy(message = "没有待下载的更新") }
            return
        }
        targets.forEach { download(it) }
        AppLogger.info("Home", "批量下载更新", "共 ${targets.size} 个任务，最多同时下载 2 个")
        _state.update { it.copy(message = "已提交 ${targets.size} 个下载任务（最多同时下载 2 个）") }
    }

    fun pauseDownload(taskId: String) = DownloadCenter.manager.pause(taskId)

    fun resumeDownload(taskId: String) {
        if (DownloadCenter.manager.resume(taskId)) startDownloadNotification(appContext, taskId)
    }

    fun cancelDownload(taskId: String) = DownloadCenter.manager.cancel(taskId)

    fun recheckDownloaded(taskId: String) {
        val task = DownloadCenter.manager.tasks.value[taskId] ?: return
        val path = task.filePath ?: return
        processedCompletions.remove(taskId)
        if (processedCompletions.add(taskId)) {
            viewModelScope.launch { handleDownloaded(task, File(path)) }
        }
    }

    fun dismissInstallPrompt() = _state.update { it.copy(installPrompt = null) }

    fun installPromptAction() {
        val prompt = _state.value.installPrompt ?: return
        val helper = DownloadCenter.installHelper
        when (prompt.status) {
            PromptStatus.READY -> {
                if (!helper.canInstallPackages()) {
                    AppLogger.warn("Install", "缺少安装未知应用权限，跳转授权页")
                    helper.openInstallPermissionSettings()
                    _state.update { it.copy(message = "请先允许本应用「安装未知应用」，返回后再点击安装") }
                    return
                }
                val launched = helper.install(File(prompt.apkPath))
                AppLogger.info("Install", "调起系统安装器", "apk=${prompt.appLabel} ${prompt.apkVersionName} (${prompt.apkVersionCode}), launched=$launched")
                _state.update {
                    it.copy(
                        message = if (launched) "已调起系统安装器" else "无法调起系统安装器",
                        installPrompt = if (launched) null else it.installPrompt,
                    )
                }
            }
            PromptStatus.DOWNGRADE -> {
                val launched = helper.uninstall(prompt.packageName)
                _state.update {
                    it.copy(
                        message = if (launched) "请在系统界面确认卸载，完成后返回点击「安装」" else "无法调起系统卸载界面",
                        installPrompt = if (launched) {
                            it.installPrompt?.copy(
                                status = PromptStatus.READY,
                                message = "已请求卸载旧版本。卸载完成后点击「安装」即可安装已下载的 APK（versionCode=${prompt.apkVersionCode}）。",
                            )
                        } else {
                            it.installPrompt
                        },
                    )
                }
            }
            PromptStatus.ALREADY_INSTALLED, PromptStatus.INVALID_APK, PromptStatus.PACKAGE_MISMATCH, PromptStatus.SIGNATURE_MISMATCH ->
                _state.update { it.copy(installPrompt = null) }
        }
    }

    private suspend fun handleDownloaded(task: DownloadProgress, file: File) {
        val pkg = task.packageName
        val binding = watchRepo.bindingFor(pkg)
        val installed = scanner.find(pkg)
        val installedVersionCode = installed?.versionCode ?: binding?.installedVersionCode ?: -1L
        val label = installed?.label ?: binding?.appLabel ?: pkg

        val summary = inspector.inspect(file)
        if (summary == null) {
            _state.update {
                it.copy(
                    installPrompt = InstallPrompt(
                        taskId = task.taskId,
                        apkPath = file.absolutePath,
                        packageName = pkg,
                        appLabel = label,
                        apkVersionName = "未知",
                        apkVersionCode = -1L,
                        installedVersionCode = installedVersionCode,
                        signatureVerdict = SignatureVerdict.NEW,
                        status = PromptStatus.INVALID_APK,
                        message = "无法解析该 APK，文件可能损坏或不是有效的 Android 安装包。",
                    ),
                )
            }
            return
        }
        if (summary.packageName != pkg) {
            _state.update {
                it.copy(
                    installPrompt = InstallPrompt(
                        taskId = task.taskId,
                        apkPath = file.absolutePath,
                        packageName = pkg,
                        appLabel = label,
                        apkVersionName = summary.versionName,
                        apkVersionCode = summary.versionCode,
                        installedVersionCode = installedVersionCode,
                        signatureVerdict = SignatureVerdict.NEW,
                        status = PromptStatus.PACKAGE_MISMATCH,
                        message = "下载文件的包名为 ${summary.packageName}，与绑定的 $pkg 不一致，已阻止安装。",
                    ),
                )
            }
            return
        }

        val verdict = signatureRepo.verify(pkg, summary.signerSha256, "download:${task.repoFullName}")
        val prompt = when {
            verdict == SignatureVerdict.MISMATCH -> InstallPrompt(
                taskId = task.taskId,
                apkPath = file.absolutePath,
                packageName = pkg,
                appLabel = label,
                apkVersionName = summary.versionName,
                apkVersionCode = summary.versionCode,
                installedVersionCode = installedVersionCode,
                signatureVerdict = verdict,
                status = PromptStatus.SIGNATURE_MISMATCH,
                message = "APK 签名指纹与本机已安装版本不一致（可能是第三方重打包或镜像篡改），已阻止安装。",
            )
            installedVersionCode > 0 && summary.versionCode < installedVersionCode -> InstallPrompt(
                taskId = task.taskId,
                apkPath = file.absolutePath,
                packageName = pkg,
                appLabel = label,
                apkVersionName = summary.versionName,
                apkVersionCode = summary.versionCode,
                installedVersionCode = installedVersionCode,
                signatureVerdict = verdict,
                status = PromptStatus.DOWNGRADE,
                message = "目标版本 versionCode=${summary.versionCode} 低于本机 ${installedVersionCode}，Android 会拒绝覆盖安装。需要先卸载现有版本再安装（会丢失应用数据）。",
            )
            installedVersionCode > 0 && summary.versionCode == installedVersionCode -> InstallPrompt(
                taskId = task.taskId,
                apkPath = file.absolutePath,
                packageName = pkg,
                appLabel = label,
                apkVersionName = summary.versionName,
                apkVersionCode = summary.versionCode,
                installedVersionCode = installedVersionCode,
                signatureVerdict = verdict,
                status = PromptStatus.ALREADY_INSTALLED,
                message = "APK 版本与本机一致（versionCode=${summary.versionCode}），无需重复安装。",
            )
            else -> InstallPrompt(
                taskId = task.taskId,
                apkPath = file.absolutePath,
                packageName = pkg,
                appLabel = label,
                apkVersionName = summary.versionName,
                apkVersionCode = summary.versionCode,
                installedVersionCode = installedVersionCode,
                signatureVerdict = verdict,
                status = PromptStatus.READY,
                message = buildString {
                    append("APK 校验通过：${summary.packageName} ${summary.versionName}（versionCode=${summary.versionCode}）")
                    append("\n签名 SHA-256：${ApkSignatures.formatForDisplay(summary.signerSha256)}")
                    append("\n签名校验：")
                    append(if (verdict == SignatureVerdict.NEW) "首次记录该应用的签名指纹" else "与历史记录一致")
                    append("\n本机当前：${installed?.versionName ?: binding?.installedVersionName?.ifBlank { "未知" } ?: "未安装"}（versionCode=$installedVersionCode）")
                    append("\n保存位置：${task.exportedPath ?: file.absolutePath}")
                },
            )
        }
        AppLogger.info(
            "Install",
            "APK 校验结果：${prompt.status.name}",
            "${prompt.packageName} ${prompt.apkVersionName}（versionCode=${prompt.apkVersionCode}），签名=${prompt.signatureVerdict.name}",
        )
        _state.update { it.copy(installPrompt = prompt) }
    }

    // endregion

    fun dismissMessage() = _state.update { it.copy(message = null) }

}
