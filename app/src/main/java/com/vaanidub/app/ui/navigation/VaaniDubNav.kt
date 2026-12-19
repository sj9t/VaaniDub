package com.vaanidub.app.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.vaanidub.app.ui.screens.DubbingProgressScreen
import com.vaanidub.app.ui.screens.ExportScreen
import com.vaanidub.app.ui.screens.HomeScreen
import com.vaanidub.app.ui.screens.LanguageConfigScreen
import com.vaanidub.app.ui.screens.ModelsScreen
import com.vaanidub.app.ui.screens.PreviewScreen
import com.vaanidub.app.ui.screens.SettingsScreen
import com.vaanidub.app.ui.screens.TranscriptionScreen
import com.vaanidub.app.ui.screens.TranslationEditorScreen
import com.vaanidub.app.ui.screens.VoiceSettingsScreen
import com.vaanidub.app.ui.state.DubbingViewModel

object Routes {
    const val HOME = "home"
    const val MODELS = "models"
    const val SETTINGS = "settings"
    const val LANGUAGE = "language/{projectId}"
    const val TRANSCRIPTION = "transcription/{projectId}"
    const val TRANSLATION = "translation/{projectId}"
    const val VOICES = "voices/{projectId}"
    const val PROGRESS = "progress/{projectId}"
    const val PREVIEW = "preview/{projectId}"
    const val EXPORT = "export/{projectId}"

    fun language(id: String) = "language/$id"
    fun transcription(id: String) = "transcription/$id"
    fun translation(id: String) = "translation/$id"
    fun voices(id: String) = "voices/$id"
    fun progress(id: String) = "progress/$id"
    fun preview(id: String) = "preview/$id"
    fun export(id: String) = "export/$id"
}

@Composable
fun VaaniDubAppShell(viewModel: DubbingViewModel) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    LaunchedEffect(Unit) {
        viewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val showBottomBar = currentRoute in setOf(Routes.HOME, Routes.MODELS, Routes.SETTINGS)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    NavigationBarItem(
                        selected = currentRoute == Routes.HOME,
                        onClick = {
                            navController.navigate(Routes.HOME) {
                                popUpTo(Routes.HOME) { inclusive = true }
                            }
                        },
                        icon = { Icon(Icons.Default.Home, contentDescription = "Home") },
                        label = { Text("Studio") }
                    )
                    NavigationBarItem(
                        selected = currentRoute == Routes.MODELS,
                        onClick = {
                            navController.navigate(Routes.MODELS) {
                                popUpTo(Routes.HOME)
                            }
                        },
                        icon = { Icon(Icons.Default.CloudDownload, contentDescription = "Models") },
                        label = { Text("Models") }
                    )
                    NavigationBarItem(
                        selected = currentRoute == Routes.SETTINGS,
                        onClick = {
                            navController.navigate(Routes.SETTINGS) {
                                popUpTo(Routes.HOME)
                            }
                        },
                        icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                        label = { Text("Settings") }
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.HOME,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(Routes.HOME) {
                HomeScreen(
                    viewModel = viewModel,
                    onOpenProject = { projectId -> navController.navigate(Routes.language(projectId)) },
                    onOpenProgress = { projectId -> navController.navigate(Routes.progress(projectId)) },
                    onOpenPreview = { projectId -> navController.navigate(Routes.preview(projectId)) },
                    onOpenModels = { navController.navigate(Routes.MODELS) }
                )
            }
            composable(Routes.MODELS) {
                ModelsScreen(viewModel = viewModel)
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(viewModel = viewModel)
            }
            composable(
                route = Routes.LANGUAGE,
                arguments = listOf(navArgument("projectId") { type = NavType.StringType })
            ) { entry ->
                val pid = entry.arguments?.getString("projectId") ?: return@composable
                LanguageConfigScreen(
                    projectId = pid,
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onStartFullDub = { navController.navigate(Routes.progress(pid)) },
                    onOpenTranscription = { navController.navigate(Routes.transcription(pid)) },
                    onOpenVoices = { navController.navigate(Routes.voices(pid)) }
                )
            }
            composable(
                route = Routes.TRANSCRIPTION,
                arguments = listOf(navArgument("projectId") { type = NavType.StringType })
            ) { entry ->
                val pid = entry.arguments?.getString("projectId") ?: return@composable
                TranscriptionScreen(
                    projectId = pid,
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onOpenTranslationEditor = { navController.navigate(Routes.translation(pid)) },
                    onOpenProgress = { navController.navigate(Routes.progress(pid)) }
                )
            }
            composable(
                route = Routes.TRANSLATION,
                arguments = listOf(navArgument("projectId") { type = NavType.StringType })
            ) { entry ->
                val pid = entry.arguments?.getString("projectId") ?: return@composable
                TranslationEditorScreen(
                    projectId = pid,
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onOpenVoiceSettings = { navController.navigate(Routes.voices(pid)) },
                    onDubNow = { navController.navigate(Routes.progress(pid)) }
                )
            }
            composable(
                route = Routes.VOICES,
                arguments = listOf(navArgument("projectId") { type = NavType.StringType })
            ) { entry ->
                val pid = entry.arguments?.getString("projectId") ?: return@composable
                VoiceSettingsScreen(
                    projectId = pid,
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onStartDub = { navController.navigate(Routes.progress(pid)) }
                )
            }
            composable(
                route = Routes.PROGRESS,
                arguments = listOf(navArgument("projectId") { type = NavType.StringType })
            ) { entry ->
                val pid = entry.arguments?.getString("projectId") ?: return@composable
                DubbingProgressScreen(
                    projectId = pid,
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onOpenTranscription = { navController.navigate(Routes.transcription(pid)) },
                    onOpenTranslation = { navController.navigate(Routes.translation(pid)) },
                    onOpenPreview = { navController.navigate(Routes.preview(pid)) },
                    onOpenExport = { navController.navigate(Routes.export(pid)) }
                )
            }
            composable(
                route = Routes.PREVIEW,
                arguments = listOf(navArgument("projectId") { type = NavType.StringType })
            ) { entry ->
                val pid = entry.arguments?.getString("projectId") ?: return@composable
                PreviewScreen(
                    projectId = pid,
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onOpenEditor = { navController.navigate(Routes.translation(pid)) },
                    onOpenVoices = { navController.navigate(Routes.voices(pid)) },
                    onOpenExport = { navController.navigate(Routes.export(pid)) }
                )
            }
            composable(
                route = Routes.EXPORT,
                arguments = listOf(navArgument("projectId") { type = NavType.StringType })
            ) { entry ->
                val pid = entry.arguments?.getString("projectId") ?: return@composable
                ExportScreen(
                    projectId = pid,
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onDoneHome = {
                        navController.navigate(Routes.HOME) {
                            popUpTo(Routes.HOME) { inclusive = true }
                        }
                    }
                )
            }
        }
    }
}
