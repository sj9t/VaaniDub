package com.vaanidub.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaanidub.app.domain.model.InstalledModelStatus
import com.vaanidub.app.domain.model.ModelCategory
import com.vaanidub.app.domain.model.ModelInstallState
import com.vaanidub.app.ui.state.DubbingViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsScreen(viewModel: DubbingViewModel) {
    val statuses by viewModel.modelStatuses.collectAsStateWithLifecycle()
    val activeDownloads by viewModel.activeDownloads.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isStarterDownloading by viewModel.isStarterPackDownloading.collectAsStateWithLifecycle()
    val isTestingTranslation by viewModel.isTestingTranslation.collectAsStateWithLifecycle()
    val translationSelfTestResult by viewModel.translationSelfTestResult.collectAsStateWithLifecycle()

    var pendingImportModelId by remember { mutableStateOf<String?>(null) }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val id = pendingImportModelId
        if (uri != null && id != null) {
            viewModel.importLocalModel(id, uri)
        }
        pendingImportModelId = null
    }

    LaunchedEffect(Unit) {
        viewModel.refreshModelStatuses()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column {
                    Text("Offline AI Models")
                    Text(
                        "Download once • Runs 100% in Airplane Mode",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "One-Tap Starter Pack (~176 MB)",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Installs Whisper Tiny EN (Q8), OPUS-MT EN→HI (INT8), Piper Rohan Hindi Voice (INT8), Silero VAD & GTCRN Separator.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            enabled = !isStarterDownloading,
                            onClick = { viewModel.downloadStarterBundle() }
                        ) {
                            Text(if (isStarterDownloading) "Downloading Starter Pack..." else "Download Starter Pack")
                        }
                    }
                }
            }

            ModelCategory.entries.forEach { category ->
                val itemsInCat = statuses.filter { it.spec.category == category }
                item {
                    Text(category.title, style = MaterialTheme.typography.titleMedium)
                }
                items(itemsInCat, key = { it.spec.id }) { status ->
                    val dlState = activeDownloads[status.spec.id]
                    val isSelected = status.spec.id == settings.selectedAsrModelId ||
                        status.spec.id == settings.selectedTranslatorModelId ||
                        status.spec.id == settings.defaultVoiceModelId
                    ModelCard(
                        status = status,
                        downloadProgress = dlState?.progress,
                        downloadLabel = dlState?.statusText,
                        downloadError = dlState?.error,
                        isSelected = isSelected,
                        onDownload = { viewModel.downloadModel(status.spec) },
                        onCancel = { viewModel.cancelModelDownload(status.spec.id) },
                        onDelete = { viewModel.deleteModel(status.spec.id) },
                        onSelectDefault = {
                            when (status.spec.category) {
                                ModelCategory.ASR -> viewModel.updateSettings { it.copy(selectedAsrModelId = status.spec.id) }
                                ModelCategory.TRANSLATION -> viewModel.updateSettings { it.copy(selectedTranslatorModelId = status.spec.id) }
                                ModelCategory.TTS -> viewModel.updateSettings { it.copy(defaultVoiceModelId = status.spec.id) }
                                ModelCategory.AUDIO_AI -> {}
                            }
                        },
                        onImportLocal = {
                            pendingImportModelId = status.spec.id
                            importLauncher.launch(arrayOf("*/*"))
                        },
                        isTestingTranslation = isTestingTranslation && status.spec.category == ModelCategory.TRANSLATION,
                        translationTestResult = if (status.spec.category == ModelCategory.TRANSLATION) translationSelfTestResult else null,
                        onTestTranslation = { viewModel.runTranslationSelfTest(status.spec.id) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ModelCard(
    status: InstalledModelStatus,
    downloadProgress: Float?,
    downloadLabel: String?,
    downloadError: String?,
    isSelected: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onSelectDefault: () -> Unit,
    onImportLocal: () -> Unit,
    isTestingTranslation: Boolean,
    translationTestResult: String?,
    onTestTranslation: () -> Unit
) {
    val spec = status.spec
    Card {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(spec.name, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(2.dp))
            Text(
                spec.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                AssistChip(onClick = {}, label = { Text("${spec.totalSizeMb} MB") })
                AssistChip(onClick = {}, label = { Text("~${spec.ramRequiredMb} MB RAM") })
                AssistChip(onClick = {}, label = { Text(spec.licenseName) })
                val chipState = when {
                    downloadProgress != null && downloadError.isNullOrBlank() -> ModelInstallState.DOWNLOADING
                    else -> status.installState
                }
                AssistChip(onClick = {}, label = { Text(chipState.label) })
            }
            if (status.installState == ModelInstallState.CORRUPTED && !status.statusDetail.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "Model corrupted: ${status.statusDetail}",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelMedium
                )
            }
            Text(
                "${spec.languageLabel} • ${spec.qualityLabel} • ${spec.attribution}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (downloadProgress != null && downloadError.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { downloadProgress }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(4.dp))
                Text(downloadLabel.orEmpty(), style = MaterialTheme.typography.labelMedium)
            }
            if (!downloadError.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(downloadError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when {
                    downloadProgress != null && downloadError.isNullOrBlank() -> {
                        OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                            Text("Cancel")
                        }
                    }
                    !downloadError.isNullOrBlank() -> {
                        Button(onClick = onDownload, modifier = Modifier.weight(1f)) {
                            Text("Retry")
                        }
                        OutlinedButton(onClick = onImportLocal) {
                            Text("Import")
                        }
                    }
                    status.isInstalled -> {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (spec.category != ModelCategory.AUDIO_AI) {
                                FilledTonalButton(onClick = onSelectDefault) {
                                    Text(if (isSelected) "Active Default" else "Use Model")
                                }
                            }
                            if (spec.category == ModelCategory.TRANSLATION) {
                                OutlinedButton(
                                    onClick = onTestTranslation,
                                    enabled = !isTestingTranslation
                                ) {
                                    Text(if (isTestingTranslation) "Testing..." else "Test EN→HI")
                                }
                            }
                            OutlinedButton(onClick = onDelete) {
                                Text("Delete")
                            }
                        }
                    }
                    status.installState == ModelInstallState.CORRUPTED -> {
                        Button(onClick = onDownload, modifier = Modifier.weight(1f)) {
                            Text("Repair / Re-download")
                        }
                        OutlinedButton(onClick = onDelete) {
                            Text("Delete")
                        }
                    }
                    else -> {
                        Button(onClick = onDownload, modifier = Modifier.weight(1f)) {
                            Text("Download")
                        }
                        OutlinedButton(onClick = onImportLocal) {
                            Text("Import")
                        }
                    }
                }
            }
            if (!translationTestResult.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    translationTestResult,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (translationTestResult.startsWith("✓")) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.error
                    }
                )
            }
        }
    }
}
