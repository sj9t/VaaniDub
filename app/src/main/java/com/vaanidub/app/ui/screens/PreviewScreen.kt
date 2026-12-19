package com.vaanidub.app.ui.screens

import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.vaanidub.app.media.SrtSubtitleExporter
import com.vaanidub.app.ui.state.DubbingViewModel
import kotlinx.coroutines.delay
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PreviewScreen(
    projectId: String,
    viewModel: DubbingViewModel,
    onBack: () -> Unit,
    onOpenEditor: () -> Unit,
    onOpenVoices: () -> Unit,
    onOpenExport: () -> Unit
) {
    val context = LocalContext.current
    val project by viewModel.observeProject(projectId).collectAsStateWithLifecycle(initialValue = null)
    val segments by viewModel.observeSegments(projectId).collectAsStateWithLifecycle(initialValue = emptyList())
    val p = project ?: return

    var playDubbed by remember { mutableStateOf(true) }
    var showBilingualSub by remember { mutableStateOf(false) }
    var currentPositionMs by remember { mutableLongStateOf(0L) }

    val dubbedExists = !p.outputMediaPath.isNullOrBlank() && File(p.outputMediaPath!!).exists()
    val mediaPath = if (playDubbed && dubbedExists) p.outputMediaPath!! else p.sourcePath
    val mediaModified = remember(mediaPath, dubbedExists) { File(mediaPath).lastModified() }

    val exoPlayer = remember {
        ExoPlayer.Builder(context).build()
    }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(exoPlayer, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            exoPlayer.release()
        }
    }

    LaunchedEffect(mediaPath, mediaModified) {
        val resumePos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val wasPlaying = exoPlayer.isPlaying
        exoPlayer.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(mediaPath))))
        exoPlayer.prepare()
        if (resumePos > 0L) exoPlayer.seekTo(resumePos)
        exoPlayer.playWhenReady = wasPlaying
    }

    LaunchedEffect(exoPlayer) {
        while (true) {
            currentPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            delay(150L)
        }
    }

    val activeSub = remember(currentPositionMs, segments) {
        segments.firstOrNull { currentPositionMs in it.startMs..it.endMs }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Preview & Compare") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(Color.Black)
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = true
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
            if (activeSub != null && (activeSub.hindiText.isNotBlank() || activeSub.englishText.isNotBlank())) {
                val caption = if (showBilingualSub) {
                    "${activeSub.hindiText}\n${activeSub.englishText}".trim()
                } else {
                    activeSub.hindiText.ifBlank { activeSub.englishText }
                }
                Text(
                    text = caption,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 34.dp)
                        .background(Color.Black.copy(alpha = 0.68f), MaterialTheme.shapes.small)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }

        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            FilterChip(
                selected = playDubbed,
                enabled = dubbedExists,
                onClick = { playDubbed = true },
                label = { Text("Dubbed Hindi") }
            )
            FilterChip(
                selected = !playDubbed,
                onClick = { playDubbed = false },
                label = { Text("Original English") }
            )
            FilterChip(
                selected = showBilingualSub,
                onClick = { showBilingualSub = !showBilingualSub },
                label = { Text("EN+HI Sub") }
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(segments, key = { it.id }) { seg ->
                val isCurrent = currentPositionMs in seg.startMs..seg.endMs
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (isCurrent) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            exoPlayer.seekTo(seg.startMs)
                            exoPlayer.playWhenReady = true
                        }
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            "${SrtSubtitleExporter.formatTimestamp(seg.startMs)} • Speaker ${seg.speakerId + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(seg.hindiText.ifBlank { "(pending Hindi)" }, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            seg.englishText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = onOpenEditor, modifier = Modifier.weight(1f)) {
                Text("Edit Hindi")
            }
            OutlinedButton(onClick = onOpenVoices, modifier = Modifier.weight(1f)) {
                Text("Voices/Mix")
            }
            Button(onClick = onOpenExport, modifier = Modifier.weight(1f)) {
                Text("Export")
            }
        }
    }
}
