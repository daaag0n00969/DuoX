package io.duox.filemanager.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.duox.filemanager.AppContainer
import io.duox.filemanager.data.PermissionChecker
import io.duox.filemanager.ui.browser.BrowserScreen
import io.duox.filemanager.ui.editor.EditorScreen
import io.duox.filemanager.ui.permission.PermissionScreen
import io.duox.filemanager.ui.search.SearchScreen
import io.duox.filemanager.ui.settings.SettingsScreen
import io.duox.filemanager.viewmodel.DualPaneViewModel
import io.duox.filemanager.viewmodel.EditorViewModel
import io.duox.filemanager.viewmodel.SearchViewModel
import io.duox.filemanager.viewmodel.SettingsViewModel
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

@Composable
fun DuoXRoot(
    container: AppContainer,
    settingsViewModel: SettingsViewModel,
) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(PermissionChecker.hasStorageAccess(context)) }
    var deniedHint by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = PermissionChecker.hasStorageAccess(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Surface(Modifier.fillMaxSize()) {
        if (!granted) {
            PermissionScreen(
                deniedHint = deniedHint,
                onRefresh = {
                    granted = PermissionChecker.hasStorageAccess(context)
                    deniedHint = !granted
                },
            )
        } else {
            DuoXNav(container, settingsViewModel)
        }
    }
}

@Composable
private fun DuoXNav(
    container: AppContainer,
    settingsViewModel: SettingsViewModel,
) {
    val nav = rememberNavController()
    val settings by settingsViewModel.settings.collectAsStateWithLifecycle()
    val browserViewModel: DualPaneViewModel = viewModel(
        factory = DualPaneViewModel.factory(
            container.fileEngine,
            container.storageLocator,
            container.bookmarkRepository,
            container.archiveCacheDir,
            container.vfsBrowser,
            container.transferEngine,
            container.yandexAccount,
            container.cloudOpenCacheDir,
        ),
    )
    LaunchedEffect(settings) { browserViewModel.applySettings(settings) }
    LaunchedEffect(container) {
        container.oauthCallbacks.collect { uri -> browserViewModel.handleOauthCallback(uri) }
    }

    NavHost(navController = nav, startDestination = "browser") {
        composable("browser") {
            BrowserScreen(
                viewModel = browserViewModel,
                opener = container.fileOpenHelper,
                onOpenSettings = { nav.navigate("settings") },
                onOpenSearch = { root -> nav.navigate("search/${encode(root)}") },
                onOpenEditor = { path -> nav.navigate("editor/${encode(path)}") },
                onOpenPreview = { path -> nav.navigate("editor/${encode(path)}?preview=true") },
                onToggleHidden = { settingsViewModel.setShowHidden(!settings.showHidden) },
            )
        }
        composable("settings") {
            SettingsScreen(viewModel = settingsViewModel, onBack = { nav.popBackStack() })
        }
        composable(
            route = "search/{root}",
            arguments = listOf(navArgument("root") { type = NavType.StringType }),
        ) { entry ->
            val root = decode(entry.arguments?.getString("root").orEmpty())
            val searchViewModel: SearchViewModel = viewModel(factory = SearchViewModel.factory(container.fileEngine))
            SearchScreen(
                root = root,
                showHidden = settings.showHidden,
                viewModel = searchViewModel,
                onBack = { nav.popBackStack() },
                onJump = { path, _ ->
                    browserViewModel.navigate(path)
                    nav.popBackStack()
                },
            )
        }
        composable(
            route = "editor/{path}?preview={preview}",
            arguments = listOf(navArgument("path") { type = NavType.StringType },
                navArgument("preview") { type = NavType.BoolType; defaultValue = false }),
        ) { entry ->
            val path = decode(entry.arguments?.getString("path").orEmpty())
            val editorViewModel: EditorViewModel = viewModel(factory = EditorViewModel.factory(container.fileEngine))
            EditorScreen(
                path = path,
                viewModel = editorViewModel,
                onBack = { nav.popBackStack() },
                readOnly = entry.arguments?.getBoolean("preview") ?: false,
            )
        }
    }
}

private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.toString())
private fun decode(value: String): String = URLDecoder.decode(value, StandardCharsets.UTF_8.toString())
