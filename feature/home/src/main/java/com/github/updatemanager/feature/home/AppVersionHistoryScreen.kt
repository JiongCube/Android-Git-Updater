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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import com.github.updatemanager.core.storage.AppVersionChange
import com.github.updatemanager.ui.theme.GlassCard
import com.github.updatemanager.ui.theme.GlassPill
import com.github.updatemanager.ui.theme.GlassTextButton
import com.github.updatemanager.ui.theme.GlassTopBar
import com.github.updatemanager.ui.theme.formatEpochDate

@Composable
fun AppVersionHistoryRoute(
    viewModel: AppVersionHistoryViewModel,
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
                title = "应用版本变更历史",
                subtitle = "${state.changes.size} 条记录 · 检查更新时发现的本机应用版本变化",
                onBack = onBack,
                actions = {
                    if (state.changes.isNotEmpty()) {
                        GlassTextButton("清空", viewModel::clearAll)
                    }
                },
            )
            if (state.changes.isEmpty()) {
                GlassCard(modifier = Modifier.padding(12.dp)) {
                    Text("暂无版本变更记录", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "当你通过系统安装器、其他应用商店或本应用升级/降级已绑定的应用后，下次检查更新（或后台定时检查）会发现版本变化并记录在这里，显示旧版本 → 新版本。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(state.changes, key = { it.id }) { change ->
                    ChangeCard(change)
                }
            }
        }
    }
}

@Composable
private fun ChangeCard(change: AppVersionChange) {
    val upgraded = change.newVersionCode > change.previousVersionCode ||
        (change.newVersionCode == change.previousVersionCode && change.newVersionName != change.previousVersionName)
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    change.appLabel.ifBlank { change.packageName },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    change.packageName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(6.dp))
            if (upgraded) {
                GlassPill("升级", Color(0xFF16A34A))
            } else {
                GlassPill("降级 / 变更", Color(0xFFD97706))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "${change.previousVersionName.ifBlank { "未知" }}（${change.previousVersionCode}） → ${change.newVersionName.ifBlank { "未知" }}（${change.newVersionCode}）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            buildString {
                append(formatEpochDate(change.changedAt))
                append(" · ")
                append(if (change.source == "background") "后台检查" else "检查更新")
                if (change.repoFullName.isNotBlank()) append(" · ${change.repoFullName}")
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
