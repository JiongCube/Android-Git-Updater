package com.github.updatemanager

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.github.updatemanager.core.model.ThemeConfig
import com.github.updatemanager.feature.detail.VersionDetailRoute
import com.github.updatemanager.feature.detail.VersionDetailViewModel
import com.github.updatemanager.feature.home.AppVersionHistoryRoute
import com.github.updatemanager.feature.home.AppVersionHistoryViewModel
import com.github.updatemanager.feature.home.DownloadsHistoryRoute
import com.github.updatemanager.feature.home.DownloadsHistoryViewModel
import com.github.updatemanager.feature.home.FavoritesRoute
import com.github.updatemanager.feature.home.FavoritesViewModel
import com.github.updatemanager.feature.home.HomeRoute
import com.github.updatemanager.feature.home.HomeViewModel
import com.github.updatemanager.feature.repo.DiscoverRoute
import com.github.updatemanager.feature.repo.DiscoverViewModel
import com.github.updatemanager.feature.repo.RepoBrowserRoute
import com.github.updatemanager.feature.repo.RepoBrowserViewModel
import com.github.updatemanager.feature.repo.RepoTab
import com.github.updatemanager.feature.settings.SettingsRoute
import com.github.updatemanager.feature.settings.SettingsViewModel
import com.github.updatemanager.ui.theme.AppHazeHost

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val graph = (application as UpdateManagerApp).graph
        setContent {
            val themeConfig by graph.settingsStore.themeConfig.collectAsStateWithLifecycle(initialValue = ThemeConfig.default())
            AppHazeHost(themeConfig) {
                AppNavHost(graph)
            }
        }
    }

}

@Composable
private fun AppNavHost(graph: AppGraph) {
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = "home",
        enterTransition = {
            fadeIn(animationSpec = tween(220)) +
                slideInHorizontally(animationSpec = tween(260)) { it / 10 }
        },
        exitTransition = { fadeOut(animationSpec = tween(160)) },
        popEnterTransition = { fadeIn(animationSpec = tween(220)) },
        popExitTransition = {
            fadeOut(animationSpec = tween(180)) +
                slideOutHorizontally(animationSpec = tween(220)) { it / 14 }
        },
    ) {
        composable("home") {
            val viewModel: HomeViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        HomeViewModel(
                            appContext = graph.appContext,
                            scanner = graph.scanner,
                            inspector = graph.inspector,
                            watchRepo = graph.watchRepo,
                            github = graph.github,
                            signatureRepo = graph.signatureRepo,
                            assetRuleRepo = graph.assetRuleRepo,
                            skippedRepo = graph.skippedRepo,
                            versionHistoryRepo = graph.appVersionHistory,
                            settingsStore = graph.settingsStore,
                        )
                    }
                },
            )
            HomeRoute(
                viewModel = viewModel,
                onOpenDetail = { repo, pkg ->
                    navController.navigate("detail?repo=${Uri.encode(repo)}&pkg=${Uri.encode(pkg)}")
                },
                onOpenRepo = { repo -> navController.navigate("repo?repo=${Uri.encode(repo)}") },
                onOpenSettings = { navController.navigate("settings") },
                onOpenDownloads = { navController.navigate("downloads") },
                onOpenFavorites = { navController.navigate("favorites") },
                onOpenDiscover = { navController.navigate("discover") },
                onOpenAppHistory = { navController.navigate("app_history") },
            )
        }

        composable(
            route = "detail?repo={repo}&pkg={pkg}",
            arguments = listOf(
                navArgument("repo") { type = NavType.StringType; defaultValue = "" },
                navArgument("pkg") { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val repo = entry.arguments?.getString("repo").orEmpty()
            val pkg = entry.arguments?.getString("pkg").orEmpty()
            val viewModel: VersionDetailViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        VersionDetailViewModel(
                            appContext = graph.appContext,
                            repoFullName = repo,
                            packageName = pkg,
                            github = graph.github,
                            scanner = graph.scanner,
                            inspector = graph.inspector,
                            watchRepo = graph.watchRepo,
                            assetRuleRepo = graph.assetRuleRepo,
                            settingsStore = graph.settingsStore,
                            translationManager = graph.translationManager,
                            signatureRepo = graph.signatureRepo,
                        )
                    }
                },
            )
            VersionDetailRoute(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
                onOpenRepo = { repoFullName -> navController.navigate("repo?repo=${Uri.encode(repoFullName)}") },
                onOpenReadme = { repoFullName -> navController.navigate("repo?repo=${Uri.encode(repoFullName)}&tab=README") },
            )
        }

        composable(
            route = "repo?repo={repo}&tab={tab}",
            arguments = listOf(
                navArgument("repo") { type = NavType.StringType; defaultValue = "" },
                navArgument("tab") { type = NavType.StringType; defaultValue = RepoTab.OVERVIEW.name },
            ),
        ) { entry ->
            val repo = entry.arguments?.getString("repo").orEmpty()
            val tabName = entry.arguments?.getString("tab").orEmpty()
            val initialTab = runCatching { RepoTab.valueOf(tabName) }.getOrDefault(RepoTab.OVERVIEW)
            val viewModel: RepoBrowserViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        RepoBrowserViewModel(
                            repoFullName = repo,
                            github = graph.github,
                            favoriteRepo = graph.favoriteRepo,
                            initialTab = initialTab,
                        )
                    }
                },
            )
            RepoBrowserRoute(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
                onOpenReleaseDetail = { repoFullName ->
                    navController.navigate("detail?repo=${Uri.encode(repoFullName)}&pkg=")
                },
            )
        }

        composable("discover") {
            val viewModel: DiscoverViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        DiscoverViewModel(github = graph.github)
                    }
                },
            )
            DiscoverRoute(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
                onOpenRepo = { repo -> navController.navigate("repo?repo=${Uri.encode(repo)}") },
            )
        }

        composable("downloads") {
            val viewModel: DownloadsHistoryViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        DownloadsHistoryViewModel(
                            historyRepo = graph.downloadHistory,
                            inspector = graph.inspector,
                            scanner = graph.scanner,
                            signatureRepo = graph.signatureRepo,
                        )
                    }
                },
            )
            DownloadsHistoryRoute(viewModel = viewModel, onBack = { navController.popBackStack() })
        }

        composable("app_history") {
            val viewModel: AppVersionHistoryViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        AppVersionHistoryViewModel(historyRepo = graph.appVersionHistory)
                    }
                },
            )
            AppVersionHistoryRoute(viewModel = viewModel, onBack = { navController.popBackStack() })
        }

        composable("favorites") {
            val viewModel: FavoritesViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        FavoritesViewModel(favoriteRepo = graph.favoriteRepo)
                    }
                },
            )
            FavoritesRoute(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
                onOpenRepo = { repo -> navController.navigate("repo?repo=${Uri.encode(repo)}") },
            )
        }

        composable("settings") {
            val context = LocalContext.current
            val appVersionName = remember {
                runCatching {
                    context.packageManager.getPackageInfo(context.packageName, 0).versionName
                }.getOrNull().orEmpty()
            }
            val viewModel: SettingsViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        SettingsViewModel(
                            settingsStore = graph.settingsStore,
                            secureStore = graph.secureStore,
                            mirrorRouter = graph.mirrorRouter,
                            backupManager = graph.backupManager,
                            db = graph.database,
                            downloadManager = graph.downloadManager,
                            logStore = graph.logStore,
                            offlinePluginClient = graph.offlinePluginClient,
                            opusModelDownloader = graph.opusModelDownloader,
                            github = graph.github,
                            appContext = context.applicationContext,
                            inspector = graph.inspector,
                            signatureRepo = graph.signatureRepo,
                            watchRepo = graph.watchRepo,
                            scanner = graph.scanner,
                            appVersionName = appVersionName,
                        )
                    }
                },
            )
            SettingsRoute(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
                onOpenSelfRepo = { repo ->
                    navController.navigate("detail?repo=${Uri.encode(repo)}&pkg=")
                },
                onOpenAppHistory = { navController.navigate("app_history") },
            )
        }
    }
}
