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
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaanidub.app.ui.state.DubbingViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: DubbingViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Performance & App Settings") })

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ToggleCard(
                    title = "Dark Mode",
                    subtitle = "Material 3 low-glare studio theme",
                    checked = settings.darkMode,
                    onCheckedChange = { v -> viewModel.updateSettings { it.copy(darkMode = v) } }
                )
            }
            item {
                ToggleCard(
                    title = "6 GB Low-RAM Optimization Mode",
                    subtitle = "Caps AI worker threads, disables arena pre-allocation, and reduces beam width for budget devices.",
                    checked = settings.lowRamMode,
                    onCheckedChange = { v -> viewModel.updateSettings { it.copy(lowRamMode = v) } }
                )
            }
            item {
                ToggleCard(
                    title = "NNAPI Hardware Acceleration",
                    subtitle = "Uses Android NPU/DSP for ONNX translation when supported, with automatic CPU fallback.",
                    checked = settings.useNnapi,
                    onCheckedChange = { v -> viewModel.updateSettings { it.copy(useNnapi = v) } }
                )
            }
            item {
                ToggleCard(
                    title = "Thermal & Battery Guard",
                    subtitle = "Briefly pauses between AI stages if device thermals become severe during long videos.",
                    checked = settings.thermalGuardEnabled,
                    onCheckedChange = { v -> viewModel.updateSettings { it.copy(thermalGuardEnabled = v) } }
                )
            }
            item {
                ToggleCard(
                    title = "Enable Speaker Diarization by Default",
                    subtitle = "Automatically cluster multiple speakers on new projects (requires optional Diarization models).",
                    checked = settings.defaultEnableDiarization,
                    onCheckedChange = { v -> viewModel.updateSettings { it.copy(defaultEnableDiarization = v) } }
                )
            }
            item {
                Card {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Privacy & Open-Source Guarantee", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "• Zero cloud APIs, zero accounts, zero telemetry.\n" +
                                "• Videos and audio remain strictly on your device.\n" +
                                "• Sequential model loading ensures Whisper, OPUS-MT, and Piper are never held in RAM simultaneously.\n" +
                                "• Licensed under Apache-2.0 with full third-party model attribution.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Card {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}
