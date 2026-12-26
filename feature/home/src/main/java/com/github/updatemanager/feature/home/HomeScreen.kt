@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.github.updatemanager.feature.home

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.updatemanager.core.model.DownloadProgress
import com.github.updatemanager.core.model.DownloadStatus
import com.github.updatemanager.core.model.InstalledApp
import com.github.updatemanager.core.model.RepoSummary
import com.github.updatemanager.core.model.SignatureVerdict
import com.github.updatemanager.core.model.UpdateCandidate
import com.github.updatemanager.core.model.UpdateStatus
import com.github.updatemanager.ui.theme.AppThemeTokens
import com.github.updatemanager.ui.theme.GlassButton
import com.github.updatemanager.ui.theme.GlassCard
import com.github.updatemanager.ui.theme.GlassPill
import com.github.updatemanager.ui.theme.GlassTextField
import com.github.updatemanager.ui.theme.GlassTextButton
import com.github.updatemanager.ui.theme.GlassTopBar
import com.github.updatemanager.ui.theme.ReleaseNotesSheet
import com.github.updatemanager.ui.theme.edgeFadeTop
import com.github.updatemanager.ui.theme.formatBytes
import com.github.updatemanager.ui.theme.formatIsoDate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeRoute(
    viewModel: HomeViewModel,
    onOpenDetail: (repoFullName: String, packageName: String) -> Unit,
    onOpenRepo: (repoFullName: String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDownloads: () -> Unit = {},
    onOpenFavorites: () -> Unit = {},
    onOpenDiscover: () -> Unit = {},
    onOpenAppHistory: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showMenu by remember { mutableStateOf(false) }
    var notesCandidate by remember { mutableStateOf<UpdateCandidate?>(null) }
    val filteredCandidates = state.candidates.filter { c ->
        val matchFilter = when (state.homeFilter) {
            HomeFilter.ALL -> true
            HomeFilter.UPDATABLE -> c.status == UpdateStatus.UPDATE_AVAILABLE || c.status == UpdateStatus.PRERELEASE_AVAILABLE
            HomeFilter.SKIPPED -> c.status == UpdateStatus.SKIPPED
            HomeFilter.TRACK_ONLY -> c.trackOnly
            HomeFilter.OTHER -> c.status != UpdateStatus.UPDATE_AVAILABLE &&
                c.status != UpdateStatus.PRERELEASE_AVAILABLE &&
                c.status != UpdateStatus.SKIPPED && !c.trackOnly
        }
        val q = state.searchQuery.trim()
        matchFilter && (q.isBlank() || c.appLabel.contains(q, true) || c.packageName.contains(q, true) || c.repoFullName.contains(q, true))
    }

    // region 权限：通知 + 安装未知应用 + 读取已安装应用列表（自动弹窗引导，返回页面时自动刷新状态）
    var notificationsGranted by remember { mutableStateOf(hasNotificationPermission(context)) }
    var canInstallPackages by remember { mutableStateOf(context.packageManager.canRequestPackageInstalls()) }
    var canReadApps by remember { mutableStateOf(canReadInstalledApps(context)) }
    var notificationDeniedOnce by remember { mutableStateOf(false) }
    var showPermissionDialog by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsGranted = granted
        if (!granted) notificationDeniedOnce = true
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationsGranted = hasNotificationPermission(context)
                canInstallPackages = context.packageManager.canRequestPackageInstalls()
                canReadApps = canReadInstalledApps(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        if (!PermissionPromptSession.dismissed && (!notificationsGranted || !canInstallPackages || !canReadApps)) {
            showPermissionDialog = true
        }
    }
    LaunchedEffect(notificationsGranted, canInstallPackages, canReadApps) {
        if (notificationsGranted && canInstallPackages && canReadApps) showPermissionDialog = false
    }
    val requestNotifications: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationDeniedOnce) {
            runCatching { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        } else {
            openNotificationSettings(context)
        }
    }
    val openInstallSettings: () -> Unit = {
        runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
    val openAppDetails: () -> Unit = { openAppDetailsSettings(context) }
    // endregion

    LaunchedEffect(state.message) {
        val message = state.message
        if (message != null) {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            viewModel.dismissMessage()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).windowInsetsPadding(WindowInsets.safeDrawing)) {
            GlassTopBar(
                title = "更新管理",
                subtitle = "${state.bindings.size} 个已绑定 · 待更新 ${state.pendingCount}",
                actions = {
                    IconButton(onClick = { viewModel.refresh(forceRefresh = true) }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "检查更新", tint = MaterialTheme.colorScheme.onBackground)
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "设置", tint = MaterialTheme.colorScheme.onBackground)
                    }
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "更多", tint = MaterialTheme.colorScheme.onBackground)
                        }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(text = { Text("发现仓库") }, onClick = { showMenu = false; onOpenDiscover() })
                            DropdownMenuItem(text = { Text("下载历史与回滚") }, onClick = { showMenu = false; onOpenDownloads() })
                            DropdownMenuItem(text = { Text("我的收藏") }, onClick = { showMenu = false; onOpenFavorites() })
                            DropdownMenuItem(text = { Text("应用版本变更") }, onClick = { showMenu = false; onOpenAppHistory() })
                            DropdownMenuItem(text = { Text("单独检测仓库") }, onClick = { showMenu = false; viewModel.openQuickCheck() })
                        }
                    }
                },
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize().edgeFadeTop(18.dp),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "summary") {
                    SummaryCard(
                        state = state,
                        onRefresh = { viewModel.refresh(forceRefresh = true) },
                        onAdd = viewModel::openBindDialog,
                        onOpenDownloads = onOpenDownloads,
                        onOpenFavorites = onOpenFavorites,
                        onOpenAppHistory = onOpenAppHistory,
                        onQuickCheck = viewModel::openQuickCheck,
                    )
                }
                if (state.recommendations.isNotEmpty() || state.recLoading || !state.recError.isNullOrBlank()) {
                    item(key = "recommend") {
                        RecommendSection(
                            state = state,
                            onOpenRepo = onOpenRepo,
                            onNext = viewModel::nextRecommendations,
                        )
                    }
                }
                if (!notificationsGranted || !canInstallPackages || !canReadApps) {
                    item(key = "permissions") {
                        GlassCard(onClick = { showPermissionDialog = true }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "权限未完整授予",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        buildString {
                                            val missing = buildList {
                                                if (!notificationsGranted) add("通知权限未开启")
                                                if (!canInstallPackages) add("安装未知应用权限未开启")
                                                if (!canReadApps) add("读取已安装应用列表未授权")
                                            }
                                            append(missing.joinToString(" · "))
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text("去授权", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
                val error = state.error
                if (!error.isNullOrBlank()) {
                    item(key = "error") {
                        GlassCard {
                            Text("部分仓库检查失败", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.height(4.dp))
                            Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (state.candidates.isNotEmpty()) {
                    item(key = "filters") { HomeFiltersBar(state = state, viewModel = viewModel) }
                }
                if (state.candidates.isEmpty() && state.loading) {
                    item(key = "loading") {
                        GlassCard {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                LinearProgressIndicator(modifier = Modifier.width(48.dp))
                                Text(
                                    state.refreshProgress ?: "正在检查更新…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                if (!state.loading && state.candidates.isEmpty()) {
                    item(key = "empty") {
                        GlassCard {
                            Text("还没有绑定任何应用", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "选择本机已安装的 APP，绑定它的 GitHub 仓库地址（如 owner/repo），即可检查 Release 更新、通过镜像下载并校验签名后调起系统安装。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(10.dp))
                            GlassButton("添加应用并绑定仓库", viewModel::openBindDialog)
                        }
                    }
                }
                items(filteredCandidates, key = { it.packageName }) { candidate ->
                    Box(modifier = Modifier.animateItem()) {
                        UpdateCard(
                            candidate = candidate,
                            download = state.downloads[viewModel.taskId(candidate)],
                            onDownload = { viewModel.download(candidate) },
                            onPause = { viewModel.pauseDownload(viewModel.taskId(candidate)) },
                            onResume = { viewModel.resumeDownload(viewModel.taskId(candidate)) },
                            onCancel = { viewModel.cancelDownload(viewModel.taskId(candidate)) },
                            onInstall = { viewModel.recheckDownloaded(viewModel.taskId(candidate)) },
                            onDetail = { onOpenDetail(candidate.repoFullName, if (candidate.trackOnly) "" else candidate.packageName) },
                            onRepo = { onOpenRepo(candidate.repoFullName) },
                            onUnbind = { viewModel.unbind(candidate) },
                            onTogglePrerelease = { viewModel.togglePrerelease(candidate) },
                            onSkip = { viewModel.skipCurrentVersion(candidate) },
                            onUnskip = { viewModel.unskipVersion(candidate) },
                            onShowNotes = { notesCandidate = candidate },
                            prereleaseEnabled = !state.refreshing,
                            checking = candidate.packageName in state.checkingPackages,
                            onRecheck = { viewModel.checkSingle(candidate) },
                        )
                    }
                }
                if (state.candidates.isNotEmpty() && filteredCandidates.isEmpty()) {
                    item(key = "no-match") {
                        GlassCard {
                            Text(
                                "没有符合当前筛选条件的应用",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    if (state.showBindDialog) {
        BindDialog(state = state, viewModel = viewModel)
    }
    val prompt = state.installPrompt
    if (prompt != null) {
        InstallPromptDialog(prompt = prompt, onConfirm = viewModel::installPromptAction, onDismiss = viewModel::dismissInstallPrompt)
    }
    if (showPermissionDialog) {
        PermissionGuideDialog(
            notificationsGranted = notificationsGranted,
            canInstallPackages = canInstallPackages,
            canReadApps = canReadApps,
            onRequestNotifications = requestNotifications,
            onOpenInstallSettings = openInstallSettings,
            onOpenAppDetails = openAppDetails,
            onDismiss = {
                showPermissionDialog = false
                PermissionPromptSession.dismissed = true
            },
        )
    }
    if (state.quickCheckOpen) {
        QuickCheckDialog(
            state = state,
            viewModel = viewModel,
            onOpenDetail = { repo, pkg ->
                viewModel.closeQuickCheck()
                onOpenDetail(repo, pkg)
            },
        )
    }
    val nc = notesCandidate
    if (nc != null) {
        val canDownload = nc.asset != null &&
            (nc.status == UpdateStatus.UPDATE_AVAILABLE || nc.status == UpdateStatus.PRERELEASE_AVAILABLE)
        ReleaseNotesSheet(
            appLabel = nc.appLabel,
            repoFullName = nc.repoFullName,
            versionLine = "${nc.installedVersionName.ifBlank { "未安装" }} → ${nc.targetVersionName ?: nc.releaseTag ?: "—"}",
            metaLine = buildList {
                nc.releasePublishedAt?.let { add(formatIsoDate(it)) }
                nc.asset?.let { add("${it.name} · ${formatBytes(it.size)}") }
            }.joinToString(" · "),
            badgeText = if (nc.releasePrerelease) "预发布版本" else "稳定版本",
            badgeColor = if (nc.releasePrerelease) Color(0xFFD97706) else Color(0xFF16A34A),
            markdown = nc.releaseBody.ifBlank { "（该版本没有填写更新日志）" },
            onDismiss = { notesCandidate = null },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (canDownload) {
                    GlassButton(
                        text = if (nc.status == UpdateStatus.PRERELEASE_AVAILABLE) "下载预发布版" else "下载更新",
                        onClick = {
                            viewModel.download(nc)
                            notesCandidate = null
                        },
                    )
                }
                GlassTextButton("版本详情", {
                    notesCandidate = null
                    onOpenDetail(nc.repoFullName, if (nc.trackOnly) "" else nc.packageName)
                })
                GlassTextButton("仓库", {
                    notesCandidate = null
                    onOpenRepo(nc.repoFullName)
                })
            }
            if (nc.status == UpdateStatus.UPDATE_AVAILABLE || nc.status == UpdateStatus.PRERELEASE_AVAILABLE) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassTextButton("跳过此版本", {
                        notesCandidate = null
                        viewModel.skipCurrentVersion(nc)
                    })
                    GlassTextButton("关闭", { notesCandidate = null })
                }
            }
        }
    }
}

@Composable
private fun QuickCheckDialog(
    state: HomeUiState,
    viewModel: HomeViewModel,
    onOpenDetail: (repoFullName: String, packageName: String) -> Unit,
) {
    val result = state.quickCheckResult
    AlertDialog(
        onDismissRequest = viewModel::closeQuickCheck,
        title = { Text("单独检测仓库") },
        text = {
            Column(modifier = Modifier.heightIn(max = 460.dp)) {
                Text(
                    "输入任意 GitHub 仓库地址，单独拉取并检测其最新 Release 与匹配 APK；不会修改关注列表，也不要求绑定本机应用。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.weight(1f)) {
                        GlassTextField(
                            value = state.quickCheckInput,
                            onValueChange = viewModel::setQuickCheckInput,
                            placeholder = "owner/repo 或完整 GitHub 链接",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    GlassButton(
                        text = if (state.quickCheckLoading) "检测中…" else "检测",
                        onClick = viewModel::runQuickCheck,
                        enabled = !state.quickCheckLoading,
                    )
                }
                val error = state.quickCheckError
                if (!error.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (state.quickCheckLoading) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (result != null) {
                    Spacer(Modifier.height(8.dp))
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        Text(result.repoFullName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        if (result.description.isNotBlank()) {
                            Text(result.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "★ ${result.stars} · Fork ${result.forks} · 共 ${result.releaseCount} 个正式/预发布版本",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(6.dp))
                        if (result.latestTag.isBlank()) {
                            Text("仓库还没有发布 Release", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                GlassPill("最新 ${result.latestTag}", MaterialTheme.colorScheme.primary)
                                if (result.latestPrerelease) GlassPill("预发布", Color(0xFFD97706))
                            }
                            Spacer(Modifier.height(3.dp))
                            Text(result.latestTitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                            if (result.latestPublishedAt != null) {
                                Text("发布于 ${formatIsoDate(result.latestPublishedAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.height(3.dp))
                            val assetText = result.assetName?.let { "${it}（${formatBytes(result.assetSize)}）" } ?: "未匹配到 APK 附件"
                            Text("匹配的 APK：$assetText", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        }
                        val bound = result.boundSummary
                        if (!bound.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(bound, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (result != null) {
                Row {
                    TextButton(onClick = { onOpenDetail(result.repoFullName, result.boundPackageName) }) { Text("查看版本") }
                    if (result.boundSummary == null) {
                        TextButton(onClick = viewModel::watchQuickCheckRepo) { Text("仅关注") }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = viewModel::closeQuickCheck) { Text("关闭") }
        },
    )
}

/** 本次进程内用户是否已对自动权限弹窗选择「稍后再说」，避免返回首页时反复打扰。 */
private object PermissionPromptSession {
    var dismissed: Boolean = false
}

@Composable
private fun PermissionGuideDialog(
    notificationsGranted: Boolean,
    canInstallPackages: Boolean,
    canReadApps: Boolean,
    onRequestNotifications: () -> Unit,
    onOpenInstallSettings: () -> Unit,
    onOpenAppDetails: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("授予必要权限") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "用于展示下载进度通知、读取已安装应用列表以绑定仓库、以及调起系统安装器更新 APK。拒绝后仍可浏览，但对应功能会受限；首页会保留提示入口，随时可重新授权。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PermissionItem(
                    title = "通知权限",
                    description = "下载进度、完成与失败提醒",
                    granted = notificationsGranted,
                    actionText = if (notificationsGranted) null else "允许",
                    onAction = onRequestNotifications,
                )
                PermissionItem(
                    title = "安装未知应用",
                    description = "安装下载的 APK 更新包",
                    granted = canInstallPackages,
                    actionText = if (canInstallPackages) null else "去授权",
                    onAction = onOpenInstallSettings,
                )
                PermissionItem(
                    title = "读取已安装应用列表",
                    description = "扫描本机应用名称、版本与签名，用于绑定仓库并检查更新",
                    granted = canReadApps,
                    actionText = if (canReadApps) null else "去授权",
                    onAction = onOpenAppDetails,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(if (notificationsGranted && canInstallPackages && canReadApps) "完成" else "稍后再说")
            }
        },
    )
}

@Composable
private fun PermissionItem(
    title: String,
    description: String,
    granted: Boolean,
    actionText: String?,
    onAction: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (granted) {
            GlassPill("已授权", Color(0xFF16A34A))
        } else if (actionText != null) {
            GlassButton(actionText, onAction)
        }
    }
}

/** 是否具备读取已安装应用列表的能力（Android 11+ 依赖清单中的 QUERY_ALL_PACKAGES）。 */
@Suppress("QueryAllPackagesPermission")
private fun canReadInstalledApps(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
    return context.checkSelfPermission(Manifest.permission.QUERY_ALL_PACKAGES) == PackageManager.PERMISSION_GRANTED
}

/** 打开应用详情页（部分 OEM 在「权限」里提供「读取应用列表」开关）。 */
private fun openAppDetailsSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

private fun hasNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
}

private fun openNotificationSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

@Composable
private fun SummaryCard(
    state: HomeUiState,
    onRefresh: () -> Unit,
    onAdd: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenAppHistory: () -> Unit,
    onQuickCheck: () -> Unit,
) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (state.loading) "正在检查更新…" else "待更新 ${state.pendingCount} 个",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (state.refreshing) {
                        state.refreshProgress ?: "正在拉取 Release 与校验版本…"
                    } else {
                        "上次检查：${formatCheckTime(state.lastCheckAt)} · 已绑定 ${state.bindings.size} 个应用"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            GlassButton(
                text = if (state.refreshing) "检查中…" else "检查更新",
                onClick = onRefresh,
                enabled = !state.refreshing,
            )
        }
        if (state.refreshing) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton(text = "添加应用并绑定仓库", onClick = onAdd, primary = false)
            GlassTextButton("单独检测仓库", onQuickCheck)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassTextButton("下载历史", onOpenDownloads)
            GlassTextButton("收藏", onOpenFavorites)
            GlassTextButton("应用变更", onOpenAppHistory)
        }
    }
}

@Composable
private fun UpdateCard(
    candidate: UpdateCandidate,
    download: DownloadProgress?,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
    onDetail: () -> Unit,
    onRepo: () -> Unit,
    onUnbind: () -> Unit,
    onTogglePrerelease: () -> Unit,
    onSkip: () -> Unit,
    onUnskip: () -> Unit,
    onShowNotes: () -> Unit,
    prereleaseEnabled: Boolean,
    checking: Boolean,
    onRecheck: () -> Unit,
) {
    if (candidate.trackOnly) {
        TrackOnlyCard(
            candidate = candidate,
            onDetail = onDetail,
            onRepo = onRepo,
            onUnbind = onUnbind,
            onTogglePrerelease = onTogglePrerelease,
            onShowNotes = onShowNotes,
            prereleaseEnabled = prereleaseEnabled,
            checking = checking,
            onRecheck = onRecheck,
        )
        return
    }
    val (statusText, statusColor) = statusLabel(candidate.status)
    val canDownload = candidate.asset != null &&
        (candidate.status == UpdateStatus.UPDATE_AVAILABLE || candidate.status == UpdateStatus.PRERELEASE_AVAILABLE)
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(candidate.packageName, candidate.appLabel)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = candidate.appLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    GlassPill(statusText, statusColor)
                }
                Text(
                    text = candidate.repoFullName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onRecheck, enabled = !checking) {
                if (checking) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.Refresh, contentDescription = "单独检查更新", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        val installed = candidate.installedVersionName.ifBlank { "未知版本" }
        val target = candidate.targetVersionName ?: candidate.releaseTag ?: "—"
        Text(
            text = "$installed → $target",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        val targetExtras = buildList {
            candidate.releasePublishedAt?.let { add(formatIsoDate(it)) }
            if (candidate.releasePrerelease) add("预发布")
            candidate.asset?.let { add("${it.name} · ${formatBytes(it.size)}") }
        }
        if (targetExtras.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = targetExtras.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val message = candidate.message
        if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = if (candidate.status == UpdateStatus.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (download != null) {
            Spacer(Modifier.height(10.dp))
            DownloadSection(download = download, onPause = onPause, onResume = onResume, onCancel = onCancel, onInstall = onInstall, onRetry = onDownload)
        }

        if (canDownload && (download == null || download.status == DownloadStatus.FAILED)) {
            Spacer(Modifier.height(10.dp))
            GlassButton(text = if (candidate.status == UpdateStatus.PRERELEASE_AVAILABLE) "下载预发布版" else "下载更新", onClick = onDownload)
        }

        when {
            candidate.status == UpdateStatus.SKIPPED -> {
                Spacer(Modifier.height(2.dp))
                GlassTextButton("取消跳过此版本", onUnskip)
            }
            (candidate.status == UpdateStatus.UPDATE_AVAILABLE || candidate.status == UpdateStatus.PRERELEASE_AVAILABLE) &&
                !candidate.releaseTag.isNullOrBlank() -> {
                Spacer(Modifier.height(2.dp))
                GlassTextButton("跳过此版本（${candidate.releaseTag}）", onSkip)
            }
        }

        Spacer(Modifier.height(2.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            GlassTextButton(if (checking) "检查中…" else "检查更新", onRecheck, enabled = !checking)
            if (candidate.releaseBody.isNotBlank()) {
                GlassTextButton("更新内容", onShowNotes)
            }
            GlassTextButton("版本详情", onDetail)
            GlassTextButton("仓库", onRepo)
            GlassTextButton("解绑", onUnbind)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = prereleaseEnabled) { onTogglePrerelease() }
                .padding(start = 4.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "包含预发布版本",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    if (candidate.includePrerelease) "已开启：检查 prerelease 版本" else "已关闭：仅检查正式版本",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = candidate.includePrerelease,
                onCheckedChange = { onTogglePrerelease() },
                enabled = prereleaseEnabled,
            )
        }
    }
}

/** 「仅关注仓库」卡片：不绑定本机应用，展示仓库最新 Release。 */
@Composable
private fun TrackOnlyCard(
    candidate: UpdateCandidate,
    onDetail: () -> Unit,
    onRepo: () -> Unit,
    onUnbind: () -> Unit,
    onTogglePrerelease: () -> Unit,
    onShowNotes: () -> Unit,
    prereleaseEnabled: Boolean,
    checking: Boolean,
    onRecheck: () -> Unit,
) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Text("★", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = candidate.appLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    GlassPill("仅关注", Color(0xFF7C3AED))
                }
                Text(
                    text = candidate.repoFullName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onRecheck, enabled = !checking) {
                if (checking) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.Refresh, contentDescription = "单独检查更新", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        val latest = buildString {
            append("最新版本：")
            append(candidate.targetVersionName ?: candidate.releaseTag ?: candidate.releaseTitle ?: "—")
            if (candidate.releasePrerelease) append(" · 预发布")
            candidate.releasePublishedAt?.let { append(" · ${formatIsoDate(it)}") }
        }
        Text(text = latest, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
        val title = candidate.releaseTitle
        if (!title.isNullOrBlank() && title != candidate.releaseTag) {
            Spacer(Modifier.height(2.dp))
            Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val msg = candidate.message
        if (!msg.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                msg,
                style = MaterialTheme.typography.bodySmall,
                color = if (candidate.status == UpdateStatus.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            GlassTextButton(if (checking) "检查中…" else "检查更新", onRecheck, enabled = !checking)
            if (candidate.releaseBody.isNotBlank()) {
                GlassTextButton("更新内容", onShowNotes)
            }
            GlassTextButton("版本详情", onDetail)
            GlassTextButton("仓库", onRepo)
            GlassTextButton("取消关注", onUnbind)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = prereleaseEnabled) { onTogglePrerelease() }
                .padding(start = 4.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("包含预发布版本", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    if (candidate.includePrerelease) "已开启：展示 prerelease 版本" else "已关闭：仅展示正式版本",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = candidate.includePrerelease, onCheckedChange = { onTogglePrerelease() }, enabled = prereleaseEnabled)
        }
    }
}

@Composable
private fun DownloadSection(
    download: DownloadProgress,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
    onRetry: () -> Unit,
) {
    when (download.status) {
        DownloadStatus.QUEUED, DownloadStatus.RUNNING, DownloadStatus.VERIFYING -> {
            if (download.totalBytes > 0 && download.status == DownloadStatus.RUNNING) {
                LinearProgressIndicator(
                    progress = { download.fraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(6.dp))
            val text = when (download.status) {
                DownloadStatus.VERIFYING -> "正在校验 SHA-256…"
                DownloadStatus.QUEUED -> "排队中…"
                else -> buildString {
                    append("下载中 ")
                    if (download.totalBytes > 0) {
                        append("${formatBytes(download.downloadedBytes)} / ${formatBytes(download.totalBytes)}")
                    } else {
                        append(formatBytes(download.downloadedBytes))
                    }
                    if (download.speedBytesPerSec > 0) append(" · ${formatBytes(download.speedBytesPerSec)}/s")
                }
            }
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (download.status == DownloadStatus.RUNNING || download.status == DownloadStatus.QUEUED) {
                    GlassButton("暂停", onPause, primary = false)
                }
                GlassButton("取消", onCancel, primary = false)
            }
        }
        DownloadStatus.PAUSED -> {
            if (download.totalBytes > 0) {
                LinearProgressIndicator(
                    progress = { download.fraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "已暂停 · ${formatBytes(download.downloadedBytes)} / ${if (download.totalBytes > 0) formatBytes(download.totalBytes) else "未知大小"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton("继续下载", onResume)
                GlassButton("取消", onCancel, primary = false)
            }
        }
        DownloadStatus.COMPLETED -> {
            Text(
                "已下载并校验完成，可继续安装。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            val savedPath = download.exportedPath
            if (!savedPath.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    "保存位置：$savedPath",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(6.dp))
            GlassButton("校验并安装", onInstall)
        }
        DownloadStatus.FAILED -> {
            Text(
                "下载失败：${download.error ?: "未知错误"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(6.dp))
            GlassButton("重试", onRetry)
        }
        DownloadStatus.CANCELED -> Unit
    }
}

/** 显示应用的真实图标（通过 PackageManager 加载），失败时回退为首字母徽标。 */
@Composable
private fun AppIcon(packageName: String, label: String, size: Dp = 42.dp) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val px = with(density) { size.roundToPx() }.coerceAtLeast(1)
    val bitmap = remember(packageName, px) {
        runCatching {
            context.packageManager.getApplicationIcon(packageName).toBitmap(px, px).asImageBitmap()
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = label,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(size * 0.28f)),
            contentScale = ContentScale.Crop,
        )
    } else {
        AppBadge(label = label, size = size)
    }
}

@Composable
private fun AppBadge(label: String, size: Dp = 42.dp) {
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.28f))
            .background(accent.copy(alpha = 0.22f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.trim().take(1).ifBlank { "A" }.uppercase(),
            color = accent,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun BindDialog(state: HomeUiState, viewModel: HomeViewModel) {
    val selected = state.selectedApp
    val repoStep = selected != null || state.bindTrackOnly
    AlertDialog(
        onDismissRequest = viewModel::closeBindDialog,
        title = {
            Text(
                when {
                    state.bindTrackOnly -> "关注 GitHub 仓库"
                    selected == null -> "选择要管理的应用"
                    else -> "绑定 GitHub 仓库"
                },
            )
        },
        text = {
            if (!repoStep) {
                Column {
                    var query by remember { mutableStateOf("") }
                    Text(
                        "仅显示未绑定的非系统应用；列表不可见时可能需要开启「应用列表」相关权限。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    GlassTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = "搜索应用名称或包名",
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    val filtered = state.availableApps.filter {
                        query.isBlank() || it.label.contains(query, ignoreCase = true) || it.packageName.contains(query, ignoreCase = true)
                    }
                    LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                        items(filtered, key = { it.packageName }) { app ->
                            InstalledAppRow(app = app, onClick = { viewModel.selectAppForBinding(app) })
                        }
                        if (filtered.isEmpty()) {
                            item {
                                Text(
                                    "没有可绑定的应用",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    GlassButton("仅关注仓库（不绑定应用）", viewModel::startTrackOnlyBinding, primary = false)
                }
            } else {
                Column {
                    if (selected != null) {
                        Text(
                            "${selected.label} · ${selected.versionName}（versionCode ${selected.versionCode}）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            "仅关注模式：不绑定本机应用，只跟踪该仓库的最新 Release（可在卡片上随时取消关注）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    GlassTextField(
                        value = state.repoInput,
                        onValueChange = viewModel::setRepoInput,
                        placeholder = "owner/repo 或完整 GitHub 链接",
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (selected != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (state.suggestingRepos) "正在按应用名反查可能的 GitHub 仓库…" else "可能的仓库（GitHub 搜索，点击填入）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state.repoSuggestions.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            LazyColumn(modifier = Modifier.heightIn(max = 148.dp)) {
                                items(state.repoSuggestions, key = { it.id }) { repo ->
                                    SuggestionRow(repo = repo, onClick = { viewModel.applyRepoInput(repo.fullName) })
                                }
                            }
                        }
                    }
                    val bindError = state.bindError
                    if (!bindError.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(bindError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (state.bindTrackOnly) "包含预发布版本（prerelease）" else "包含预发布版本（prerelease）",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(checked = state.bindIncludePrerelease, onCheckedChange = viewModel::setBindIncludePrerelease)
                    }
                }
            }
        },
        confirmButton = {
            if (repoStep) {
                TextButton(onClick = viewModel::confirmBind) { Text(if (state.bindTrackOnly) "关注并检查" else "绑定并检查") }
            }
        },
        dismissButton = {
            if (!repoStep) {
                TextButton(onClick = viewModel::closeBindDialog) { Text("取消") }
            } else {
                TextButton(onClick = viewModel::backToAppPicker) { Text("上一步") }
            }
        },
    )
}

@Composable
private fun SuggestionRow(repo: RepoSummary, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(repo.fullName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val desc = repo.description
            if (!desc.isNullOrBlank()) {
                Text(desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(6.dp))
        Text("★ ${repo.stargazersCount}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun InstalledAppRow(app: InstalledApp, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(app.packageName, app.label, size = 34.dp)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(app.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${app.packageName} · ${app.versionName}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun InstallPromptDialog(prompt: InstallPrompt, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val confirmText = when (prompt.status) {
        PromptStatus.READY -> "安装"
        PromptStatus.DOWNGRADE -> "卸载现有版本"
        else -> "知道了"
    }
    val actionable = prompt.status == PromptStatus.READY || prompt.status == PromptStatus.DOWNGRADE
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when (prompt.status) {
                    PromptStatus.READY -> "APK 校验通过"
                    PromptStatus.DOWNGRADE -> "需要先卸载旧版本"
                    PromptStatus.ALREADY_INSTALLED -> "已是最新版本"
                    PromptStatus.INVALID_APK -> "APK 无法解析"
                    PromptStatus.PACKAGE_MISMATCH -> "包名不匹配"
                    PromptStatus.SIGNATURE_MISMATCH -> "签名不一致"
                },
            )
        },
        text = {
            Column {
                Text(prompt.message, style = MaterialTheme.typography.bodyMedium)
                if (prompt.status == PromptStatus.READY && prompt.signatureVerdict == SignatureVerdict.TRUSTED) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "签名指纹与历史记录一致。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmText) } },
        dismissButton = {
            if (actionable) {
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

private fun statusLabel(status: UpdateStatus): Pair<String, Color> = when (status) {
    UpdateStatus.UPDATE_AVAILABLE -> "可更新" to Color(0xFF2563EB)
    UpdateStatus.PRERELEASE_AVAILABLE -> "预发布" to Color(0xFFD97706)
    UpdateStatus.UP_TO_DATE -> "已是最新" to Color(0xFF16A34A)
    UpdateStatus.NO_ASSET -> "无 APK 附件" to Color(0xFFEA580C)
    UpdateStatus.ERROR -> "检查失败" to Color(0xFFDC2626)
    UpdateStatus.UNKNOWN -> "待确认" to Color(0xFF6B7280)
    UpdateStatus.SKIPPED -> "已跳过" to Color(0xFF6B7280)
    UpdateStatus.TRACK_ONLY -> "仅关注" to Color(0xFF7C3AED)
}

private fun formatCheckTime(timestamp: Long): String =
    if (timestamp <= 0L) "尚未检查"
    else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))

@Composable
private fun RecommendSection(
    state: HomeUiState,
    onOpenRepo: (String) -> Unit,
    onNext: () -> Unit,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "为你推荐",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    "热门 Android 开源项目 · 点击查看仓库与 Releases",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            GlassTextButton(
                text = if (state.recLoading) "加载中…" else "换一批",
                onClick = onNext,
                enabled = !state.recLoading,
            )
        }
        if (state.recLoading && state.recommendations.isEmpty()) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        }
        if (state.recommendations.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(state.recommendations, key = { it.fullName }) { repo ->
                    RecommendCard(repo = repo, onClick = { onOpenRepo(repo.fullName) })
                }
            }
        }
        val recError = state.recError
        if (!recError.isNullOrBlank() && state.recommendations.isEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                "推荐加载失败：$recError",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun RecommendCard(repo: RepoSummary, onClick: () -> Unit) {
    GlassCard(
        onClick = onClick,
        modifier = Modifier.width(238.dp),
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    repo.name.trim().take(1).ifBlank { "G" }.uppercase(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    repo.fullName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "★ ${repo.stargazersCount} · ${repo.language ?: "未知语言"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        val desc = repo.description
        if (!desc.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (repo.topics.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repo.topics.take(2).forEach { topic -> GlassPill(topic, MaterialTheme.colorScheme.primary) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeFiltersBar(state: HomeUiState, viewModel: HomeViewModel) {
    GlassCard(contentPadding = PaddingValues(14.dp)) {
        GlassTextField(
            value = state.searchQuery,
            onValueChange = viewModel::setSearchQuery,
            placeholder = "搜索应用名 / 包名 / 仓库",
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HomeFilter.entries.forEach { filter ->
                val count = when (filter) {
                    HomeFilter.ALL -> state.candidates.size
                    HomeFilter.UPDATABLE -> state.candidates.count { it.status == UpdateStatus.UPDATE_AVAILABLE || it.status == UpdateStatus.PRERELEASE_AVAILABLE }
                    HomeFilter.SKIPPED -> state.candidates.count { it.status == UpdateStatus.SKIPPED }
                    HomeFilter.TRACK_ONLY -> state.candidates.count { it.trackOnly }
                    HomeFilter.OTHER -> state.candidates.count {
                        it.status != UpdateStatus.UPDATE_AVAILABLE && it.status != UpdateStatus.PRERELEASE_AVAILABLE &&
                            it.status != UpdateStatus.SKIPPED && !it.trackOnly
                    }
                }
                GlassButton(
                    text = "${filter.label} $count",
                    onClick = { viewModel.setHomeFilter(filter) },
                    primary = state.homeFilter == filter,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "当前显示 ${state.candidates.size} 个应用" + if (state.refreshing) " · 后台刷新中…" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (state.pendingCount > 0) {
                GlassTextButton("全部下载", viewModel::downloadAllUpdatable)
            }
        }
    }
}
