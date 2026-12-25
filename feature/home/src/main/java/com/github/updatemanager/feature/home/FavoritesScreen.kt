@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.github.updatemanager.feature.home

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.updatemanager.core.storage.db.FavoriteRepoEntity
import com.github.updatemanager.ui.theme.GlassCard
import com.github.updatemanager.ui.theme.GlassPill
import com.github.updatemanager.ui.theme.GlassTextField
import com.github.updatemanager.ui.theme.GlassTextButton
import com.github.updatemanager.ui.theme.GlassTopBar
import com.github.updatemanager.ui.theme.formatEpochDate

@Composable
fun FavoritesRoute(
    viewModel: FavoritesViewModel,
    onBack: () -> Unit,
    onOpenRepo: (String) -> Unit,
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

    val grouped = state.favorites.groupBy { it.groupLabel.ifBlank { "未分组" } }
        .toSortedMap(compareBy<String> { if (it == "未分组") 1 else 0 }.thenBy { it })

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).windowInsetsPadding(WindowInsets.safeDrawing)) {
            GlassTopBar(
                title = "我的收藏",
                subtitle = "${state.favorites.size} 个仓库 · ${grouped.size} 个分组",
                onBack = onBack,
            )
            if (state.favorites.isEmpty()) {
                GlassCard(modifier = Modifier.padding(12.dp)) {
                    Text("还没有收藏仓库", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "在仓库浏览页点击右上角「收藏」，可在这里添加备注与分组标签，便于分类整理与快速打开。",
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
                grouped.forEach { (group, favorites) ->
                    item(key = "group-$group") {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)) {
                            Text(
                                group,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "${favorites.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    items(favorites, key = { it.repoFullName }) { favorite ->
                        FavoriteCard(
                            favorite = favorite,
                            onOpen = { onOpenRepo(favorite.repoFullName) },
                            onEdit = { viewModel.startEdit(favorite) },
                            onRemove = { viewModel.remove(favorite.repoFullName) },
                        )
                    }
                }
            }
        }
    }

    val editing = state.editing
    if (editing != null) {
        FavoriteEditDialog(
            favorite = editing,
            onSave = { note, group -> viewModel.saveMeta(editing.repoFullName, note, group) },
            onDismiss = viewModel::dismissEdit,
        )
    }
}

@Composable
private fun FavoriteCard(
    favorite: FavoriteRepoEntity,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    favorite.repoFullName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "收藏于 ${formatEpochDate(favorite.createdAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(6.dp))
            if (favorite.groupLabel.isNotBlank()) {
                GlassPill(favorite.groupLabel, Color(0xFF7C3AED))
            }
        }
        if (favorite.note.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                favorite.note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassTextButton("打开仓库", onOpen)
            GlassTextButton("备注 / 分组", onEdit)
            GlassTextButton("移除", onRemove)
        }
    }
}

@Composable
private fun FavoriteEditDialog(
    favorite: FavoriteRepoEntity,
    onSave: (note: String, group: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var note by remember(favorite.repoFullName) { mutableStateOf(favorite.note) }
    var group by remember(favorite.repoFullName) { mutableStateOf(favorite.groupLabel) }
    val suggestions = listOf("常用", "待更新", "工具", "游戏", "归档")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑收藏：${favorite.repoFullName}") },
        text = {
            Column {
                Text("备注", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                GlassTextField(note, { note = it }, "例如：主力下载源 / 关注 2.0 版本", Modifier.fillMaxWidth(), singleLine = false)
                Spacer(Modifier.height(8.dp))
                Text("分组标签", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                GlassTextField(group, { group = it }, "如：常用（留空为未分组）", Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    suggestions.forEach { option ->
                        GlassTextButton(option, { group = option })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(note, group) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
