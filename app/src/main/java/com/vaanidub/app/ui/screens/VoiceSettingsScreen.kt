package com.vaanidub.app.ui.screens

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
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
import com.vaanidub.app.domain.model.ModelCategory
import com.vaanidub.app.ui.state.DubbingViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VoiceSettingsScreen(
    projectId: String,
    viewModel: DubbingViewModel,
    onBack: () -> Unit,
    onStartDub: () -> Unit
) {
    val project by viewModel.observeProject(projectId).collectAsStateWithLifecycle(initialValue = null)
    val speakerMappings by viewModel.observeSpeakerMappings(projectId).collectAsStateWithLifecycle(initialValue = emptyList())
    val statuses by viewModel.modelStatuses.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isTesting by viewModel.isVoiceTesting.collectAsStateWithLifecycle()

    val p = project ?: return
    val voiceStatuses = statuses.filter { it.spec.category == ModelCategory.TTS }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Hindi Voice & Audio Mix") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        )

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Card {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Default Hindi Neural Voice", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        voiceStatuses.forEach { st ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = settings.defaultVoiceModelId == st.spec.id,
                                    onClick = {
                                        viewModel.updateSettings { it.copy(defaultVoiceModelId = st.spec.id) }
                                        if (speakerMappings.size <= 1) {
                                            viewModel.updateSpeakerVoiceMapping(projectId, 0, st.spec.id)
                                        }
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(st.spec.name, style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        "${st.spec.qualityLabel} • ${if (st.isInstalled) "Installed" else "Not Downloaded (${st.spec.totalSizeMb} MB)"}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                FilledTonalButton(
                                    enabled = st.isInstalled && !isTesting,
                                    onClick = { viewModel.testHindiVoiceSample(st.spec.id, p.baseSpeed) }
                                ) {
                                    Icon(Icons.Default.RecordVoiceOver, contentDescription = null)
                                    Text(" Test")
                                }
                            }
                        }
                    }
                }
            }

            if (speakerMappings.isNotEmpty()) {
                item {
                    Card {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("Per-Speaker Voice Assignment", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            speakerMappings.forEach { mapping ->
                                Text(mapping.speakerLabel, style = MaterialTheme.typography.bodyLarge)
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    voiceStatuses.forEach { voiceStatus ->
                                        val voice = voiceStatus.spec
                                        FilterChip(
                                            selected = mapping.voiceModelId == voice.id,
                                            enabled = voiceStatus.isInstalled || mapping.voiceModelId == voice.id,
                                            onClick = {
                                                viewModel.updateSpeakerVoiceMapping(
                                                    projectId,
                                                    mapping.speakerId,
                                                    voice.id
                                                )
                                            },
                                            label = {
                                                val shortName = voice.name.substringBefore(" —")
                                                Text(if (voiceStatus.isInstalled) shortName else "$shortName (Get in Models)")
                                            }
                                        )
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                            }
                        }
                    }
                }
            }

            item {
                Card {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "Base Speaking Speed: ${String.format("%.2fx", p.baseSpeed)}",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Slider(
                            value = p.baseSpeed,
                            onValueChange = { spd ->
                                viewModel.updateProjectConfig(projectId) { it.copy(baseSpeed = spd) }
                            },
                            valueRange = 0.75f..1.45f
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Auto-Match Dialogue Duration", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "Gently adapts Hindi pacing (0.82x–1.38x) to match original video timing.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = p.autoMatchDuration,
                                onCheckedChange = { checked ->
                                    viewModel.updateProjectConfig(projectId) { it.copy(autoMatchDuration = checked) }
                                }
                            )
                        }
                    }
                }
            }

            item {
                Card {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "Hindi Voice Volume: ${(p.voiceVolume * 100).toInt()}%",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Slider(
                            value = p.voiceVolume,
                            onValueChange = { v ->
                                viewModel.updateProjectConfig(projectId) { it.copy(voiceVolume = v) }
                            },
                            valueRange = 0.4f..1.8f
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Background Music & SFX Volume: ${(p.backgroundVolume * 100).toInt()}%",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Slider(
                            value = p.backgroundVolume,
                            onValueChange = { v ->
                                viewModel.updateProjectConfig(projectId) { it.copy(backgroundVolume = v) }
                            },
                            valueRange = 0.0f..1.2f
                        )
                    }
                }
            }
        }

        Button(
            onClick = {
                if (viewModel.startOrResumePipeline(projectId, PipelineRunMode.TRANSLATE_AND_DUB_FROM_SEGMENTS)) {
                    onStartDub()
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text("Apply Voices & Render Dubbed Video")
        }
    }
}
