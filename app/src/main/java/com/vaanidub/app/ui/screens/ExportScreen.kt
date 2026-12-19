package com.vaanidub.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaanidub.app.ui.state.DubbingViewModel
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportScreen(
    projectId: String,
    viewModel: DubbingViewModel,
    onBack: () -> Unit,
    onDoneHome: () -> Unit
) {
    val context = LocalContext.current
    val project by viewModel.observeProject(projectId).collectAsStateWithLifecycle(initialValue = null)
    val segments by viewModel.observeSegments(projectId).collectAsStateWithLifecycle(initialValue = emptyList())
    val p = project ?: return

    val outputFile = p.outputMediaPath?.let { File(it) }?.takeIf { it.exists() }

    val saveMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(if (p.isAudioOnly) "audio/mp4" else "video/mp4")
    ) { uri ->
        if (uri != null && outputFile != null) {
            viewModel.writeFileToUri(outputFile, uri, outputFile.name)
        }
    }

    val saveHindiSrtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri ->
        if (uri != null) {
            viewModel.exportSrtToUri(segments, bilingual = false, targetUri = uri)
        }
    }

    val saveBilingualSrtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri ->
        if (uri != null) {
            viewModel.exportSrtToUri(segments, bilingual = true, targetUri = uri)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Export Hindi Output") },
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
                        Text(p.title, style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(6.dp))
                        val sizeMb = if (outputFile != null) String.format("%.1f MB", outputFile.length() / (1024.0 * 1024.0)) else "Not rendered"
                        val specs = if (p.isAudioOnly) {
                            "M4A AAC • ${formatDuration(p.durationMs)} • $sizeMb"
                        } else {
                            "MP4 • ${p.width}x${p.height} @ ${p.fps.toInt()} fps • $sizeMb"
                        }
                        Text(specs, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(12.dp))

                        Button(
                            enabled = outputFile != null,
                            onClick = { viewModel.exportMediaToDeviceGallery(p) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null)
                            Text(if (p.isAudioOnly) " Save to Music/VaaniDub" else " Save to Movies/VaaniDub")
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                enabled = outputFile != null,
                                onClick = {
                                    saveMediaLauncher.launch("${p.title}_hindi_dubbed.${if (p.isAudioOnly) "m4a" else "mp4"}")
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Save As...")
                            }
                            FilledTonalButton(
                                enabled = outputFile != null,
                                onClick = {
                                    if (outputFile != null) {
                                        val intent = viewModel.buildShareIntent(
                                            outputFile,
                                            if (p.isAudioOnly) "audio/mp4" else "video/mp4"
                                        )
                                        if (intent != null) context.startActivity(android.content.Intent.createChooser(intent, "Share Dubbed Media"))
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null)
                                Text(" Share")
                            }
                        }
                    }
                }
            }

            item {
                Card {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Subtitles (SRT Export)", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${segments.size} synchronized Hindi/English subtitle cues ready.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                enabled = segments.isNotEmpty(),
                                onClick = { saveHindiSrtLauncher.launch("${p.title}_hindi.srt") },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Subtitles, contentDescription = null)
                                Text(" Hindi .SRT")
                            }
                            OutlinedButton(
                                enabled = segments.isNotEmpty(),
                                onClick = { saveBilingualSrtLauncher.launch("${p.title}_bilingual.srt") },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Bilingual .SRT")
                            }
                        }
                    }
                }
            }
        }

        OutlinedButton(
            onClick = onDoneHome,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text("Back to Studio Home")
        }
    }
}
