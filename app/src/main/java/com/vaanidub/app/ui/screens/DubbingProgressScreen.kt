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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaanidub.app.ai.pipeline.PipelineRunMode
import com.vaanidub.app.domain.model.PipelineStage
import com.vaanidub.app.ui.state.DubbingViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DubbingProgressScreen(
    projectId: String,
    viewModel: DubbingViewModel,
    onBack: () -> Unit,
    onOpenTranscription: () -> Unit,
    onOpenTranslation: () -> Unit,
    onOpenPreview: () -> Unit,
    onOpenExport: () -> Unit
) {
    val project by viewModel.observeProject(projectId).collectAsStateWithLifecycle(initialValue = null)
    val runtime by viewModel.runtimeSnapshot.collectAsStateWithLifecycle()

    val p = project ?: return
    val isThisActive = runtime.isRunning && runtime.activeProjectId == projectId
    val displayStage = if (isThisActive) runtime.stage else p.stage
    val displayProgress = if (isThisActive) runtime.overallProgress else p.overallProgress
    val displayDetail = if (isThisActive) runtime.statusDetail else p.statusMessage

    val stages = listOf(
        PipelineStage.EXTRACTING_AUDIO,
        PipelineStage.VAD_SEGMENTATION,
        PipelineStage.SPEAKER_DIARIZATION,
        PipelineStage.TRANSCRIBING,
        PipelineStage.TRANSLATING,
        PipelineStage.SYNTHESIZING_TTS,
        PipelineStage.MIXING_AND_RENDERING
    )

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Dubbing Progress") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        )

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(p.title, style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { displayProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "${(displayProgress * 100).toInt()}% • ${displayStage.label}",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            displayDetail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (runtime.ramTotalMb > 0) {
                                AssistChip(
                                    onClick = {},
                                    label = { Text("RAM ${runtime.ramUsedMb}/${runtime.ramTotalMb} MB") }
                                )
                            }
                            AssistChip(onClick = {}, label = { Text("Thermal: ${runtime.thermalStatusLabel}") })
                            AssistChip(onClick = {}, label = { Text("Battery: ${runtime.batteryPercent}%") })
                        }
                    }
                }
            }

            if (!p.errorMessage.isNullOrBlank()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.Error,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Pipeline Interrupted",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                p.errorMessage.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            items(stages) { st ->
                val stageMinProgress = when (st) {
                    PipelineStage.EXTRACTING_AUDIO -> 0.10f
                    PipelineStage.VAD_SEGMENTATION -> 0.20f
                    PipelineStage.SPEAKER_DIARIZATION -> 0.28f
                    PipelineStage.TRANSCRIBING -> 0.48f
                    PipelineStage.TRANSLATING -> 0.68f
                    PipelineStage.SYNTHESIZING_TTS -> 0.86f
                    PipelineStage.MIXING_AND_RENDERING -> 0.99f
                    else -> 1f
                }
                val done = displayStage == PipelineStage.COMPLETED ||
                    (displayStage != PipelineStage.PAUSED && displayStage != PipelineStage.FAILED && displayStage.order > st.order) ||
                    ((displayStage == PipelineStage.PAUSED || displayStage == PipelineStage.FAILED) && displayProgress >= stageMinProgress)
                val active = displayStage == st && isThisActive
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = when {
                            done -> Icons.Default.CheckCircle
                            active -> Icons.Default.HourglassTop
                            else -> Icons.Default.RadioButtonUnchecked
                        },
                        contentDescription = null,
                        tint = when {
                            done -> MaterialTheme.colorScheme.tertiary
                            active -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        st.label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (done || active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (p.stage == PipelineStage.COMPLETED || p.stage == PipelineStage.PAUSED) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = onOpenTranscription, modifier = Modifier.weight(1f)) {
                            Text("Transcript")
                        }
                        OutlinedButton(onClick = onOpenTranslation, modifier = Modifier.weight(1f)) {
                            Text("Edit Hindi")
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isThisActive) {
                OutlinedButton(
                    onClick = { viewModel.cancelOrPausePipeline() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Pause / Cancel (Checkpoint Saved)")
                }
            } else if (p.stage == PipelineStage.COMPLETED) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(onClick = onOpenPreview, modifier = Modifier.weight(1f)) {
                        Text("Preview & Compare")
                    }
                    Button(onClick = onOpenExport, modifier = Modifier.weight(1f)) {
                        Text("Export Video / SRT")
                    }
                }
            } else {
                Button(
                    onClick = { viewModel.startOrResumePipeline(projectId, PipelineRunMode.FULL_AUTO) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (p.stage == PipelineStage.PAUSED || p.stage == PipelineStage.FAILED) "Resume Dubbing" else "Start Dubbing")
                }
            }
        }
    }
}
