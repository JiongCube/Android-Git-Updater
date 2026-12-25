@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.github.updatemanager.feature.detail

import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.updatemanager.core.model.DownloadProgress
import com.github.updatemanager.core.model.DownloadStatus
import com.github.updatemanager.core.model.ReleaseAsset
import com.github.updatemanager.core.model.ReleaseInfo
import com.github.updatemanager.core.model.TranslationResult
import com.github.updatemanager.ui.theme.GlassButton
import com.github.updatemanager.ui.theme.GlassCard
import com.github.updatemanager.ui.theme.GlassPill
import com.github.updatemanager.ui.theme.GlassTextButton
import com.github.updatemanager.ui.theme.GlassTopBar
import com.github.updatemanager.ui.theme.MarkdownText
import com.github.updatemanager.ui.theme.ReleaseNotesSheet
import com.github.updatemanager.ui.theme.edgeFadeTop
import com.github.updatemanager.ui.theme.formatBytes
import com.github.updatemanager.ui.theme.formatIsoDate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun VersionDetailRoute(
    viewModel: VersionDetailViewModel,
    onBack: () -> Unit,
    onOpenRepo: (String) -> Unit,
    onOpenReadme: (String) -> Unit = onOpenRepo,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val visible = state.releases.filter { !it.draft }
    // 列表通常按发布时间倒序：每个版本的「上一版本」取紧随其后的那条
    val previousById = remember(visible) {
        visible.mapIndexed { index, release -> release.id to visible.getOrNull(index + 1) }.toMap()
    }
    var notesReleaseId by remember { mutableStateOf<Long?>(null) }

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
                title = "版本时间线",
                subtitle = state.title.ifBlank { state.repoFullName },
                onBack = onBack,
                actions = {
                    GlassTextButton(
                        text = if (state.refreshing) "刷新中…" else "刷新",
                        onClick = { viewModel.load(forceRefresh = true) },
                        enabled = !state.refreshing,
                    )
                },
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize().edgeFadeTop(18.dp),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "header") {
                    RepoHeader(
                        state = state,
                        onOpenRepo = { onOpenRepo(state.repoFullName) },
                        onOpenReadme = { onOpenReadme(state.repoFullName) },
                        onTogglePrerelease = viewModel::toggleIncludePrerelease,
                    )
                }
                val error = state.error
                if (!error.isNullOrBlank()) {
                    item(key = "error") {
                        GlassCard {
                            Text("无法加载 Release", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.height(4.dp))
                            Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (state.loading) {
                    item(key = "loading") {
                        Text(
                            "正在加载版本列表…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }
                if (!state.loading && visible.isEmpty() && error.isNullOrBlank()) {
                    item(key = "empty") {
                        GlassCard {
                            Text("还没有任何 Release", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(4.dp))
                            Text("该仓库尚未发布版本，或发布内容被删除。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                items(visible, key = { it.id }) { release ->
                    Box(modifier = Modifier.animateItem()) {
                        ReleaseCard(
                            release = release,
                            previousRelease = previousById[release.id],
                            state = state,
                            onToggleExpand = { viewModel.toggleExpand(release.id) },
                            onTranslate = { viewModel.translate(release) },
                            onShowNotes = { notesReleaseId = release.id },
                            taskIdForAsset = { asset -> viewModel.taskIdFor(release, asset) },
                            onDownloadAsset = { asset -> viewModel.openPrecheck(release, asset) },
                            onPause = { taskId -> viewModel.pauseDownload(taskId) },
                            onResume = { taskId -> viewModel.resumeDownload(taskId) },
                            onCancel = { taskId -> viewModel.cancelDownload(taskId) },
                            onInstall = { taskId -> viewModel.recheckDownloaded(taskId) },
                        )
                    }
                }
            }
        }
    }

    val prompt = state.installPrompt
    if (prompt != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissInstallPrompt,
            title = {
                Text(
                    when {
                        prompt.blocked -> "无法安装"
                        prompt.needsUninstall -> "安装提示（需先卸载）"
                        else -> "APK 校验完成"
                    },
                )
            },
            text = {
                Text(
                    prompt.message,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                when {
                    prompt.blocked -> TextButton(onClick = viewModel::dismissInstallPrompt) { Text("知道了") }
                    prompt.needsUninstall -> TextButton(onClick = viewModel::uninstallOldVersion) { Text("卸载旧版本") }
                    else -> TextButton(onClick = viewModel::confirmInstall) { Text("安装") }
                }
            },
            dismissButton = {
                if (!prompt.blocked) {
                    TextButton(onClick = viewModel::dismissInstallPrompt) { Text("取消") }
                }
            },
        )
    }

    val precheck = state.precheck
    if (precheck != null) {
        PrecheckDialog(
            precheck = precheck,
            onConfirm = viewModel::confirmPrecheck,
            onDismiss = viewModel::dismissPrecheck,
        )
    }

    val notesRelease = notesReleaseId?.let { id -> state.releases.firstOrNull { it.id == id } }
    if (notesRelease != null) {
        val translation = state.translations[notesRelease.id]
        ReleaseNotesSheet(
            appLabel = state.title.ifBlank { state.repoFullName },
            repoFullName = state.repoFullName,
            versionLine = notesRelease.displayTitle,
            metaLine = buildString {
                append(notesRelease.tagName)
                append(" · ")
                append(formatIsoDate(notesRelease.publishedAt ?: notesRelease.createdAt))
                if (notesRelease.prerelease) append(" · 预发布")
                if (translation != null) append(" · 译文（${translation.engine.name}）")
            },
            badgeText = if (notesRelease.prerelease) "预发布" else "稳定版",
            badgeColor = if (notesRelease.prerelease) Color(0xFFD97706) else Color(0xFF16A34A),
            markdown = translation?.text ?: notesRelease.body.ifBlank { "（该版本没有填写更新日志）" },
            onDismiss = { notesReleaseId = null },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (notesRelease.body.isNotBlank()) {
                    if (translation == null) {
                        GlassTextButton(
                            text = if (state.translatingId == notesRelease.id) "翻译中…" else "翻译为中文",
                            onClick = { viewModel.translate(notesRelease) },
                            enabled = state.translatingId == null,
                        )
                    } else {
                        GlassTextButton("清除译文", { viewModel.clearTranslation(notesRelease.id) })
                    }
                }
                GlassTextButton("关闭", { notesReleaseId = null })
            }
        }
    }
}

@Composable
private fun PrecheckDialog(
    precheck: AssetPrecheck,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val relationText = when (precheck.relation) {
        PrecheckRelation.NEWER -> "高于本机版本" to Color(0xFF16A34A)
        PrecheckRelation.SAME -> "与本机版本相同" to Color(0xFFD97706)
        PrecheckRelation.OLDER -> "低于本机版本" to Color(0xFFDC2626)
        PrecheckRelation.UNKNOWN -> "无法从标签判断" to Color(0xFF6B7280)
        PrecheckRelation.NOT_BOUND -> "未绑定本机应用" to Color(0xFF6B7280)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("下载前预检") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlassPill(if (precheck.isApk) "APK" else "附件", MaterialTheme.colorScheme.primary)
                    GlassPill(relationText.first, relationText.second)
                }
                Spacer(Modifier.height(8.dp))
                InfoLine("文件", precheck.asset.name)
                InfoLine("大小", formatBytes(precheck.asset.size))
                precheck.asset.contentType.takeIf { it.isNotBlank() }?.let { InfoLine("类型", it) }
                InfoLine("Release", "${precheck.releaseTag} · ${precheck.releaseTitle}")
                InfoLine(
                    "目标版本",
                    precheck.targetVersionName ?: "未知（以 APK 内 versionName / versionCode 为准）",
                )
                if (precheck.relation != PrecheckRelation.NOT_BOUND) {
                    InfoLine(
                        "本机版本",
                        if (precheck.installedVersionCode > 0L) {
                            "${precheck.installedVersionName.ifBlank { "未知" }}（versionCode ${precheck.installedVersionCode}）"
                        } else {
                            "未安装或无法读取"
                        },
                    )
                }
                InfoLine(
                    "SHA-256 摘要",
                    precheck.asset.digest?.substringAfter("sha256:")?.takeIf { it.isNotBlank() }
                        ?: "Release 未提供（完成后仍会校验 APK 签名）",
                )
                InfoLine(
                    "已知签名指纹",
                    if (precheck.knownSigners.isEmpty()) {
                        "尚无记录（首次通过后记录）"
                    } else {
                        precheck.knownSigners.joinToString("\n") { it.chunked(8).joinToString(":") }
                    },
                )
                InfoLine("下载线路", precheck.mirrorNames.joinToString(" → ").ifBlank { "官方直连" })
                val warning = precheck.warning
                if (!warning.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(warning, style = MaterialTheme.typography.bodySmall, color = Color(0xFFD97706))
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("开始下载") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(86.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun RepoHeader(
    state: VersionDetailUiState,
    onOpenRepo: () -> Unit,
    onOpenReadme: () -> Unit,
    onTogglePrerelease: () -> Unit,
) {
    GlassCard {
        Text(
            text = state.title.ifBlank { state.repoFullName },
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        val description = state.description
        if (!description.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "★ ${state.stars} · Fork ${state.forksCount} · 共 ${state.releases.count { !it.draft }} 个版本",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        val installedText = when {
            state.packageName.isBlank() -> "未选择本机应用（仅浏览版本）"
            state.installedVersionCode > 0L -> "本机已安装：${state.installedVersionName}（versionCode ${state.installedVersionCode}）· ${state.packageName}"
            else -> "本机未找到该应用：${state.packageName}"
        }
        Text(installedText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.lastCheckedAt?.let { at ->
            Spacer(Modifier.height(2.dp))
            Text(
                "上次检查：${formatDetailTime(at)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassButton("打开仓库主页", onOpenRepo, primary = false)
            GlassButton("查看 README", onOpenReadme, primary = false)
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { onTogglePrerelease() }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("检查更新时包含预发布版本", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    if (state.includePrerelease) "已开启：检查 prerelease 版本" else "已关闭：仅检查正式版本",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = state.includePrerelease, onCheckedChange = { onTogglePrerelease() })
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "提示：tag 名称与 APK 实际版本可能不一致，下载后以 APK Manifest 的 versionCode 为准。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ReleaseCard(
    release: ReleaseInfo,
    previousRelease: ReleaseInfo?,
    state: VersionDetailUiState,
    onToggleExpand: () -> Unit,
    onTranslate: () -> Unit,
    onShowNotes: () -> Unit,
    taskIdForAsset: (ReleaseAsset) -> String?,
    onDownloadAsset: (ReleaseAsset) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onInstall: (String) -> Unit,
) {
    val expanded = release.id in state.expandedIds
    val translation: TranslationResult? = state.translations[release.id]
    var showOriginal by remember(release.id) { mutableStateOf(false) }
    var showDiff by remember(release.id) { mutableStateOf(false) }
    val bodyText = if (translation != null && !showOriginal) translation.text else release.body
    val previousBody = previousRelease?.body.orEmpty()
    val canDiff = previousRelease != null && previousBody.isNotBlank() && release.body.isNotBlank()
    val diff = if (canDiff) remember(release.body, previousBody) { diffMarkdownLines(release.body, previousBody) } else emptyList()

    GlassCard(modifier = Modifier.animateContentSize()) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = release.displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append(release.tagName)
                        append(" · ")
                        append(formatIsoDate(release.publishedAt ?: release.createdAt))
                        release.author?.login?.takeIf { it.isNotBlank() }?.let { append(" · @$it") }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (release.prerelease) {
                GlassPill("预发布", Color(0xFFD97706))
            } else {
                GlassPill("稳定版", Color(0xFF16A34A))
            }
        }

        if (release.body.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            if (translation != null) {
                GlassPill(
                    text = if (showOriginal) "原文" else "译文 · ${translation.engine.name}${if (translation.cached) " · 缓存" else ""}",
                    color = Color(0xFF2563EB),
                )
                Spacer(Modifier.height(6.dp))
            }
            MarkdownText(
                markdown = bodyText,
                modifier = Modifier.fillMaxWidth(),
                maxLines = if (expanded) Int.MAX_VALUE else 10,
            )
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                if (release.body.length > 220) {
                    GlassTextButton(if (expanded) "收起" else "展开全文", onToggleExpand)
                }
                if (translation != null) {
                    GlassTextButton(if (showOriginal) "查看译文" else "查看原文", { showOriginal = !showOriginal })
                } else {
                    GlassTextButton(
                        text = if (state.translatingId == release.id) "翻译中…" else "翻译为中文",
                        onClick = onTranslate,
                        enabled = state.translatingId == null,
                    )
                }
                if (canDiff) {
                    val added = diff.count { it.second == DiffKind.ADDED }
                    val removed = diff.count { it.second == DiffKind.REMOVED }
                    GlassTextButton("对比上一版 +$added −$removed", { showDiff = true })
                }
                GlassTextButton("更新内容", onShowNotes)
            }
            if (canDiff && showDiff) {
                AlertDialog(
                    onDismissRequest = { showDiff = false },
                    title = { Text("相对上一版本（${previousRelease.tagName}）的日志差异") },
                    text = {
                        val changed = diff.filter { it.second != DiffKind.SAME }
                        if (changed.isEmpty()) {
                            Text("更新日志内容与上一版本相同。", style = MaterialTheme.typography.bodyMedium)
                        } else {
                            LazyColumn(modifier = Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                items(changed) { (line, kind) ->
                                    Text(
                                        text = (if (kind == DiffKind.ADDED) "+ " else "− ") + line,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (kind == DiffKind.ADDED) Color(0xFF16A34A) else Color(0xFFDC2626),
                                    )
                                }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { showDiff = false }) { Text("关闭") } },
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = "发布产物（${release.assets.size}）",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
        )
        if (release.assets.isEmpty()) {
            Text(
                "该版本没有上传任何附件",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        } else {
            release.assets.forEach { asset ->
                val taskId = taskIdForAsset(asset)
                val download = taskId?.let { state.downloads[it] }
                AssetDownloadRow(
                    asset = asset,
                    download = download,
                    isApk = asset.name.endsWith(".apk", ignoreCase = true),
                    onDownload = { onDownloadAsset(asset) },
                    onPause = { taskId?.let(onPause) },
                    onResume = { taskId?.let(onResume) },
                    onCancel = { taskId?.let(onCancel) },
                    onInstall = { taskId?.let(onInstall) },
                )
            }
        }
    }
}

@Composable
private fun AssetDownloadRow(
    asset: ReleaseAsset,
    download: DownloadProgress?,
    isApk: Boolean,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
) {
    val status = download?.status
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = asset.name,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (isApk) FontWeight.SemiBold else FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append(formatBytes(asset.size))
                        if (asset.contentType.isNotBlank()) append(" · ${asset.contentType}")
                        if (isApk) append(" · 可安装")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            when (status) {
                null, DownloadStatus.FAILED, DownloadStatus.CANCELED -> GlassTextButton(
                    text = if (status == DownloadStatus.FAILED) "重试" else "下载",
                    onClick = onDownload,
                )
                DownloadStatus.QUEUED, DownloadStatus.RUNNING, DownloadStatus.VERIFYING -> GlassTextButton("暂停", onPause)
                DownloadStatus.PAUSED -> GlassTextButton("继续", onResume)
                DownloadStatus.COMPLETED -> if (isApk) {
                    GlassTextButton("安装", onInstall)
                } else {
                    GlassTextButton("已保存", {}, enabled = false)
                }
            }
        }
        if (download != null) {
            Spacer(Modifier.height(3.dp))
            when (download.status) {
                DownloadStatus.QUEUED, DownloadStatus.RUNNING, DownloadStatus.VERIFYING -> {
                    if (download.totalBytes > 0 && download.status == DownloadStatus.RUNNING) {
                        LinearProgressIndicator(progress = { download.fraction }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            downloadLine(download),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        GlassTextButton("取消", onCancel)
                    }
                }
                DownloadStatus.PAUSED -> {
                    if (download.totalBytes > 0) {
                        LinearProgressIndicator(progress = { download.fraction }, modifier = Modifier.fillMaxWidth())
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "已暂停 · ${formatBytes(download.downloadedBytes)} / ${if (download.totalBytes > 0) formatBytes(download.totalBytes) else "未知大小"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        GlassTextButton("取消", onCancel)
                    }
                }
                DownloadStatus.COMPLETED -> Text(
                    text = download.exportedPath ?: download.filePath ?: "已保存",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                DownloadStatus.FAILED -> Text(
                    text = "下载失败：${download.error ?: "未知错误"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
                DownloadStatus.CANCELED -> Unit
            }
        }
    }
}

private fun downloadLine(download: DownloadProgress): String = when (download.status) {
    DownloadStatus.VERIFYING -> "正在校验 SHA-256…"
    DownloadStatus.QUEUED -> "排队中…"
    else -> buildString {
        append(
            if (download.totalBytes > 0) {
                "${formatBytes(download.downloadedBytes)} / ${formatBytes(download.totalBytes)}"
            } else {
                formatBytes(download.downloadedBytes)
            },
        )
        if (download.speedBytesPerSec > 0) append(" · ${formatBytes(download.speedBytesPerSec)}/s")
    }
}

private enum class DiffKind { ADDED, REMOVED, SAME }

/** 行级粗粒度差异：忽略空行，比较去首尾空白后的行集合，保留新版本中的原始顺序。 */
private fun diffMarkdownLines(current: String, previous: String): List<Pair<String, DiffKind>> {
    fun lines(text: String) = text.replace("\r\n", "\n").lines().map { it.trim() }.filter { it.isNotEmpty() }
    val cur = lines(current)
    val prev = lines(previous)
    val curSet = cur.toSet()
    val prevSet = prev.toSet()
    val result = mutableListOf<Pair<String, DiffKind>>()
    cur.forEach { line -> result += line to if (line in prevSet) DiffKind.SAME else DiffKind.ADDED }
    prev.forEach { line -> if (line !in curSet) result += line to DiffKind.REMOVED }
    return result
}

private fun formatDetailTime(timestamp: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
