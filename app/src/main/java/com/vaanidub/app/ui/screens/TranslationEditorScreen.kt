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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaanidub.app.ai.pipeline.PipelineRunMode
import com.vaanidub.app.media.SrtSubtitleExporter
import com.vaanidub.app.ui.state.DubbingViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranslationEditorScreen(
    projectId: String,
    viewModel: DubbingViewModel,
    onBack: () -> Unit,
    onOpenVoiceSettings: () -> Unit,
    onDubNow: () -> Unit
) {
    val segments by viewModel.observeSegments(projectId).collectAsStateWithLifecycle(initialValue = emptyList())

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Hindi Translation Editor") },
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
            items(segments, key = { it.id }) { seg ->
                var hindiState by remember(seg.id, seg.hindiText) { mutableStateOf(seg.hindiText) }
                val timingFit = if (seg.ttsDurationMs > 0L) {
                    val ratio = seg.ttsDurationMs.toFloat() / seg.durationMs.toFloat()
                    if (ratio <= 1.25f) "Sync: Good (${seg.ttsDurationMs}ms / ${seg.durationMs}ms)"
                    else "Sync: Dense (${seg.ttsDurationMs}ms / ${seg.durationMs}ms)"
                } else {
                    "Slot: ${seg.durationMs} ms"
                }

                Card {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "#${seg.segmentIndex + 1} • ${SrtSubtitleExporter.formatTimestamp(seg.startMs)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                timingFit,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "EN: ${seg.englishText}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = hindiState,
                            onValueChange = {
                                hindiState = it
                                viewModel.updateHindiSegment(seg, it)
                            },
                            label = { Text("Hindi Dialogue (Natural Spoken)") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            FilledTonalButton(onClick = { viewModel.retranslateSingleSegment(seg) }) {
                                Icon(Icons.Default.Translate, contentDescription = null)
                                Text(" Re-Translate Offline")
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(onClick = onOpenVoiceSettings, modifier = Modifier.weight(1f)) {
                Text("Voice Settings")
            }
            Button(
                onClick = {
                    if (viewModel.startOrResumePipeline(projectId, PipelineRunMode.TRANSLATE_AND_DUB_FROM_SEGMENTS)) {
                        onDubNow()
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Synthesize & Render")
            }
        }
    }
}
