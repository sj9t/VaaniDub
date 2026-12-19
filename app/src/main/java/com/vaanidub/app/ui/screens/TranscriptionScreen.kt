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
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaanidub.app.ai.pipeline.PipelineRunMode
import com.vaanidub.app.media.SrtSubtitleExporter
import com.vaanidub.app.ui.state.DubbingViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranscriptionScreen(
    projectId: String,
    viewModel: DubbingViewModel,
    onBack: () -> Unit,
    onOpenTranslationEditor: () -> Unit,
    onOpenProgress: () -> Unit
) {
    val project by viewModel.observeProject(projectId).collectAsStateWithLifecycle(initialValue = null)
    val segments by viewModel.observeSegments(projectId).collectAsStateWithLifecycle(initialValue = emptyList())

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("English Transcription") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            },
            actions = {
                project?.let { p ->
                    AssistChip(
                        onClick = {},
                        label = { Text("Lang: ${p.detectedSourceLanguage.uppercase()}") },
                        modifier = Modifier.padding(end = 10.dp)
                    )
                }
            }
        )

        if (segments.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("No transcript segments yet", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Run offline Whisper.cpp ASR to detect English speech timestamps and generate dialogue segments.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = {
                    if (viewModel.startOrResumePipeline(projectId, PipelineRunMode.TRANSCRIBE_ONLY)) {
                        onOpenProgress()
                    }
                }) {
                    Text("Run English Transcription")
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(segments, key = { it.id }) { seg ->
                    var textState by remember(seg.id, seg.englishText) { mutableStateOf(seg.englishText) }
                    Card {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "#${seg.segmentIndex + 1} • ${SrtSubtitleExporter.formatTimestamp(seg.startMs)} → ${SrtSubtitleExporter.formatTimestamp(seg.endMs)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                Text(
                                    "Speaker ${seg.speakerId + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = textState,
                                onValueChange = {
                                    textState = it
                                    viewModel.updateEnglishSegment(seg, it)
                                },
                                label = { Text("English Dialogue") },
                                modifier = Modifier.fillMaxWidth()
                            )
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
                OutlinedButton(
                    onClick = {
                        if (viewModel.startOrResumePipeline(projectId, PipelineRunMode.TRANSCRIBE_ONLY)) {
                            onOpenProgress()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Re-Transcribe")
                }
                Button(
                    onClick = onOpenTranslationEditor,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Translation Editor")
                }
            }
        }
    }
}
