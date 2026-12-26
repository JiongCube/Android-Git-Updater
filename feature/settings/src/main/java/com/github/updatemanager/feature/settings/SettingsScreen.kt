@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.github.updatemanager.feature.settings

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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.updatemanager.core.download.ShizukuState
import com.github.updatemanager.core.download.ShizukuSupport
import com.github.updatemanager.core.model.DownloadStatus
import com.github.updatemanager.core.model.GlassTier
import com.github.updatemanager.core.model.LogEntry
import com.github.updatemanager.core.model.LogLevel
import com.github.updatemanager.core.model.MirrorHealth
import com.github.updatemanager.core.model.MirrorKind
import com.github.updatemanager.core.model.MirrorProbeResult
import com.github.updatemanager.core.model.ThemeConfig
import com.github.updatemanager.core.model.TranslateEngine
import com.github.updatemanager.core.translate.OpusModelStatus
import com.github.updatemanager.ui.theme.AppThemeTokens
import com.github.updatemanager.ui.theme.GlassButton
import com.github.updatemanager.ui.theme.GlassCard
import com.github.updatemanager.ui.theme.GlassPill
import com.github.updatemanager.ui.theme.GlassTextButton
import com.github.updatemanager.ui.theme.GlassTextField
import com.github.updatemanager.ui.theme.GlassTierResolver
import com.github.updatemanager.ui.theme.GlassTopBar
import com.github.updatemanager.ui.theme.ResolvedGlassTier
import com.github.updatemanager.ui.theme.SectionLabel
import com.github.updatemanager.ui.theme.formatBytes
import com.github.updatemanager.ui.theme.formatEpochDate

@Composable
fun SettingsRoute(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onOpenSelfRepo: (String) -> Unit = {},
    onOpenAppHistory: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var notificationsGranted by remember { mutableStateOf(hasNotificationPermission(context)) }
    var canInstallPackages by remember { mutableStateOf(context.packageManager.canRequestPackageInstalls()) }
    var canReadApps by remember { mutableStateOf(canReadInstalledApps(context)) }
    var shizukuState by remember { mutableStateOf(ShizukuSupport.state()) }
    var notificationDeniedOnce by remember { mutableStateOf(false) }
    var showTranslationCache by remember { mutableStateOf(false) }
    var showDownloadFiles by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }
    var showAddRule by remember { mutableStateOf(false) }
    var ruleLabel by remember { mutableStateOf("") }
    var ruleRepoPattern by remember { mutableStateOf(".*") }
    var ruleAssetPattern by remember { mutableStateOf("") }
    var ruleExcludePattern by remember { mutableStateOf("") }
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
                shizukuState = ShizukuSupport.state()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(Unit) {
        val listener = ShizukuSupport.addPermissionListener { granted ->
            shizukuState = if (granted) ShizukuState.READY else ShizukuState.PERMISSION_DENIED
        }
        onDispose { runCatching { listener?.close() } }
    }
    val requestNotifications: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationDeniedOnce) {
            runCatching { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        } else {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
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
    val openAppDetails: () -> Unit = {
        runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    LaunchedEffect(state.message) {
        val message = state.message
        if (message != null) {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            viewModel.dismissMessage()
        }
    }

    var showImportBackup by remember { mutableStateOf(false) }
    var backupInput by remember { mutableStateOf("") }
    var showImportObtainium by remember { mutableStateOf(false) }
    var obtainiumInput by remember { mutableStateOf("") }
    var showImportRepos by remember { mutableStateOf(false) }
    var reposInput by remember { mutableStateOf("") }

    val dirPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            viewModel.setDownloadDir(uri.toString())
        }
    }
    var exportForFile by remember { mutableStateOf<String?>(null) }
    val exportFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = exportForFile
        if (uri != null && text != null) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            }.isSuccess
            Toast.makeText(context, if (ok) "备份已保存到文件" else "保存备份文件失败", Toast.LENGTH_SHORT).show()
        }
        exportForFile = null
    }
    val importFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            }.getOrNull()
            if (text.isNullOrBlank()) {
                Toast.makeText(context, "无法读取所选备份文件", Toast.LENGTH_SHORT).show()
            } else {
                viewModel.importBackup(text)
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).windowInsetsPadding(WindowInsets.safeDrawing)) {
            GlassTopBar(title = "设置", subtitle = "主题 · 认证 · 镜像 · 翻译 · 数据", onBack = onBack)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "theme") { ThemeSection(state, viewModel) }
                item(key = "auth") { AuthSection(state, viewModel) }
                item(key = "permissions") {
                    PermissionsSection(
                        notificationsGranted = notificationsGranted,
                        canInstallPackages = canInstallPackages,
                        canReadApps = canReadApps,
                        onRequestNotifications = requestNotifications,
                        onOpenInstallSettings = openInstallSettings,
                        onOpenAppDetails = openAppDetails,
                    )
                }
                item(key = "shizuku") {
                    ShizukuSection(
                        state = state,
                        viewModel = viewModel,
                        shizukuState = shizukuState,
                        onRequestPermission = {
                            ShizukuSupport.requestPermission()
                            shizukuState = ShizukuSupport.state()
                        },
                    )
                }
                item(key = "mirror") { MirrorSection(state, viewModel) }
                item(key = "rules") {
                    RulesSection(
                        state = state,
                        onAddClick = {
                            ruleLabel = ""
                            ruleRepoPattern = ".*"
                            ruleAssetPattern = ""
                            ruleExcludePattern = ""
                            showAddRule = true
                        },
                        onDelete = viewModel::deleteAssetRule,
                    )
                }
                item(key = "translate") { TranslateSection(state, viewModel) }
                item(key = "strategy") { StrategySection(state, viewModel) }
                item(key = "storage") {
                    StorageSection(
                        state = state,
                        onChooseDir = { dirPicker.launch(null) },
                        onResetDir = { viewModel.setDownloadDir(null) },
                        onToggleWifiOnly = viewModel::setWifiOnlyDownload,
                        onToggleAutoUpdate = viewModel::setAutoUpdateEnabled,
                    )
                }
                item(key = "cache") {
                    CacheSection(
                        state = state,
                        viewModel = viewModel,
                        onShowTranslations = { showTranslationCache = true },
                        onShowFiles = { showDownloadFiles = true },
                    )
                }
                item(key = "app_history") {
                    VersionHistoryShortcut(
                        count = state.versionHistoryCount,
                        onOpen = onOpenAppHistory,
                    )
                }
                item(key = "logs") {
                    LogsSection(
                        state = state,
                        viewModel = viewModel,
                        onShowLogs = { showLogs = true },
                    )
                }
                item(key = "about") {
                    AboutSection(state = state, viewModel = viewModel, onOpenSelfRepo = onOpenSelfRepo)
                }
                item(key = "data") {
                    DataSection(
                        state = state,
                        onExport = viewModel::exportBackup,
                        onImportClick = { showImportBackup = true; backupInput = "" },
                        onImportFromFile = { importFileLauncher.launch(arrayOf("*/*")) },
                        onObtainiumClick = { showImportObtainium = true; obtainiumInput = "" },
                        onExportRepos = viewModel::exportRepos,
                        onImportReposClick = { showImportRepos = true; reposInput = "" },
                        onClearCaches = viewModel::clearCaches,
                    )
                }
            }
        }
    }

    val exported = state.backupExport
    if (exported != null) {
        val clipboard = LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = viewModel::dismissExport,
            title = { Text("JSON 备份") },
            text = {
                Column {
                    Text(
                        "备份不包含 PAT、翻译服务 Key 等任何密钥。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    GlassTextField(
                        value = exported,
                        onValueChange = {},
                        placeholder = "",
                        singleLine = false,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 260.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(exported))
                    viewModel.dismissExport()
                }) { Text("复制并关闭") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        exportForFile = exported
                        exportFileLauncher.launch("github-update-manager-backup-${System.currentTimeMillis()}.json")
                        viewModel.dismissExport()
                    }) { Text("保存为文件") }
                    TextButton(onClick = viewModel::dismissExport) { Text("关闭") }
                }
            },
        )
    }

    val repoExported = state.repoExport
    if (repoExported != null) {
        val clipboard = LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = viewModel::dismissRepoExport,
            title = { Text("仓库列表") },
            text = {
                Column {
                    Text(
                        "把下面这段 JSON 复制后，在另一台设备「导入仓库列表」即可恢复关注；本机已安装的应用会自动绑定。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    GlassTextField(
                        value = repoExported,
                        onValueChange = {},
                        placeholder = "",
                        singleLine = false,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 260.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(repoExported))
                    viewModel.dismissRepoExport()
                }) { Text("复制并关闭") }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissRepoExport) { Text("关闭") } },
        )
    }

    if (showImportRepos) {
        AlertDialog(
            onDismissRequest = { showImportRepos = false },
            title = { Text("导入仓库列表") },
            text = {
                GlassTextField(
                    value = reposInput,
                    onValueChange = { reposInput = it },
                    placeholder = "粘贴之前导出的仓库列表 JSON",
                    singleLine = false,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 220.dp),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.importRepos(reposInput)
                    showImportRepos = false
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { showImportRepos = false }) { Text("取消") } },
        )
    }

    if (showImportBackup) {
        AlertDialog(
            onDismissRequest = { showImportBackup = false },
            title = { Text("导入 JSON 备份") },
            text = {
                GlassTextField(
                    value = backupInput,
                    onValueChange = { backupInput = it },
                    placeholder = "粘贴之前导出的备份 JSON",
                    singleLine = false,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 220.dp),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.importBackup(backupInput)
                    showImportBackup = false
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { showImportBackup = false }) { Text("取消") } },
        )
    }

    if (showImportObtainium) {
        AlertDialog(
            onDismissRequest = { showImportObtainium = false },
            title = { Text("导入 Obtainium 配置") },
            text = {
                Column {
                    Text(
                        "粘贴 Obtainium 导出的 JSON（应用列表），提取仓库地址与可选资产正则生成匹配规则。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    GlassTextField(
                        value = obtainiumInput,
                        onValueChange = { obtainiumInput = it },
                        placeholder = "Obtainium 导出的 JSON",
                        singleLine = false,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 220.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.importObtainium(obtainiumInput)
                    showImportObtainium = false
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { showImportObtainium = false }) { Text("取消") } },
        )
    }
    if (showTranslationCache) {
        AlertDialog(
            onDismissRequest = { showTranslationCache = false },
            title = { Text("译文缓存（${state.translationCacheCount} 条）") },
            text = {
                if (state.translationCacheItems.isEmpty()) {
                    Text("暂无缓存译文", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(
                            state.translationCacheItems,
                            key = { it.contentHash + it.language + it.engine },
                        ) { item ->
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    GlassPill(item.engine, MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "${item.language} · ${formatEpochDate(item.createdAt)} · 原文 ${item.sourceLength} 字符",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    GlassTextButton("删除", {
                                        viewModel.deleteTranslationCacheItem(item.contentHash, item.language)
                                    })
                                }
                                Text(
                                    item.preview.ifBlank { item.text.take(60) },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearTranslationCache()
                    showTranslationCache = false
                }) { Text("清空全部") }
            },
            dismissButton = { TextButton(onClick = { showTranslationCache = false }) { Text("关闭") } },
        )
    }

    if (showDownloadFiles) {
        AlertDialog(
            onDismissRequest = { showDownloadFiles = false },
            title = { Text("下载缓存文件（${state.downloadFiles.size} 个）") },
            text = {
                if (state.downloadFiles.isEmpty()) {
                    Text("暂无下载文件", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(state.downloadFiles, key = { it.path }) { file ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        file.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${formatBytes(file.sizeBytes)} · ${formatEpochDate(file.lastModified)}" + if (file.isPartial) " · 未完成" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                GlassTextButton("删除", { viewModel.deleteDownloadFile(file.path) })
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearDownloadFiles()
                    showDownloadFiles = false
                }) { Text("清空全部") }
            },
            dismissButton = { TextButton(onClick = { showDownloadFiles = false }) { Text("关闭") } },
        )
    }

    if (showLogs) {
        val clipboard = LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = { showLogs = false },
            title = { Text("运行日志（最近 ${minOf(300, state.logs.size)} 条）") },
            text = {
                if (state.logs.isEmpty()) {
                    Text("暂无日志", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 400.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        items(state.logs.takeLast(300).reversed()) { entry ->
                            Text(
                                text = entry.formatFull(),
                                style = MaterialTheme.typography.labelSmall,
                                color = logColor(entry.level),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(viewModel.exportLogsText()))
                    Toast.makeText(context, "日志已复制到剪贴板", Toast.LENGTH_SHORT).show()
                }) { Text("复制全部") }
            },
            dismissButton = { TextButton(onClick = { showLogs = false }) { Text("关闭") } },
        )
    }
    if (showAddRule) {
        AlertDialog(
            onDismissRequest = { showAddRule = false },
            title = { Text("添加 Asset 匹配规则") },
            text = {
                Column {
                    Text(
                        "匹配顺序：仓库正则命中后，按资产文件名正则筛选并排除；留空的文件名正则使用默认 .apk 匹配。优先级高于内置打分。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    GlassTextField(ruleLabel, { ruleLabel = it }, "规则名称（如 MyApp arm64）", Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    GlassTextField(ruleRepoPattern, { ruleRepoPattern = it }, "仓库正则，如 ^owner/myapp$（默认 .*）", Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    GlassTextField(ruleAssetPattern, { ruleAssetPattern = it }, "资产文件名正则，如 .*arm64.*\\.apk$", Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    GlassTextField(ruleExcludePattern, { ruleExcludePattern = it }, "排除正则（可留空）", Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (viewModel.saveAssetRule(ruleLabel, ruleRepoPattern, ruleAssetPattern, ruleExcludePattern)) {
                        showAddRule = false
                    }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showAddRule = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun ThemeSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    val theme = state.theme
    GlassCard {
        SectionTitle("主题与液态玻璃", "实时生效 · 高自定义 ThemeConfig")
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ThemeConfig.PRESETS.forEach { preset ->
                ChoiceChip(
                    text = preset.name,
                    selected = theme.presetId == preset.id,
                    onClick = { viewModel.selectPreset(preset.id) },
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        SettingSwitchRow(
            title = "深色模式",
            subtitle = "深浅色共用 ThemeConfig，独立配色由预设与系统色板推导",
            checked = theme.darkTheme,
            onCheckedChange = { checked -> viewModel.updateTheme { it.copy(darkTheme = checked) } },
        )
        val glassEnabled = theme.glassTier != GlassTier.NONE
        SettingSwitchRow(
            title = "启用液态玻璃（模糊 / AGSL 折射）",
            subtitle = "关闭后使用纯色卡片，最流畅（默认预设为关闭）；开启时 Android 13+ 使用 AGSL 折射，Android 12 使用实时模糊",
            checked = glassEnabled,
            onCheckedChange = { checked ->
                viewModel.updateTheme { it.copy(glassTier = if (checked) GlassTier.AUTO else GlassTier.NONE) }
            },
        )
        val tier = GlassTierResolver.resolve(theme)
        val tierText = when (tier) {
            ResolvedGlassTier.NONE -> "关闭（纯色卡片，无模糊/折射）"
            ResolvedGlassTier.FULL -> "Full（实时模糊 + AGSL 折射）"
            ResolvedGlassTier.REDUCED -> "Reduced（平台模糊 + 轻高光）"
            ResolvedGlassTier.SCRIM -> "Scrim（半透明纯色 + 高光边框）"
        }
        Text(
            "当前玻璃档位：$tierText · Haze 2.0.1（Android 13+ AGSL 实时折射/色散，Android 12 实时模糊，低版本/省电自动回退）",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        if (glassEnabled) {
            SliderRow("模糊半径", "${theme.blurRadius.toInt()} dp", theme.blurRadius, 0f..40f) { value ->
                viewModel.updateTheme { it.copy(blurRadius = value) }
            }
            SliderRow("玻璃不透明度", "${(theme.opacity * 100).toInt()}%", theme.opacity, 0.35f..0.98f) { value ->
                viewModel.updateTheme { it.copy(opacity = value) }
            }
            SliderRow("高光强度", "${(theme.highlightStrength * 100).toInt()}%", theme.highlightStrength, 0f..1f) { value ->
                viewModel.updateTheme { it.copy(highlightStrength = value) }
            }
        } else {
            Text(
                "已关闭液态玻璃：卡片为纯色 + 轻描边，不执行背景模糊与折射着色器；滚动更省电、更流畅。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SliderRow("圆角半径", "${theme.cornerRadius.toInt()} dp", theme.cornerRadius, 6f..34f) { value ->
            viewModel.updateTheme { it.copy(cornerRadius = value) }
        }
        SliderRow("字号缩放", String.format("%.2fx", theme.fontScale), theme.fontScale, 0.85f..1.3f) { value ->
            viewModel.updateTheme { it.copy(fontScale = value) }
        }
        Spacer(Modifier.height(4.dp))
        GlassButton("恢复当前预设默认值", { viewModel.selectPreset(theme.presetId) }, primary = false)
    }
}

@Composable
private fun AuthSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    var patInput by remember { mutableStateOf("") }
    var clientIdInput by remember { mutableStateOf("") }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    LaunchedEffect(state.oauthClientId) {
        if (clientIdInput.isBlank() && state.oauthClientId.isNotBlank()) clientIdInput = state.oauthClientId
    }
    val authStatus = when {
        state.hasPat -> "已配置 PAT（${state.patHint}）"
        state.hasOAuth -> "已通过 OAuth 登录（${state.oauthHint}）"
        else -> "匿名访问（60 次/小时）"
    }
    GlassCard {
        SectionTitle("GitHub 认证", "匿名 60 次/小时 · PAT / OAuth 5000 次/小时")
        Spacer(Modifier.height(4.dp))
        Text(
            text = "当前状态：$authStatus",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        GlassTextField(
            value = patInput,
            onValueChange = { patInput = it },
            placeholder = "粘贴细粒度 PAT（只需公开仓库只读权限）",
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassButton("保存 PAT", {
                viewModel.savePat(patInput)
                patInput = ""
            }, enabled = patInput.isNotBlank())
            GlassButton("清除 PAT", viewModel::clearPat, enabled = state.hasPat, primary = false)
        }

        Spacer(Modifier.height(14.dp))
        Text(
            "OAuth 设备码登录",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "在 GitHub 创建 GitHub 应用（或 OAuth App），勾选「启用设备流 / Enable Device Flow」，给存储库授予「内容」只读（如需查看 Issues 再给「议题」只读），把 Client ID 填到下方，点击登录后到浏览器输入验证码即可，无需 Client Secret。GitHub 应用默认的 8 小时访问令牌会自动用刷新令牌续期；未勾选令牌过期时为长期有效。访问私有仓库请改用 PAT。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        GlassTextField(
            value = clientIdInput,
            onValueChange = { clientIdInput = it.trim() },
            placeholder = "Client ID（Iv23li… 或 Ov23li…）",
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            GlassButton(
                text = if (state.oauthPending) "等待授权…" else "OAuth 一键登录",
                onClick = { viewModel.startOAuthLogin(clientIdInput) },
                enabled = clientIdInput.isNotBlank() && !state.oauthPending,
            )
            GlassButton("退出 OAuth 登录", viewModel::logoutOAuth, enabled = state.hasOAuth && !state.oauthPending, primary = false)
            if (state.oauthPending) {
                GlassTextButton("取消登录", viewModel::cancelOAuthLogin)
            }
        }
        val device = state.oauthDevice
        if (device != null) {
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                    .padding(12.dp),
            ) {
                Text(
                    "在浏览器打开 GitHub，并输入以下验证码",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = device.userCode,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = device.statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val minutesLeft = ((device.expiresAt - System.currentTimeMillis()) / 60000L).coerceAtLeast(1L)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "验证码约 $minutesLeft 分钟内有效",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlassButton("打开授权页", {
                        val uri = device.verificationUriComplete?.takeIf { it.isNotBlank() } ?: device.verificationUri
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }.onFailure { Toast.makeText(context, "无法打开浏览器，请手动访问 ${device.verificationUri}", Toast.LENGTH_LONG).show() }
                    })
                    GlassButton("复制验证码", {
                        clipboard.setText(AnnotatedString(device.userCode))
                        Toast.makeText(context, "验证码已复制", Toast.LENGTH_SHORT).show()
                    }, primary = false)
                }
                if (state.oauthPending) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
        val oauthError = state.oauthError
        if (!oauthError.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "OAuth 登录失败：$oauthError",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "访问令牌、刷新令牌与 Client ID 通过 Android Keystore 加密保存，不写入日志、JSON 备份与系统备份；访问令牌会在过期前 5 分钟自动续期，认证信息只发送给 GitHub 官方 api.github.com，不会发送给第三方加速镜像。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MirrorSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    var kind by remember { mutableStateOf(MirrorKind.ASSET) }
    var name by remember { mutableStateOf("") }
    var template by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    GlassCard {
        SectionTitle("多镜像管理", "API / 网页 / Release 资产三类独立配置，官方优先 + 慢响应自动并行竞速 + 失败切换")
        Spacer(Modifier.height(4.dp))
        Text(
            "国内加速：首选端点超过 800ms 未返回时自动并行启动镜像竞速，采用最快响应；下载前并行探测并优先最快线路。认证令牌只发送给官方 api.github.com，绝不发给镜像。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MirrorKind.entries.forEach { item ->
                ChoiceChip(
                    text = when (item) {
                        MirrorKind.API -> "API 端点"
                        MirrorKind.WEB -> "网页/主页"
                        MirrorKind.ASSET -> "Release 资产"
                    },
                    selected = kind == item,
                    onClick = { kind = item },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        // 官方直连的延迟 / 优先级状态
        val officialProbe = state.mirrorProbeResults.lastOrNull { it.kind == kind && it.mirrorId == "official" }
        val officialHealth = state.mirrorHealth["${kind.name}:official"]
        val officialFirst = state.mirrorSettings.officialFirstByKind[kind] ?: state.mirrorSettings.preferOfficial
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("官方直连", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    GlassPill(if (officialFirst) "当前优先" else "当前靠后", if (officialFirst) Color(0xFF16A34A) else Color(0xFF6B7280))
                }
                val (text, color) = when {
                    officialProbe != null && officialProbe.success -> "延迟：${officialProbe.latencyMs ?: 0} ms（最近测速）" to Color(0xFF16A34A)
                    officialProbe != null -> "延迟：测速失败${officialProbe.error?.let { "（$it）" } ?: ""}" to Color(0xFFDC2626)
                    officialHealth?.lastLatencyMs != null -> "延迟：${officialHealth.lastLatencyMs} ms（最近请求）" to Color(0xFF16A34A)
                    officialHealth != null && officialHealth.failures > 0 -> "延迟：最近请求失败" to Color(0xFFDC2626)
                    else -> "延迟：未测速" to MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(text, style = MaterialTheme.typography.labelSmall, color = color)
            }
        }
        Spacer(Modifier.height(4.dp))
        val mirrors = state.mirrorSettings.mirrors.filter { it.kind == kind }
        if (mirrors.isEmpty()) {
            Text("该类型暂无镜像，下载失败时仅尝试官方地址。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            mirrors.forEach { mirror ->
                val probe = state.mirrorProbeResults.lastOrNull { it.kind == kind && it.mirrorId == mirror.id }
                val health = state.mirrorHealth["${kind.name}:${mirror.id}"]
                val (latencyText, latencyColor) = when {
                    probe != null && probe.success -> "延迟：${probe.latencyMs ?: 0} ms" to Color(0xFF16A34A)
                    probe != null -> "延迟：失败${probe.error?.let { "（$it）" } ?: ""}" to Color(0xFFDC2626)
                    health?.lastLatencyMs != null -> "延迟：${health.lastLatencyMs} ms（最近请求）" to Color(0xFF16A34A)
                    health != null && health.failures > 0 -> "延迟：最近失败" to Color(0xFFDC2626)
                    else -> "延迟：未测速" to MaterialTheme.colorScheme.onSurfaceVariant
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(mirror.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            Text(latencyText, style = MaterialTheme.typography.labelSmall, color = latencyColor)
                        }
                        Text(mirror.template, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Switch(checked = mirror.enabled, onCheckedChange = { viewModel.toggleMirror(mirror.id) })
                    GlassTextButton("删除", { viewModel.removeMirror(mirror.id) })
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("添加镜像", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        GlassTextField(name, { name = it }, "镜像名称（如 自建 Worker）", Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        GlassTextField(template, { template = it }, "URL 模板，例如 https://gh-proxy.com/{url}", Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        GlassButton("添加镜像", {
            if (viewModel.addMirror(kind, name, template)) {
                name = ""
                template = ""
            }
        })
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassTextButton("复制镜像配置 JSON", {
                clipboard.setText(AnnotatedString(viewModel.exportMirrorsJson()))
                Toast.makeText(context, "镜像配置已复制到剪贴板", Toast.LENGTH_SHORT).show()
            })
            GlassTextButton("从剪贴板导入镜像", {
                val text = clipboard.getText()?.text
                if (text.isNullOrBlank()) {
                    Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
                } else {
                    viewModel.importMirrorsJson(text)
                }
            })
        }

        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton(
                text = if (state.testingMirrors) "测速中…" else "测速并自动选择最快镜像",
                onClick = viewModel::testMirrors,
                enabled = !state.testingMirrors,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "对 API / 网页 / 资产三类分别探测官方与所有启用镜像，按实测延迟自动重排优先级；自定义镜像同样参与测速。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.mirrorProbeResults.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            ProbeResults(state.mirrorProbeResults)
        }

        Spacer(Modifier.height(12.dp))
        Text("健康度面板", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        if (state.mirrorHealth.isEmpty()) {
            Text("暂无请求记录，检查更新或下载后自动统计延迟与成功率。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            state.mirrorHealth.values.sortedByDescending { it.lastLatencyMs ?: Long.MAX_VALUE }.forEach { health ->
                HealthRow(health)
            }
            Spacer(Modifier.height(6.dp))
            GlassButton("重置健康度", viewModel::resetMirrorHealth, primary = false)
        }
    }
}

@Composable
private fun HealthRow(health: MirrorHealth) {
    val rate = if (health.total == 0) 0 else (health.successRate * 100).toInt()
    Text(
        text = "${health.kind.name} · ${health.mirrorId} · 成功 ${health.successes} / 失败 ${health.failures}（$rate%）" +
            (health.lastLatencyMs?.let { " · ${it}ms" } ?: ""),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun TranslateSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    val config = state.translator
    var azureKeyInput by remember { mutableStateOf("") }
    var googleKeyInput by remember { mutableStateOf("") }
    var customKeyInput by remember { mutableStateOf("") }

    GlassCard {
        SectionTitle("多途径翻译", "Azure + Google Cloud + 自定义端点 + 离线神经翻译 + 词表插件")
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                TranslateEngine.AUTO to "自动降级",
                TranslateEngine.AZURE to "Azure",
                TranslateEngine.GOOGLE to "Google",
                TranslateEngine.LIBRE to "自定义端点",
                TranslateEngine.OFFLINE_OPUS to "离线翻译",
                TranslateEngine.ML_KIT to "ML Kit",
            ).forEach { (engine, label) ->
                ChoiceChip(text = label, selected = config.preferred == engine, onClick = {
                    viewModel.updateTranslator { it.copy(preferred = engine) }
                })
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "降级顺序：Azure → Google Cloud Translation → 自定义端点 → 离线翻译（神经模型优先，未就绪降级词表插件）→ ML Kit（未配置或无 Key 的引擎自动跳过）。译文按「原文内容 SHA-256 + 语言 + 引擎」持久化缓存，相同内容再次翻译直接复用、无需联网；可在「缓存管理」查看与清理。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(12.dp))
        Text("Azure AI Translator", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        GlassTextField(config.azureEndpoint, { value -> viewModel.updateTranslator { it.copy(azureEndpoint = value) } }, "Endpoint，默认 https://api.cognitive.microsofttranslator.com", Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        GlassTextField(config.azureRegion, { value -> viewModel.updateTranslator { it.copy(azureRegion = value) } }, "Region（如 eastasia，可留空）", Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        GlassTextField(azureKeyInput, { azureKeyInput = it }, "Azure Key（${if (state.hasAzureKey) state.azureKeyHint else "未设置"}）", Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        GlassButton("保存 Azure Key", {
            viewModel.saveAzureKey(azureKeyInput)
            azureKeyInput = ""
        }, enabled = azureKeyInput.isNotBlank(), primary = false)

        Spacer(Modifier.height(12.dp))
        Text("Google Cloud Translation（官方 v2 API）", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        GlassTextField(
            googleKeyInput,
            { googleKeyInput = it },
            "Google Cloud Translation API Key（${if (state.hasGoogleKey) state.googleKeyHint else "未设置"}）",
            Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        GlassButton("保存 Google Key", {
            viewModel.saveGoogleKey(googleKeyInput)
            googleKeyInput = ""
        }, enabled = googleKeyInput.isNotBlank(), primary = false)
        Spacer(Modifier.height(4.dp))
        Text(
            "仅调用官方 translation.googleapis.com（v2，Key 需在 Google Cloud Console 启用 Cloud Translation API）；不使用非官方翻译端点。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(12.dp))
        Text("自定义端点（LibreTranslate 协议）", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        GlassTextField(config.customEndpoint, { value -> viewModel.updateTranslator { it.copy(customEndpoint = value) } }, "例如 https://your-libretranslate.example.com", Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        GlassTextField(customKeyInput, { customKeyInput = it }, "自定义端点 API Key（${if (state.hasCustomKey) state.customKeyHint else "可留空"}）", Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        GlassButton("保存自定义端点 Key", {
            viewModel.saveCustomKey(customKeyInput)
            customKeyInput = ""
        }, enabled = customKeyInput.isNotBlank(), primary = false)

        Spacer(Modifier.height(12.dp))
        Text("离线翻译插件（独立 APK · 可选）", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (state.offlinePluginInstalled) {
                        "已检测到：${state.offlinePluginLabel.ifBlank { "离线翻译插件" }} ${state.offlinePluginVersion}"
                    } else {
                        "未检测到离线翻译插件 APK"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    if (state.offlinePluginInstalled) {
                        "插件不声明网络权限；内置术语/短语离线翻译，可单独停用而无需卸载"
                    } else {
                        "安装 github-update-manager-offline-translate-plugin-*.apk 后点右侧重新检测；不安装不影响其他翻译引擎"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            GlassButton("重新检测插件", viewModel::refreshPluginStatus, primary = false)
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("启用离线翻译插件", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    "关闭后降级链会跳过离线插件（即使已安装）；也可在上方首选引擎中直接指定",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = config.offlinePluginEnabled,
                onCheckedChange = { checked -> viewModel.updateTranslator { cfg -> cfg.copy(offlinePluginEnabled = checked) } },
            )
        }

        Spacer(Modifier.height(12.dp))
        Text("离线神经翻译（Opus-MT · 可选）", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        val opus = state.opusModel
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                when (opus.status) {
                    OpusModelStatus.READY -> {
                        Text("已就绪：端侧神经翻译，不联网", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        Text("优先于词表插件，译文更自然；模型占用约 114 MB，可随时删除", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OpusModelStatus.DOWNLOADING -> {
                        Text("正在下载模型… ${(opus.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        Text("约 114 MB，请保持网络连接；完成后自动生效", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OpusModelStatus.FAILED -> {
                        Text("下载失败", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        Text(opus.error ?: "未知错误，可重试或检查网络", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OpusModelStatus.IDLE -> {
                        Text("未下载：需联网下载约 114 MB", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        Text("下载后离线翻译优先使用端侧神经模型，未就绪时自动降级词表插件", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            when (opus.status) {
                OpusModelStatus.READY -> GlassButton("删除模型", viewModel::deleteOpusModel, primary = false)
                OpusModelStatus.DOWNLOADING -> GlassButton("取消下载", viewModel::cancelOpusModel, primary = false)
                OpusModelStatus.FAILED -> GlassButton("重新下载", viewModel::downloadOpusModel, primary = false)
                OpusModelStatus.IDLE -> GlassButton("下载模型", viewModel::downloadOpusModel, primary = false)
            }
        }
    }
}

@Composable
private fun StrategySection(state: SettingsUiState, viewModel: SettingsViewModel) {
    GlassCard {
        SectionTitle("检查与通知", "后台定时检查（WorkManager）+ 更新通知；桌面小组件留待后续")
        Spacer(Modifier.height(8.dp))
        SettingSwitchRow(
            title = "新绑定应用默认包含预发布版本",
            subtitle = "仅影响之后新增的绑定，已有绑定可在各自卡片上单独开关",
            checked = state.includePrereleaseDefault,
            onCheckedChange = viewModel::setIncludePrereleaseDefault,
        )
        Spacer(Modifier.height(4.dp))
        SettingSwitchRow(
            title = "后台定时检查更新",
            subtitle = "联网时轻量拉取已绑定仓库的 Releases，发现可更新应用发送通知；受 Android 16 配额与 OriginOS 自启动/省电策略影响可能延后",
            checked = state.backgroundCheckEnabled,
            onCheckedChange = viewModel::setBackgroundCheckEnabled,
        )
        if (state.backgroundCheckEnabled) {
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(1, 3, 6, 12, 24).forEach { hours ->
                    ChoiceChip(
                        text = "每 ${hours} 小时",
                        selected = state.autoCheckHours == hours,
                        onClick = { viewModel.setAutoCheckHours(hours) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            SettingSwitchRow(
                title = "通知免打扰时段",
                subtitle = if (state.quietHoursEnabled) {
                    "当前时段：${state.quietStartHour}:00 – ${state.quietEndHour}:00；此时段后台检查仍会执行，但不发送更新通知"
                } else {
                    "开启后可设置夜间免打扰，期间只记录检查结果不弹通知"
                },
                checked = state.quietHoursEnabled,
                onCheckedChange = viewModel::setQuietHoursEnabled,
            )
            if (state.quietHoursEnabled) {
                Spacer(Modifier.height(4.dp))
                Text("开始时间", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(20, 21, 22, 23, 0, 1).forEach { hour ->
                        ChoiceChip(
                            text = "${hour}:00",
                            selected = state.quietStartHour == hour,
                            onClick = { viewModel.setQuietStartHour(hour) },
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text("结束时间", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(6, 7, 8, 9, 10).forEach { hour ->
                        ChoiceChip(
                            text = "${hour}:00",
                            selected = state.quietEndHour == hour,
                            onClick = { viewModel.setQuietEndHour(hour) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            val lastCheck = state.lastCheckAt
            Text(
                text = if (lastCheck > 0L) "上次检查时间：${formatEpochDate(lastCheck)}" else "上次检查时间：尚未检查",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            GlassButton("立即运行一次后台检查", viewModel::runBackgroundCheckNow, primary = false)
            Spacer(Modifier.height(4.dp))
            Text(
                "通知需要「通知权限」（首页权限引导或上方权限区块可开启）；已跳过的版本不会重复提醒。一次性立即检查结果可在「运行日志」查看（Worker 标签）。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RulesSection(
    state: SettingsUiState,
    onAddClick: () -> Unit,
    onDelete: (String) -> Unit,
) {
    GlassCard {
        SectionTitle("Asset 匹配规则", "决定每个 Release 的多个发布产物里哪一个被当作主 APK；自定义规则优先于默认打分，Obtainium 导入的规则也在这里管理")
        Spacer(Modifier.height(8.dp))
        if (state.rules.isEmpty()) {
            Text(
                "暂无规则：默认按 .apk 后缀 + 包名/仓库名相关度 + arm64/universal 关键词打分。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            state.rules.forEach { rule ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(rule.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            "仓库 ${rule.repoPattern} · 文件 ${rule.assetPattern.ifBlank { "(默认 .apk)" }}" +
                                if (rule.excludePattern.isNotBlank()) " · 排除 ${rule.excludePattern}" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    GlassTextButton("删除", { onDelete(rule.id) })
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        GlassButton("添加规则", onAddClick, primary = false)
    }
}

@Composable
private fun DataSection(
    state: SettingsUiState,
    onExport: () -> Unit,
    onImportClick: () -> Unit,
    onImportFromFile: () -> Unit,
    onObtainiumClick: () -> Unit,
    onExportRepos: () -> Unit,
    onImportReposClick: () -> Unit,
    onClearCaches: () -> Unit,
) {
    GlassCard {
        SectionTitle("数据与备份", "导入导出不含任何密钥")
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassButton(if (state.busy) "导出中…" else "导出 JSON 备份", onExport, enabled = !state.busy, primary = false)
            GlassButton("导入 JSON 备份", onImportClick, primary = false)
            GlassButton("从文件导入", onImportFromFile, primary = false)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassButton("导入 Obtainium 配置", onObtainiumClick, primary = false)
            GlassButton("清空缓存与下载历史", onClearCaches, primary = false)
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "仓库列表迁移（${state.trackedRepoCount} 个已关注）",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassButton("导出仓库列表", onExportRepos, enabled = !state.busy, primary = false)
            GlassButton("导入仓库列表", onImportReposClick, primary = false)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "仅包含关注/绑定仓库与是否包含预发布，用于换机迁移或分享；不包含 PAT、翻译服务 Key 等任何密钥。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SectionTitle(title: String, subtitle: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    Spacer(Modifier.height(2.dp))
    Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SettingSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            Text(valueText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ChoiceChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(50)
    val background = if (selected) accent else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
    val contentColor = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .clip(shape)
            .background(background)
            .border(1.dp, if (selected) accent else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = contentColor, maxLines = 1)
    }
}

@Composable
private fun ProbeResults(results: List<MirrorProbeResult>) {
    Text("最近一次测速结果", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(4.dp))
    MirrorKind.entries.forEach { kind ->
        val list = results
            .filter { it.kind == kind }
            .sortedWith(compareBy<MirrorProbeResult> { if (it.success) 0 else 1 }.thenBy { it.latencyMs ?: Long.MAX_VALUE })
        if (list.isNotEmpty()) {
            Text(kindLabel(kind), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            list.forEachIndexed { index, result ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
                    Text(
                        text = "${if (result.mirrorId == "official") "官方直连" else result.mirrorName} · " +
                            if (result.success) "${result.latencyMs ?: 0} ms" else "失败${result.error?.let { "（$it）" } ?: ""}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (result.success) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (index == 0 && result.success) {
                        GlassPill("最快", Color(0xFF16A34A))
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

private fun kindLabel(kind: MirrorKind): String = when (kind) {
    MirrorKind.API -> "API 端点"
    MirrorKind.WEB -> "网页 / 仓库主页"
    MirrorKind.ASSET -> "Release 资产"
}

@Composable
private fun StorageSection(
    state: SettingsUiState,
    onChooseDir: () -> Unit,
    onResetDir: () -> Unit,
    onToggleWifiOnly: (Boolean) -> Unit,
    onToggleAutoUpdate: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    GlassCard {
        SectionTitle("下载与存储", "自定义下载目录（通过系统目录选择器授权，文件同时保留在应用目录用于安装）")
        Spacer(Modifier.height(8.dp))
        val dirText = state.downloadDirUri?.let { uri ->
            val decoded = runCatching { Uri.decode(Uri.parse(uri).lastPathSegment ?: uri) }.getOrDefault(uri)
            "当前目录：自定义目录（$decoded）"
        } ?: "当前目录：默认（应用专属目录 Android/data/${context.packageName}/files/apk）"
        Text(dirText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassButton("选择自定义目录", onChooseDir)
            GlassButton("恢复默认目录", onResetDir, enabled = state.downloadDirUri != null, primary = false)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "下载完成后会把文件额外复制到你选择的目录（如 Download/GitHubUpdateManager）；下载进度与断点续传仍在应用私有目录进行，不受影响。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        SettingSwitchRow(
            title = "仅 Wi-Fi 下载",
            subtitle = "移动数据下点击下载会直接提示失败而不消耗流量；同时最多并发 2 个下载任务，进程被杀后未完成的任务会自动恢复续传",
            checked = state.wifiOnlyDownload,
            onCheckedChange = onToggleWifiOnly,
        )
        SettingSwitchRow(
            title = "充电 + Wi-Fi 自动更新",
            subtitle = "插电且连接未计费网络时，自动下载所有可更新应用并尝试 Shizuku 静默安装（不弹系统安装器，需已授权 Shizuku）",
            checked = state.autoUpdateEnabled,
            onCheckedChange = onToggleAutoUpdate,
        )
    }

}

@Composable
private fun PermissionsSection(
    notificationsGranted: Boolean,
    canInstallPackages: Boolean,
    canReadApps: Boolean,
    onRequestNotifications: () -> Unit,
    onOpenInstallSettings: () -> Unit,
    onOpenAppDetails: () -> Unit,
) {
    GlassCard {
        SectionTitle("权限", "通知、安装未知应用与读取已安装应用列表；首页会自动弹窗引导，也可随时在这里重新授权")
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("通知权限", style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (notificationsGranted) "已授权：可显示下载进度与完成通知" else "未授权：下载进度通知不可见",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (notificationsGranted) {
                GlassPill("已授权", Color(0xFF16A34A))
            } else {
                GlassButton("允许通知", onRequestNotifications, primary = false)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("安装未知应用", style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (canInstallPackages) "已授权：可调起系统安装器更新 APK" else "未授权：无法调起系统安装器",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (canInstallPackages) {
                GlassPill("已授权", Color(0xFF16A34A))
            } else {
                GlassButton("去授权", onOpenInstallSettings, primary = false)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("读取已安装应用列表", style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (canReadApps) {
                        "已授权：可扫描本机应用名称、版本与签名并绑定仓库"
                    } else {
                        "未授权：无法完整列出已安装应用（需在应用信息 / 权限中允许读取应用列表）"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (canReadApps) {
                GlassPill("已授权", Color(0xFF16A34A))
            } else {
                GlassButton("去授权", onOpenAppDetails, primary = false)
            }
        }
    }
}

@Composable
private fun CacheSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    onShowTranslations: () -> Unit,
    onShowFiles: () -> Unit,
) {
    val filesBytes = state.downloadFiles.sumOf { it.sizeBytes }
    GlassCard {
        SectionTitle("缓存管理", "查看与清理本地缓存；清理不影响已关注的仓库与应用绑定")
        Spacer(Modifier.height(8.dp))
        CacheRow(
            title = "Release 缓存",
            summary = "${state.releaseCacheCount} 个仓库 · ${formatBytes(state.releaseCacheBytes)}",
            onClear = viewModel::clearReleaseCache,
            clearEnabled = state.releaseCacheCount > 0,
        )
        CacheRow(
            title = "译文缓存",
            summary = "${state.translationCacheCount} 条 · 相同原文再次翻译无需联网",
            onView = onShowTranslations,
            viewEnabled = state.translationCacheCount > 0,
            onClear = viewModel::clearTranslationCache,
            clearEnabled = state.translationCacheCount > 0,
        )
        CacheRow(
            title = "下载文件",
            summary = "${state.downloadFiles.size} 个 · ${formatBytes(filesBytes)}（仅应用下载目录，不含自定义目录副本）",
            onView = onShowFiles,
            viewEnabled = state.downloadFiles.isNotEmpty(),
            onClear = viewModel::clearDownloadFiles,
            clearEnabled = state.downloadFiles.isNotEmpty(),
        )
        CacheRow(
            title = "下载历史",
            summary = "${state.downloadHistoryCount} 条",
            onClear = viewModel::clearDownloadHistory,
            clearEnabled = state.downloadHistoryCount > 0,
        )
        CacheRow(
            title = "签名指纹库",
            summary = "${state.signatureCount} 条 · 用于比对下载 APK 的签名一致性",
            onClear = viewModel::clearSignatures,
            clearEnabled = state.signatureCount > 0,
        )
        CacheRow(
            title = "已跳过版本",
            summary = "${state.skippedCount} 条 · 每个应用忽略的 Release tag（新版本仍会提醒）",
            onClear = viewModel::clearSkippedVersions,
            clearEnabled = state.skippedCount > 0,
        )
        CacheRow(
            title = "日志",
            summary = "${state.logs.size} 条内存日志 · 文件 ${formatBytes(state.logFileBytes)}",
            onClear = viewModel::clearLogs,
            clearEnabled = state.logs.isNotEmpty(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassButton("刷新统计", viewModel::refreshCacheStats, primary = false)
            GlassButton("一键清空缓存", viewModel::clearCaches, primary = false)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "一键清空会清理 Release 缓存、译文缓存、应用下载目录文件与下载历史；签名指纹库与日志单独管理。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CacheRow(
    title: String,
    summary: String,
    onView: (() -> Unit)? = null,
    viewEnabled: Boolean = true,
    onClear: (() -> Unit)? = null,
    clearEnabled: Boolean = true,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                summary,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onView != null) {
            GlassTextButton("查看", onView, enabled = viewEnabled)
        }
        if (onClear != null) {
            GlassTextButton("清空", onClear, enabled = clearEnabled)
        }
    }
}

@Composable
private fun LogsSection(state: SettingsUiState, viewModel: SettingsViewModel, onShowLogs: () -> Unit) {
    GlassCard {
        SectionTitle("运行日志", "记录网络、镜像测速、下载、安装校验、翻译与缓存清理等关键事件；不会记录 PAT / API Key 等任何密钥")
        Spacer(Modifier.height(8.dp))
        if (state.logs.isEmpty()) {
            Text("暂无日志", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            state.logs.takeLast(5).reversed().forEach { entry ->
                Text(
                    text = entry.formatLine(),
                    style = MaterialTheme.typography.labelSmall,
                    color = logColor(entry.level),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "共 ${state.logs.size} 条 · 日志文件 ${formatBytes(state.logFileBytes)}（512KB 轮转）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassButton("查看全部日志", onShowLogs, primary = false)
            GlassButton("刷新", viewModel::refreshCacheStats, primary = false)
        }
    }
}

private fun logColor(level: LogLevel): Color = when (level) {
    LogLevel.ERROR -> Color(0xFFDC2626)
    LogLevel.WARN -> Color(0xFFD97706)
    LogLevel.INFO -> Color(0xFF2563EB)
    LogLevel.DEBUG -> Color(0xFF6B7280)
}

private fun hasNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
}

@Composable
private fun VersionHistoryShortcut(count: Int, onOpen: () -> Unit) {
    GlassCard {
        SectionTitle("已装应用版本变更", "检查更新 / 后台检查发现本机应用版本发生变化时自动记录旧版本 → 新版本")
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (count > 0) "已记录 $count 条版本变更" else "暂无版本变更记录",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    "在应用被系统 / 其他商店升级或降级后，下次检查即可在历史中看到前后版本与来源仓库",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            GlassButton("查看历史", onOpen, primary = false)
        }
    }
}

@Composable
private fun ShizukuSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    shizukuState: ShizukuState,
    onRequestPermission: () -> Unit,
) {
    GlassCard {
        SectionTitle("Shizuku 静默安装（实验性）", "开启后安装 APK 先尝试通过 Shizuku 以 shell 身份执行 pm install，无需逐次点系统安装器；不可用或失败自动回退系统安装器")
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Shizuku 状态", style = MaterialTheme.typography.bodyMedium)
                Text(
                    when (shizukuState) {
                        ShizukuState.READY -> "已就绪：已获得 Shizuku 授权，可执行静默安装"
                        ShizukuState.PERMISSION_DENIED -> "服务可用但尚未授权：点击右侧按钮并在 Shizuku 弹窗中允许"
                        ShizukuState.UNAVAILABLE -> "未检测到 Shizuku：请先安装 Shizuku 应用并通过无线调试 / ADB 启动服务"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when (shizukuState) {
                ShizukuState.READY -> GlassPill("已授权", Color(0xFF16A34A))
                ShizukuState.PERMISSION_DENIED -> GlassButton("请求授权", onRequestPermission, primary = false)
                ShizukuState.UNAVAILABLE -> GlassPill("未安装", Color(0xFF6B7280))
            }
        }
        Spacer(Modifier.height(8.dp))
        SettingSwitchRow(
            title = "启用 Shizuku 静默安装",
            subtitle = "仅影响安装方式：签名 / 包名 / 版本校验逻辑保持不变；Shizuku 不可用时自动回退系统安装器",
            checked = state.shizukuEnabled,
            onCheckedChange = viewModel::setShizukuInstallEnabled,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "安装前仍会校验包名、签名指纹与 versionCode；静默安装允许同签名降级（pm install -r -d），回退安装仍遵守系统的降级限制。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AboutSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    onOpenSelfRepo: (String) -> Unit,
) {
    GlassCard {
        SectionTitle("关于与更新", "检查自身仓库 Release 并下载新版本；下载完成后校验签名再调起系统安装器")
        Spacer(Modifier.height(6.dp))
        Text(
            "GitHub 更新管理器 ${state.appVersionName.ifBlank { "未知版本" }}",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            "仓库：${SettingsViewModel.SELF_REPO_FULL_NAME}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton(
                text = if (state.selfUpdateChecking) "检查中…" else "检查应用自身更新",
                onClick = viewModel::checkSelfUpdate,
                enabled = !state.selfUpdateChecking,
                primary = false,
            )
            GlassButton(
                text = "打开版本详情",
                onClick = { onOpenSelfRepo(SettingsViewModel.SELF_REPO_FULL_NAME) },
                primary = false,
            )
        }
        val result = state.selfUpdateResult
        if (!result.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                result,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.selfUpdateHasNew) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val asset = state.selfUpdateAsset
        if (state.selfUpdateHasNew && asset != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                "安装包：${asset.name}（${formatBytes(asset.size)}）" +
                    if (asset.digest.isNullOrBlank()) " · 未提供 SHA-256" else " · 提供 SHA-256 校验",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            val download = state.selfDownload
            when {
                state.selfApkPath != null -> {
                    Text(
                        "已下载并通过签名校验：${state.selfApkVersion}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(6.dp))
                    GlassButton("安装新版本 ${state.selfApkVersion}", viewModel::installSelfUpdate)
                }
                download != null && (download.status == DownloadStatus.QUEUED || download.status == DownloadStatus.RUNNING || download.status == DownloadStatus.VERIFYING) -> {
                    if (download.totalBytes > 0 && download.status == DownloadStatus.RUNNING) {
                        LinearProgressIndicator(progress = { download.fraction }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when {
                                download.status == DownloadStatus.VERIFYING -> "正在校验 SHA-256…"
                                download.status == DownloadStatus.QUEUED -> "排队中…"
                                else -> buildString {
                                    append("下载中 ")
                                    if (download.totalBytes > 0) {
                                        append("${formatBytes(download.downloadedBytes)} / ${formatBytes(download.totalBytes)}")
                                    } else {
                                        append(formatBytes(download.downloadedBytes))
                                    }
                                    if (download.speedBytesPerSec > 0) append(" · ${formatBytes(download.speedBytesPerSec)}/s")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        GlassTextButton("取消", viewModel::cancelSelfDownload)
                    }
                }
                download != null && download.status == DownloadStatus.FAILED -> {
                    Text(
                        "下载失败：${download.error ?: "未知错误"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(6.dp))
                    GlassButton("重试下载", viewModel::downloadSelfUpdate)
                }
                download != null && download.status == DownloadStatus.COMPLETED -> {
                    Text(
                        "APK 校验未通过或正在解析，可重新下载后重试。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(6.dp))
                    GlassButton("重新下载", viewModel::downloadSelfUpdate)
                }
                else -> GlassButton("下载新版本 APK", viewModel::downloadSelfUpdate)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "自身更新流程：对比版本 → 下载 APK（镜像路由 + GitHub SHA-256 摘要校验 + 多镜像并发测速）→ 解析 APK 校验包名与本机签名 → 你确认后调起系统安装器（不会静默安装）。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 是否具备读取已安装应用列表的能力（Android 11+ 依赖清单中的 QUERY_ALL_PACKAGES）。 */
@Suppress("QueryAllPackagesPermission")
private fun canReadInstalledApps(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
    return context.checkSelfPermission(Manifest.permission.QUERY_ALL_PACKAGES) == PackageManager.PERMISSION_GRANTED
}
