package com.github.updatemanager.feature.repo

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.updatemanager.core.model.RepoSummary
import com.github.updatemanager.ui.theme.GlassButton
import com.github.updatemanager.ui.theme.GlassCard
import com.github.updatemanager.ui.theme.GlassPill
import com.github.updatemanager.ui.theme.GlassTextField
import com.github.updatemanager.ui.theme.GlassTextButton
import com.github.updatemanager.ui.theme.GlassTopBar
import com.github.updatemanager.ui.theme.formatIsoDate

@Composable
fun DiscoverRoute(
    viewModel: DiscoverViewModel,
    onBack: () -> Unit,
    onOpenRepo: (String) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).windowInsetsPadding(WindowInsets.safeDrawing)) {
            GlassTopBar(
                title = "发现仓库",
                subtitle = if (state.queryInput.isBlank()) {
                    "${state.mode.label} · ${state.category.label}"
                } else {
                    "搜索：${state.queryInput.trim()}" + if (state.category != DiscoverCategory.ALL) " · ${state.category.label}" else ""
                },
                onBack = onBack,
                actions = {
                    GlassTextButton("刷新", viewModel::retry, enabled = !state.loading)
                },
            )
            Column(modifier = Modifier.padding(horizontal = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassTextField(
                        value = state.queryInput,
                        onValueChange = viewModel::setQueryInput,
                        placeholder = "搜索仓库，如 android / fdroid / v2ray",
                        modifier = Modifier.weight(1f),
                    )
                    GlassButton("搜索", viewModel::search, enabled = !state.loading)
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DiscoverMode.entries.forEach { mode ->
                        val selected = state.mode == mode && state.queryInput.isBlank()
                        GlassButton(
                            text = mode.label,
                            onClick = { viewModel.selectMode(mode) },
                            primary = selected,
                        )
                    }
                    if (state.queryInput.isNotBlank()) {
                        GlassTextButton("清除搜索", viewModel::clearSearch)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DiscoverCategory.entries.forEach { category ->
                        GlassButton(
                            text = category.label,
                            onClick = { viewModel.selectCategory(category) },
                            primary = state.category == category,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (state.loading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            val error = state.error
            if (error != null && state.results.isEmpty()) {
                GlassCard(modifier = Modifier.padding(12.dp)) {
                    Text("加载失败", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(4.dp))
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    GlassButton("重试", viewModel::retry, primary = false)
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(state.results, key = { it.id.takeIf { id -> id != 0L } ?: it.fullName.hashCode().toLong() }) { repo ->
                    DiscoverRepoCard(repo = repo, onClick = { onOpenRepo(repo.fullName) })
                }
                if (!state.loading && state.results.isEmpty() && error.isNullOrBlank()) {
                    item(key = "empty") {
                        GlassCard {
                            Text("没有找到匹配的仓库", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "换个关键词或切换上方榜单试试；GitHub 搜索对匿名用户有较严格的频率限制，失败时可稍后重试或配置 PAT。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (state.results.isNotEmpty()) {
                    item(key = "footer") {
                        Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (state.loadingMore) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            } else if (state.hasMore) {
                                GlassButton("加载更多", viewModel::loadMore, primary = false)
                            } else {
                                Text(
                                    "已加载全部 ${state.results.size} 个结果",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (!error.isNullOrBlank() && state.results.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(error, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverRepoCard(repo: RepoSummary, onClick: () -> Unit) {
    GlassCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    repo.fullName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val description = repo.description
                if (!description.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text("★ ${repo.stargazersCount}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                Text("Fork ${repo.forksCount}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val topics = repo.topics.take(4)
        if (topics.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                topics.forEach { topic -> GlassPill(topic, MaterialTheme.colorScheme.primary) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            buildList {
                repo.language?.takeIf { it.isNotBlank() }?.let { add(it) }
                repo.updatedAt?.takeIf { it.isNotBlank() }?.let { add("更新 ${formatIsoDate(it)}") }
                if (repo.archived) add("已归档")
                if (repo.fork) add("Fork")
            }.joinToString(" · ").ifBlank { "点击查看仓库详情与 Releases" },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
