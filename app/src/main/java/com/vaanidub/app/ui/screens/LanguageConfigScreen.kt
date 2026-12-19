package com.vaanidub.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaanidub.app.ai.pipeline.PipelineRunMode
import com.vaanidub.app.domain.model.BackgroundPreservationMode
import com.vaanidub.app.ui.state.DubbingViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageConfigScreen(
    projectId: String,
    viewModel: DubbingViewModel,
    onBack: () -> Unit,
    onStartFullDub: () -> Unit,
    onOpenTranscription: () -> Unit,
    onOpenVoices: () -> Unit
) {
    val project by viewModel.observeProject(projectId).collectAsStateWithLifecycle(initialValue = null)
    val p = project ?: return

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Language & Dubbing Setup") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Card {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(p.title, style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Source: English (${if (p.autoDetectLanguage) "Auto-Detect Enabled" else "Forced English"}) → Target: Natural Conversational Hindi",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = p.autoDetectLanguage,
                                onClick = {
                                    viewModel.updateProjectConfig(projectId) { it.copy(autoDetectLanguage = true) }
                                },
                                label = { Text("Auto-Detect English") }
                            )
                            FilterChip(
                                selected = !p.autoDetectLanguage,
                                onClick = {
                                    viewModel.updateProjectConfig(projectId) { it.copy(autoDetectLanguage = false) }
                                },
                                label = { Text("Strict English") }
                            )
                        }
                    }
                }
            }

            item {
                Card {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Multi-Speaker Diarization", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Detect distinct speakers (Pyannote + 3D-Speaker) and assign separate Hindi voices.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = p.enableDiarization,
                                onCheckedChange = { checked ->
                                    viewModel.updateProjectConfig(projectId) { it.copy(enableDiarization = checked) }
                                }
                            )
                        }
                    }
                }
            }

            item {
                Card {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Background Music & SFX Preservation", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        BackgroundPreservationMode.entries.forEach { mode ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = p.bgPreservationMode == mode,
                                    onClick = {
                                        viewModel.updateProjectConfig(projectId) { it.copy(bgPreservationMode = mode) }
                                    }
                                )
                                Column(modifier = Modifier.padding(start = 6.dp)) {
                                    Text(mode.label, style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        mode.description,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(onClick = onOpenVoices, modifier = Modifier.weight(1f)) {
                        Text("Voice Settings")
                    }
                    OutlinedButton(onClick = onOpenTranscription, modifier = Modifier.weight(1f)) {
                        Text("Transcript Editor")
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (viewModel.startOrResumePipeline(projectId, PipelineRunMode.FULL_AUTO)) {
                                onStartFullDub()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Auto-Dub Entire Video to Hindi")
                    }
                    OutlinedButton(
                        onClick = {
                            if (viewModel.startOrResumePipeline(projectId, PipelineRunMode.TRANSCRIBE_ONLY)) {
                                onStartFullDub()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Step 1 Only: Transcribe English First")
                    }
                }
            }
        }
    }
}
