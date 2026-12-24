package com.github.updatemanager.feature.settings

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.updatemanager.core.model.MirrorHealth
import com.github.updatemanager.core.model.MirrorKind
import com.github.updatemanager.core.model.MirrorProbeResult
import com.github.updatemanager.core.model.ThemeConfig
import com.github.updatemanager.core.model.TranslateEngine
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

@Composable
fun SettingsRoute(viewModel: SettingsViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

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

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            GlassTopBar(title = "设置", subtitle = "主题 · 认证 · 镜像 · 翻译 · 数据", onBack = onBack)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "theme") { ThemeSection(state, viewModel) }
                item(key = "auth") { AuthSection(state, viewModel) }
                item(key = "mirror") { MirrorSection(state, viewModel) }
                item(key = "translate") { TranslateSection(state, viewModel) }
                item(key = "strategy") { StrategySection(state, viewModel) }
                item(key = "storage") {
                    StorageSection(
                        state = state,
                        onChooseDir = { dirPicker.launch(null) },
                        onResetDir = { viewModel.setDownloadDir(null) },
                    )
                }
                item(key = "data") {
                    DataSection(
                        state = state,
                        onExport = viewModel::exportBackup,
                        onImportClick = { showImportBackup = true; backupInput = "" },
                        onObtainiumClick = { showImportObtainium = true; obtainiumInput = "" },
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
            dismissButton = { TextButton(onClick = viewModel::dismissExport) { Text("关闭") } },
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
}

@Composable
private fun ThemeSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    val theme = state.theme
    GlassCard {
        SectionTitle("主题与液态玻璃", "实时生效 · 高自定义 ThemeConfig")
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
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
        val tier = GlassTierResolver.resolve(theme)
        val tierText = when (tier) {
            ResolvedGlassTier.FULL -> "Full（实时模糊 + AGSL 折射）"
            ResolvedGlassTier.REDUCED -> "Reduced（平台模糊 + 轻高光）"
            ResolvedGlassTier.SCRIM -> "Scrim（半透明纯色 + 高光边框）"
        }
        Text(
            "当前玻璃档位：$tierText · 已接入 Haze 1.6.10 实时背景模糊（API 31+），低版本/省电模式自动回退半透明底板",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        SliderRow("模糊半径", "${theme.blurRadius.toInt()} dp", theme.blurRadius, 0f..40f) { value ->
            viewModel.updateTheme { it.copy(blurRadius = value) }
        }
        SliderRow("玻璃不透明度", "${(theme.opacity * 100).toInt()}%", theme.opacity, 0.35f..0.98f) { value ->
            viewModel.updateTheme { it.copy(opacity = value) }
        }
        SliderRow("圆角半径", "${theme.cornerRadius.toInt()} dp", theme.cornerRadius, 6f..34f) { value ->
            viewModel.updateTheme { it.copy(cornerRadius = value) }
        }
        SliderRow("高光强度", "${(theme.highlightStrength * 100).toInt()}%", theme.highlightStrength, 0f..1f) { value ->
            viewModel.updateTheme { it.copy(highlightStrength = value) }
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
    GlassCard {
        SectionTitle("GitHub 认证", "匿名 60 次/小时 · PAT 5000 次/小时")
        Spacer(Modifier.height(4.dp))
        Text(
            text = "当前状态：${if (state.hasPat) "已配置 PAT（${state.patHint}）" else "匿名访问（${state.patHint}）"}",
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
        Spacer(Modifier.height(6.dp))
        Text(
            "Token 通过 Android Keystore 加密保存，不写入日志、JSON 备份与系统备份。OAuth Device Flow 仅保留 AuthProvider 接口，当前版本不实现。",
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

    GlassCard {
        SectionTitle("多镜像管理", "API / 网页 / Release 资产三类独立配置，官方优先 + 失败自动切换")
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
        val mirrors = state.mirrorSettings.mirrors.filter { it.kind == kind }
        if (mirrors.isEmpty()) {
            Text("该类型暂无镜像，下载失败时仅尝试官方地址。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            mirrors.forEach { mirror ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(mirror.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        SectionTitle("多途径翻译", "Azure + Google Cloud + 自定义端点 + 离线引擎（P2 接入）")
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                TranslateEngine.AUTO to "自动降级",
                TranslateEngine.AZURE to "Azure",
                TranslateEngine.GOOGLE to "Google",
                TranslateEngine.LIBRE to "自定义端点",
                TranslateEngine.OFFLINE_OPUS to "离线 Opus-MT",
                TranslateEngine.ML_KIT to "ML Kit",
            ).forEach { (engine, label) ->
                ChoiceChip(text = label, selected = config.preferred == engine, onClick = {
                    viewModel.updateTranslator { it.copy(preferred = engine) }
                })
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "降级顺序：Azure → Google Cloud Translation → 自定义端点 → 离线 Opus-MT → ML Kit（未配置或无 Key 的引擎自动跳过）。译文按 release + 语言 + 引擎缓存到本地。",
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
    }
}

@Composable
private fun StrategySection(state: SettingsUiState, viewModel: SettingsViewModel) {
    GlassCard {
        SectionTitle("检查与通知", "后续接入 WorkManager / 桌面小组件（P2–P3）")
        Spacer(Modifier.height(8.dp))
        SettingSwitchRow(
            title = "新绑定应用默认包含预发布版本",
            subtitle = "仅影响之后新增的绑定，已有绑定可在各自卡片上单独开关",
            checked = state.includePrereleaseDefault,
            onCheckedChange = viewModel::setIncludePrereleaseDefault,
        )
    }
}

@Composable
private fun DataSection(
    state: SettingsUiState,
    onExport: () -> Unit,
    onImportClick: () -> Unit,
    onObtainiumClick: () -> Unit,
    onClearCaches: () -> Unit,
) {
    GlassCard {
        SectionTitle("数据与备份", "导入导出不含任何密钥")
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassButton(if (state.busy) "导出中…" else "导出 JSON 备份", onExport, enabled = !state.busy, primary = false)
            GlassButton("导入 JSON 备份", onImportClick, primary = false)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassButton("导入 Obtainium 配置", onObtainiumClick, primary = false)
            GlassButton("清空缓存与下载历史", onClearCaches, primary = false)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "包含：关注仓库、应用绑定、收藏、Asset 匹配规则、下载记录、主题/镜像/翻译配置。不包含：PAT、Azure Key、自定义端点 Key。",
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
    }
}
