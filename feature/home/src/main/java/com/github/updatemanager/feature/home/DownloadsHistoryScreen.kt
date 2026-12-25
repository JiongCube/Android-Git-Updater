package com.github.updatemanager.feature.home

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.updatemanager.ui.theme.GlassCard
import com.github.updatemanager.ui.theme.GlassPill
import com.github.updatemanager.ui.theme.GlassTextButton
import com.github.updatemanager.ui.theme.GlassTopBar
import com.github.updatemanager.ui.theme.formatBytes
import com.github.updatemanager.ui.theme.formatEpochDate

@Composable
fun DownloadsHistoryRoute(
    viewModel: DownloadsHistoryViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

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
                title = "下载历史与回滚",
                subtitle = "${state.items.size} 条记录 · 可重新校验并安装旧版本",
                onBack = onBack,
                actions = {
                    GlassTextButton("刷新", viewModel::load)
                    if (state.items.isNotEmpty()) {
                        GlassTextButton("清空", viewModel::clearHistory)
                    }
                },
            )
            if (state.loading) {
                Text(
                    "正在读取下载历史…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            if (!state.loading && state.items.isEmpty()) {
                GlassCard(modifier = Modifier.padding(12.dp)) {
                    Text("暂无下载历史", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "成功下载的 APK / 附件会记录在这里；保留的旧版 APK 可用于校验签名后降级回滚。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.items, key = { it.record.id }) { item ->
                    HistoryCard(
                        item = item,
                        onInstall = { viewModel.prepareInstall(item) },
                        onDelete = { viewModel.deleteRecord(item) },
                    )
                }
            }
        }
    }

    val prompt = state.prompt
    if (prompt != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissPrompt,
            title = {
                Text(
                    when {
                        prompt.blocked -> "无法安装"
                        prompt.needsUninstall -> "降级回滚：需先卸载"
                        else -> "校验完成，可安装"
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
                    prompt.blocked -> TextButton(onClick = viewModel::dismissPrompt) { Text("知道了") }
                    prompt.needsUninstall -> TextButton(onClick = viewModel::confirmPrompt) { Text("卸载现有版本") }
                    else -> TextButton(onClick = viewModel::confirmPrompt) { Text("安装") }
                }
            },
            dismissButton = {
                if (!prompt.blocked) {
                    TextButton(onClick = viewModel::dismissPrompt) { Text("取消") }
                }
            },
        )
    }
}

@Composable
private fun HistoryCard(
    item: HistoryItem,
    onInstall: () -> Unit,
    onDelete: () -> Unit,
) {
    val record = item.record
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    record.assetName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    record.repoFullName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (item.exists) {
                GlassPill("文件存在", Color(0xFF16A34A))
            } else {
                GlassPill("文件已清理", Color(0xFFDC2626))
            }
        }
        Spacer(Modifier.height(6.dp))
        val versionLine = buildString {
            if (record.versionName.isNotBlank() || record.versionCode > 0) {
                append("版本 ${record.versionName.ifBlank { "未知" }}（versionCode ${record.versionCode}）")
                append(" · ")
            }
            append(formatBytes(record.sizeBytes))
            append(" · ")
            append(formatEpochDate(record.completedAt))
        }
        Text(versionLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (record.versionCode > 0 && item.installedVersionCode > 0) {
            val relation = when {
                record.versionCode > item.installedVersionCode -> "高于本机（${item.installedVersionName} / ${item.installedVersionCode}）"
                record.versionCode == item.installedVersionCode -> "与本机相同（${item.installedVersionName}）"
                else -> "低于本机（${item.installedVersionName} / ${item.installedVersionCode}）→ 降级回滚"
            }
            Spacer(Modifier.height(2.dp))
            Text(
                relation,
                style = MaterialTheme.typography.labelSmall,
                color = if (record.versionCode < item.installedVersionCode) Color(0xFFD97706) else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            record.filePath,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassTextButton(
                text = if (item.exists) "校验并安装" else "文件不存在",
                onClick = onInstall,
                enabled = item.exists,
            )
            GlassTextButton("删除记录", onDelete)
            if (item.exists && record.versionCode > 0 && record.versionCode < item.installedVersionCode) {
                GlassPill("可回滚", Color(0xFF7C3AED))
            }
        }
    }
}
