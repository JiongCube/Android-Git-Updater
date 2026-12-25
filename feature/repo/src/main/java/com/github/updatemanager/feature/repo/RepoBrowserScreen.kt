package com.github.updatemanager.feature.repo

import android.widget.Toast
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
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.updatemanager.core.model.ContributorInfo
import com.github.updatemanager.core.model.ForkInfo
import com.github.updatemanager.core.model.IssueInfo
import com.github.updatemanager.core.model.ReleaseInfo
import com.github.updatemanager.core.model.RepoSummary
import com.github.updatemanager.ui.theme.GlassButton
import com.github.updatemanager.ui.theme.GlassCard
import com.github.updatemanager.ui.theme.GlassPill
import com.github.updatemanager.ui.theme.GlassTextField
import com.github.updatemanager.ui.theme.GlassTextButton
import com.github.updatemanager.ui.theme.GlassTopBar
import com.github.updatemanager.ui.theme.MarkdownText
import com.github.updatemanager.ui.theme.formatIsoDate

@Composable
fun RepoBrowserRoute(
    viewModel: RepoBrowserViewModel,
    onBack: () -> Unit,
    onOpenReleaseDetail: (String) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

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
                title = state.repo?.fullName ?: state.repoFullName,
                subtitle = "GitHub 仓库浏览",
                onBack = onBack,
                actions = {
                    GlassTextButton(if (state.isFavorite) "已收藏" else "收藏", viewModel::toggleFavorite)
                    GlassTextButton("刷新", viewModel::refresh)
                },
            )
            ScrollableTabRow(
                selectedTabIndex = state.tab.ordinal,
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.primary,
                edgePadding = 8.dp,
            ) {
                RepoTab.entries.forEach { tab ->
                    Tab(
                        selected = state.tab == tab,
                        onClick = { viewModel.selectTab(tab) },
                        text = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        selectedContentColor = MaterialTheme.colorScheme.primary,
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state.loadingTab != null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            when (state.tab) {
                RepoTab.OVERVIEW -> OverviewTab(state, viewModel, uriHandler::openUri)
                RepoTab.README -> ReadmeTab(state, viewModel, uriHandler::openUri)
                RepoTab.RELEASES -> ReleasesTab(state, viewModel, onOpenReleaseDetail)
                RepoTab.FORKS -> ForksTab(state, viewModel, uriHandler::openUri)
                RepoTab.CONTRIBUTORS -> ContributorsTab(state, viewModel, uriHandler::openUri)
                RepoTab.ISSUES -> IssuesTab(state, viewModel, uriHandler::openUri)
            }
        }
    }
}

@Composable
private fun OverviewTab(state: RepoBrowserUiState, viewModel: RepoBrowserViewModel, openUrl: (String) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val repo = state.repo
        if (repo == null) {
            item {
                if (!state.error.isNullOrBlank()) {
                    ErrorCard(state.error, viewModel::retryCurrentTab)
                } else {
                    HintCard("正在加载仓库概览…")
                }
            }
        } else {
            item(key = "overview") {
                OverviewCard(repo = repo, onOpenUrl = { openUrl(repo.htmlUrl.ifBlank { state.ref?.htmlUrl.orEmpty() }) }, onShowReleases = { viewModel.selectTab(RepoTab.RELEASES) })
            }
        }
    }
}

@Composable
private fun OverviewCard(repo: RepoSummary, onOpenUrl: () -> Unit, onShowReleases: () -> Unit) {
    GlassCard {
        Text(repo.fullName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        val repoDescription = repo.description
        if (!repoDescription.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(repoDescription, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (repo.topics.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                repo.topics.take(12).forEach { topic ->
                    GlassPill(topic, MaterialTheme.colorScheme.primary)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Metric("Stars", repo.stargazersCount)
            Metric("Forks", repo.forksCount)
            Metric("Issues", repo.openIssuesCount)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = buildList {
                repo.language?.takeIf { it.isNotBlank() }?.let { add("语言：$it") }
                add("默认分支：${repo.defaultBranch}")
                repo.updatedAt?.let { add("最近更新：${formatIsoDate(it)}") }
            }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (repo.archived || repo.fork) {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (repo.archived) GlassPill("已归档", Color(0xFFD97706))
                if (repo.fork) GlassPill("Fork 仓库", Color(0xFF7C3AED))
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton("打开仓库主页", onOpenUrl)
            GlassButton("查看 Releases", onShowReleases, primary = false)
        }
    }
}

@Composable
private fun Metric(label: String, value: Int) {
    Column {
        Text(value.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ReadmeTab(state: RepoBrowserUiState, viewModel: RepoBrowserViewModel, openUrl: (String) -> Unit) {
    val readme = state.readme
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (readme == null) {
            item {
                if (!state.error.isNullOrBlank() && state.loadingTab == null) {
                    ErrorCard(state.error, viewModel::retryCurrentTab)
                } else {
                    HintCard("正在加载 README…")
                }
            }
        } else {
            item(key = "readme-hint") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPill("Markwon 渲染", MaterialTheme.colorScheme.primary)
                    Text("支持标题 / 列表 / 链接 / 代码块 / 表格 / 任务列表", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item(key = "readme") {
                GlassCard {
                    MarkdownText(
                        markdown = readme.markdown.trim(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            item(key = "readme-open") {
                GlassButton("在浏览器中打开 README 页面", { openUrl(readme.htmlUrl) }, primary = false)
            }
        }
    }
}

@Composable
private fun ReleasesTab(state: RepoBrowserUiState, viewModel: RepoBrowserViewModel, onOpenReleaseDetail: (String) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.releases.isEmpty()) {
            item {
                if (!state.error.isNullOrBlank() && state.loadingTab == null) {
                    ErrorCard(state.error, viewModel::retryCurrentTab)
                } else if (state.tab in state.loadedTabs) {
                    HintCard("该仓库暂无 Release")
                } else {
                    HintCard("正在加载 Releases…")
                }
            }
        } else {
            item(key = "releases-action") {
                GlassButton("查看版本时间线并下载", { onOpenReleaseDetail(state.repoFullName) })
            }
            items(state.releases, key = { it.id }) { release ->
                ReleaseRow(release = release, onClick = { onOpenReleaseDetail(state.repoFullName) })
            }
        }
    }
}

@Composable
private fun ReleaseRow(release: ReleaseInfo, onClick: () -> Unit) {
    GlassCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    release.displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${release.tagName} · ${formatIsoDate(release.publishedAt ?: release.createdAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (release.prerelease) GlassPill("预发布", Color(0xFFD97706)) else GlassPill("稳定版", Color(0xFF16A34A))
        }
        if (release.body.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                release.body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "附件 ${release.assets.size} 个 · 点击查看版本详情",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun ForksTab(state: RepoBrowserUiState, viewModel: RepoBrowserViewModel, openUrl: (String) -> Unit) {
    val query = state.forkQuery.trim()
    val forks = state.forks
        .filter { fork ->
            query.isBlank() || fork.fullName.contains(query, ignoreCase = true) ||
                fork.description?.contains(query, ignoreCase = true) == true
        }
        .let { list ->
            when (state.forkSort) {
                "stars" -> list.sortedByDescending { it.stargazersCount }
                "name" -> list.sortedBy { it.fullName.lowercase() }
                else -> list.sortedByDescending { it.updatedAt ?: "" }
            }
        }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.forks.isNotEmpty()) {
            item(key = "fork-controls") {
                GlassCard {
                    GlassTextField(
                        value = state.forkQuery,
                        onValueChange = viewModel::setForkQuery,
                        placeholder = "筛选 Fork：仓库名 / 描述",
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        listOf("newest" to "最新更新", "stars" to "星标最多", "name" to "名称排序").forEach { (key, label) ->
                            GlassButton(
                                text = label,
                                onClick = { viewModel.setForkSort(key) },
                                primary = state.forkSort == key,
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "共 ${state.forks.size} 个 Fork · 当前显示 ${forks.size} 个",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        when {
            state.forks.isEmpty() -> item {
                if (!state.error.isNullOrBlank() && state.loadingTab == null) {
                    ErrorCard(state.error, viewModel::retryCurrentTab)
                } else if (state.tab in state.loadedTabs) {
                    HintCard("该仓库暂无 Forks")
                } else {
                    HintCard("正在加载 Forks…")
                }
            }
            forks.isEmpty() -> item(key = "fork-no-match") {
                HintCard("没有匹配「$query」的 Fork")
            }
            else -> {
                items(forks, key = { it.id }) { fork ->
                    ForkRow(fork, onOpen = { openUrl(fork.htmlUrl) })
                }
                if (state.hasMoreForks) {
                    item(key = "more-forks") {
                        if (state.loadingMore) {
                            HintCard("正在加载更多…")
                        } else {
                            GlassButton("加载更多 Forks", viewModel::loadMoreForks, primary = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ForkRow(fork: ForkInfo, onOpen: () -> Unit) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(fork.fullName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val forkDescription = fork.description
                if (!forkDescription.isNullOrBlank()) {
                    Text(forkDescription, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    "★ ${fork.stargazersCount} · Fork ${fork.forksCount} · 更新于 ${formatIsoDate(fork.updatedAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            GlassTextButton("打开", onOpen)
        }
    }
}

@Composable
private fun ContributorsTab(state: RepoBrowserUiState, viewModel: RepoBrowserViewModel, openUrl: (String) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.contributors.isEmpty()) {
            item {
                if (!state.error.isNullOrBlank() && state.loadingTab == null) {
                    ErrorCard(state.error, viewModel::retryCurrentTab)
                } else if (state.tab in state.loadedTabs) {
                    HintCard("暂无贡献者数据")
                } else {
                    HintCard("正在加载贡献者…")
                }
            }
        } else {
            items(state.contributors.withIndex().toList(), key = { it.index }) { indexed ->
                ContributorRow(indexed.index + 1, indexed.value, onOpen = { openUrl(indexed.value.htmlUrl) })
            }
        }
    }
}

@Composable
private fun ContributorRow(rank: Int, contributor: ContributorInfo, onOpen: () -> Unit) {
    GlassCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("#$rank", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(contributor.login, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${contributor.contributions} 次提交", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            GlassTextButton("主页", onOpen)
        }
    }
}

@Composable
private fun IssuesTab(state: RepoBrowserUiState, viewModel: RepoBrowserViewModel, openUrl: (String) -> Unit) {
    val query = state.issueQuery.trim()
    val issues = state.issues.filter { issue ->
        val typeOk = when (state.issueTypeFilter) {
            "pr" -> issue.isPullRequest
            "issue" -> !issue.isPullRequest
            else -> true
        }
        val queryOk = query.isBlank() ||
            issue.title.contains(query, ignoreCase = true) ||
            "#${issue.number}".contains(query) ||
            issue.user.login.contains(query, ignoreCase = true)
        typeOk && queryOk
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "issue-controls") {
            GlassCard {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf("all" to "全部状态", "open" to "Open", "closed" to "已关闭").forEach { (value, label) ->
                        GlassButton(
                            text = label,
                            onClick = { viewModel.selectIssueState(value) },
                            primary = state.issueStateFilter == value,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf("all" to "全部类型", "issue" to "仅 Issue", "pr" to "仅 PR").forEach { (value, label) ->
                        GlassButton(
                            text = label,
                            onClick = { viewModel.setIssueTypeFilter(value) },
                            primary = state.issueTypeFilter == value,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                GlassTextField(
                    value = state.issueQuery,
                    onValueChange = viewModel::setIssueQuery,
                    placeholder = "筛选标题 / 编号 / 作者",
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "已加载 ${state.issues.size} 条 · 当前显示 ${issues.size} 条" +
                        if (state.issueStateFilter != "all") "（服务端筛选：${state.issueStateFilter}）" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        when {
            state.issues.isEmpty() -> item {
                if (!state.error.isNullOrBlank() && state.loadingTab == null) {
                    ErrorCard(state.error, viewModel::retryCurrentTab)
                } else if (state.tab in state.loadedTabs && state.loadingTab == null) {
                    HintCard("暂无 Issues / PR")
                } else {
                    HintCard("正在加载 Issues 与 Pull Requests…")
                }
            }
            issues.isEmpty() -> item(key = "issue-no-match") {
                HintCard("没有匹配当前筛选条件的 Issue / PR")
            }
            else -> {
                items(issues, key = { it.id }) { issue ->
                    IssueRow(issue, onOpen = { openUrl(issue.htmlUrl) })
                }
                if (state.hasMoreIssues) {
                    item(key = "more-issues") {
                        if (state.loadingMore) {
                            HintCard("正在加载更多…")
                        } else {
                            GlassButton("加载更多 Issues", viewModel::loadMoreIssues, primary = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IssueRow(issue: IssueInfo, onOpen: () -> Unit) {
    GlassCard(onClick = onOpen) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "#${issue.number} ${issue.title}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (issue.state == "open") GlassPill("Open", Color(0xFF16A34A)) else GlassPill("Closed", Color(0xFF7C3AED))
                    if (issue.isPullRequest) GlassPill("PR", Color(0xFF2563EB))
                    Text(
                        text = buildString {
                            issue.user.login.takeIf { it.isNotBlank() }?.let { append("@$it") }
                            if (issue.comments > 0) append(" · ${issue.comments} 条评论")
                            issue.createdAt?.let { append(" · ${formatIsoDate(it)}") }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ErrorCard(message: String, onRetry: () -> Unit) {
    GlassCard {
        Text("加载失败", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(4.dp))
        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        GlassButton("重试", onRetry)
    }
}

@Composable
private fun HintCard(message: String) {
    GlassCard {
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
