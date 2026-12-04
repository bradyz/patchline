package dev.patchline.recorder.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.patchline.recorder.AppScreen
import dev.patchline.recorder.MainViewModel
import dev.patchline.recorder.PatchlineUiState
import dev.patchline.recorder.data.ExternalAudioDevice
import dev.patchline.recorder.data.RecordingNameFormat
import dev.patchline.recorder.data.RecordingSource
import dev.patchline.recorder.data.SavePreset
import dev.patchline.recorder.recording.RecordingMath
import dev.patchline.recorder.storage.LibraryRecording

@Composable
fun PatchlineApp(viewModel: MainViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    BackHandler(enabled = state.screen != AppScreen.READY, onBack = viewModel::handleBack)
    LaunchedEffect(state.message) {
        state.message?.let { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(state.screen) {
        if (state.screen == AppScreen.READY || state.screen == AppScreen.RECORDINGS) viewModel.refreshRecordings()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { paddingValues ->
        Box(Modifier.padding(paddingValues)) {
            when (state.screen) {
                AppScreen.READY -> ReadyScreen(state, viewModel)
                AppScreen.RECORDING -> RecordingScreen(state, viewModel)
                AppScreen.REVIEW -> ReviewScreen(state, viewModel)
                AppScreen.RECORDINGS -> RecordingsScreen(state, viewModel)
                AppScreen.SETTINGS -> SettingsScreen(state, viewModel)
                AppScreen.DIAGNOSTICS -> DiagnosticsScreen(state, viewModel)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReadyScreen(
    state: PatchlineUiState,
    viewModel: MainViewModel,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { BrandTitle() },
                actions = {
                    IconButton(onClick = viewModel::openSettings) {
                        Icon(Icons.Rounded.Settings, contentDescription = "Settings")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
        containerColor = Color.Transparent,
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(padding)
                    .padding(horizontal = 24.dp, vertical = 12.dp),
        ) {
            Text(
                "Plug in. Press record.",
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "A focused recorder for the sound you brought with you.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(28.dp))

            state.inventory.devices.firstOrNull { it.stableId == state.selectedDeviceId }?.let { device ->
                DeviceStatus(device, state, viewModel)
            } ?: NoDeviceStatus(state, viewModel)

            state.pendingRecovery?.let { _ ->
                Spacer(Modifier.height(16.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Unsaved recording found", fontWeight = FontWeight.SemiBold)
                            Text(
                                "A WAV from an earlier session is still safe on this phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        TextButton(onClick = viewModel::reviewRecovery) { Text("Review") }
                    }
                }
            }

            Spacer(Modifier.height(34.dp))
            RecordButton(onClick = viewModel::startRecording)
            Spacer(Modifier.height(10.dp))
            Text(
                text = if (state.sourcePreference == RecordingSource.PHONE_MIC) "Phone microphone" else "Ready to capture lossless PCM",
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
            OutlinedButton(onClick = viewModel::openRecordings, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.LibraryMusic, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (state.recordings.isEmpty()) "Recordings" else "Recordings · ${state.recordings.size}")
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordingsScreen(
    state: PatchlineUiState,
    viewModel: MainViewModel,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = viewModel::goBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Recordings") },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
        containerColor = Color.Transparent,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 24.dp),
        ) {
            Spacer(Modifier.height(12.dp))
            RecordingsSection(state, viewModel)
            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun RecordingsSection(
    state: PatchlineUiState,
    viewModel: MainViewModel,
) {
    var pendingDelete by remember { mutableStateOf<LibraryRecording?>(null) }
    Spacer(Modifier.height(24.dp))
    Text("Recordings", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
    Text(
        "Saved in Music/Patchline",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (state.recordings.isEmpty()) {
        Spacer(Modifier.height(12.dp))
        Text(
            "No saved recordings yet.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Spacer(Modifier.height(8.dp))
    state.recordings.forEachIndexed { index, recording ->
        var menuExpanded by remember(recording.uri) { mutableStateOf(false) }
        val isActive =
            state.activeRecordingUri == recording.uri &&
                state.playbackIsPlaying
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { viewModel.playRecording(recording) }
                    .semantics {
                        contentDescription =
                            if (isActive) "Pause ${recording.displayName}" else "Play ${recording.displayName}"
                    }
                    .padding(vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (isActive) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 6.dp).size(30.dp),
            )
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(recording.displayName, fontWeight = FontWeight.Medium)
                Text(
                    "${formatDuration(recording.durationMs)} · ${RecordingMath.formatBytes(recording.sizeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    enabled = state.deletingRecordingUri == null,
                ) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "More options for ${recording.displayName}")
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        onClick = {
                            menuExpanded = false
                            pendingDelete = recording
                        },
                    )
                }
            }
        }
        if (index < state.recordings.lastIndex) HorizontalDivider()
    }
    pendingDelete?.let { recording ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete recording?") },
            text = { Text("Delete ${recording.displayName}? This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        viewModel.deleteRecording(recording)
                    },
                    enabled = state.deletingRecordingUri == null,
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun DeviceStatus(
    device: ExternalAudioDevice,
    state: PatchlineUiState,
    viewModel: MainViewModel,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.padding(20.dp)) {
            if (state.inventory.devices.size > 1) {
                DevicePicker(state, viewModel)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Usb, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        device.displayName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(Color(0xFF2A9D74)))
                Spacer(Modifier.width(8.dp))
                Text("Connected", color = Color(0xFF2A9D74), fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(18.dp))
            Text(
                state.configuration.shortLabel,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                when {
                    state.configuration.isAssumed -> "Safe recording mode configured automatically"
                    device.profile == null -> "Detected capabilities applied ✓"
                    else -> "Recommended settings applied ✓"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (device.hasDetectedCapabilities) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Capabilities detected from Android",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun DevicePicker(
    state: PatchlineUiState,
    viewModel: MainViewModel,
) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(
            "Input device",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(5.dp))
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Usb, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Text(
                state.inventory.devices.firstOrNull { it.stableId == state.selectedDeviceId }?.displayName.orEmpty(),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = "Choose device",
            )
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            state.inventory.devices.forEach { device ->
                Text(
                    device.displayName,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                viewModel.selectDevice(device.stableId)
                                expanded = false
                            }
                            .padding(12.dp),
                    color =
                        if (device.stableId == state.selectedDeviceId) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                )
            }
        }
    }
}

@Composable
private fun NoDeviceStatus(
    state: PatchlineUiState,
    viewModel: MainViewModel,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Usb, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(12.dp))
                Text(
                    "No external audio device",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Connect a USB audio interface, or use the phone microphone if you need to record now.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(15.dp))
            OutlinedButton(onClick = { viewModel.setSource(RecordingSource.PHONE_MIC) }) {
                Text(
                    if (state.sourcePreference == RecordingSource.PHONE_MIC) "Phone microphone selected" else "Use phone microphone",
                )
            }
        }
    }
}

@Composable
private fun RecordButton(onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier =
                Modifier
                    .size(164.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFEA5B47))
                    .clickable(onClick = onClick)
                    .semantics { contentDescription = "Record" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.FiberManualRecord,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(54.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordingScreen(
    state: PatchlineUiState,
    viewModel: MainViewModel,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { BrandTitle() },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
        containerColor = Color.Transparent,
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 24.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(24.dp))
            Text("Recording", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(12.dp))
            Text(
                formatDuration(state.progress.elapsedMs),
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(36.dp))
            LevelMeter(state.progress.level)
            Spacer(Modifier.height(18.dp))
            Text(
                state.configuration.shortLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Box(
                modifier =
                    Modifier
                        .size(144.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFEA5B47))
                        .clickable { viewModel.stopRecording() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Stop,
                    contentDescription = "Stop recording",
                    tint = Color.White,
                    modifier = Modifier.size(48.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                "Stop",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun LevelMeter(level: Float) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Bottom) {
        repeat(22) { index ->
            val threshold = (index + 1) / 22f
            val active = level >= threshold * 0.82f
            Box(
                Modifier
                    .width(7.dp)
                    .height((12 + index % 5 * 6).dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(
                        if (active) {
                            if (index > 18) {
                                Color(0xFFEA5B47)
                            } else {
                                MaterialTheme.colorScheme.primary
                            }
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    ),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReviewScreen(
    state: PatchlineUiState,
    viewModel: MainViewModel,
) {
    val review = state.review ?: return
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = viewModel::goBack,
                    ) { Icon(Icons.Rounded.ArrowBack, contentDescription = "Back") }
                },
                title = { Text("Review recording") },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
        containerColor = Color.Transparent,
    ) { padding ->
        Column(
            modifier =
                Modifier.fillMaxSize().verticalScroll(
                    rememberScrollState(),
                ).padding(padding).padding(horizontal = 24.dp),
        ) {
            Spacer(Modifier.height(12.dp))
            PlaybackControls(state, viewModel)
            Spacer(Modifier.height(24.dp))
            OutlinedTextField(
                value = review.name,
                onValueChange = viewModel::updateReviewName,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Recording name") },
            )
            Spacer(Modifier.height(28.dp))
            Text("Save as", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            SavePreset.values().forEach { preset ->
                SavePresetRow(
                    preset = preset,
                    selected = review.preset == preset,
                    estimate =
                        RecordingMath.formatBytes(
                            RecordingMath.estimatedBytes(
                                review.durationMs,
                                review.configuration.sampleRate,
                                review.configuration.channels,
                                preset,
                                review.configuration.pcmBits,
                            ),
                        ),
                    onClick = { viewModel.choosePreset(preset) },
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("Keep original WAV", fontWeight = FontWeight.Medium)
                    Text(
                        "Keep a lossless copy in Patchline",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = review.keepOriginal, onCheckedChange = viewModel::setKeepOriginal)
            }
            review.warning?.let { warning ->
                Spacer(Modifier.height(16.dp))
                Surface(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        warning,
                        Modifier.padding(14.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            state.saveError?.let { error ->
                Spacer(Modifier.height(16.dp))
                Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = viewModel::saveReview,
                enabled = !state.isSaving && review.name.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(54.dp),
            ) {
                if (state.isSaving) {
                    LinearProgressIndicator(
                        modifier = Modifier.width(26.dp),
                    )
                } else {
                    Text("Save recording")
                }
            }
            TextButton(onClick = viewModel::discardReview, modifier = Modifier.fillMaxWidth()) { Text("Discard") }
            Spacer(Modifier.height(22.dp))
        }
    }
}

@Composable
private fun PlaybackControls(
    state: PatchlineUiState,
    viewModel: MainViewModel,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = viewModel::playPause,
                modifier = Modifier.size(64.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
            ) {
                Icon(
                    if (state.playbackIsPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (state.playbackIsPlaying) "Pause" else "Play",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(32.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Slider(
                    value = state.playbackPositionMs.toFloat().coerceAtMost(state.playbackDurationMs.toFloat()),
                    onValueChange = { viewModel.seekPlayback(it.toInt()) },
                    valueRange = 0f..state.playbackDurationMs.coerceAtLeast(1).toFloat(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatDuration(state.playbackPositionMs.toLong()), style = MaterialTheme.typography.labelSmall)
                    Text(formatDuration(state.playbackDurationMs.toLong()), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        Text(
            "Listen before you save",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SavePresetRow(
    preset: SavePreset,
    selected: Boolean,
    estimate: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(Modifier.weight(1f)) {
            Text(preset.title, fontWeight = FontWeight.Medium)
            Text(
                preset.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(estimate, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(
    state: PatchlineUiState,
    viewModel: MainViewModel,
) {
    var advancedExpanded by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = viewModel::goBack,
                    ) { Icon(Icons.Rounded.ArrowBack, contentDescription = "Back") }
                },
                title = { Text("Settings") },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
        containerColor = Color.Transparent,
    ) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(horizontal = 24.dp),
        ) {
            SettingsSectionLabel("Recording source")
            SourceOption("Automatic", "Prefer a connected USB device", RecordingSource.AUTOMATIC, state, viewModel)
            SourceOption(
                "USB device",
                "Only record from an external input",
                RecordingSource.USB_DEVICE,
                state,
                viewModel,
            )
            SourceOption("Phone microphone", "Use the phone input", RecordingSource.PHONE_MIC, state, viewModel)
            SettingsSectionLabel("Default save quality")
            SavePreset.values().forEach { preset ->
                val selected = viewModel.defaultSavePreset() == preset
                Row(
                    Modifier.fillMaxWidth().clickable { viewModel.choosePreset(preset) }.padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selected, onClick = { viewModel.choosePreset(preset) })
                    Column {
                        Text(preset.title, fontWeight = FontWeight.Medium)
                        Text(
                            preset.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Keep original WAV", fontWeight = FontWeight.Medium)
                    Text(
                        "Off by default",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = viewModel.keepOriginalDefault(), onCheckedChange = viewModel::setKeepOriginalDefault)
            }
            SettingsSectionLabel("Recording names")
            Text(
                "Choose the starting name for each new recording. You can still edit it before saving.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            RecordingNameFormat.values().forEach { format ->
                Row(
                    Modifier.fillMaxWidth().clickable { viewModel.chooseNameFormat(format) }.padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = state.defaultNameFormat == format,
                        onClick = { viewModel.chooseNameFormat(format) },
                    )
                    Column {
                        Text(format.title, fontWeight = FontWeight.Medium)
                        Text(
                            format.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Row(
                Modifier.fillMaxWidth().clickable { advancedExpanded = !advancedExpanded }.padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Advanced", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                Icon(
                    if (advancedExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = "Advanced settings",
                )
            }
            if (advancedExpanded) {
                Text(
                    "Sample rate",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    state.configuration.sampleRate.toString() + " Hz",
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                )
                Text(
                    "Channels",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(state.configuration.channelLabel, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp))
                Text(
                    "V1 keeps capture settings conservative and only shows values currently implemented.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(22.dp))
            OutlinedButton(onClick = viewModel::openDiagnostics, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.GraphicEq, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Diagnostics")
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun SourceOption(
    title: String,
    subtitle: String,
    source: RecordingSource,
    state: PatchlineUiState,
    viewModel: MainViewModel,
) {
    Row(
        Modifier.fillMaxWidth().clickable { viewModel.setSource(source) }.padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = state.sourcePreference == source, onClick = { viewModel.setSource(source) })
        Column {
            Text(title, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(
        text,
        modifier = Modifier.padding(top = 16.dp, bottom = 6.dp),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiagnosticsScreen(
    state: PatchlineUiState,
    viewModel: MainViewModel,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = viewModel::goBack,
                    ) { Icon(Icons.Rounded.ArrowBack, contentDescription = "Back") }
                },
                title = { Text("Diagnostics") },
                actions = {
                    IconButton(onClick = viewModel::copyDiagnostics) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy diagnostics")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
        containerColor = Color.Transparent,
    ) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(horizontal = 24.dp),
        ) {
            Text(
                "Useful when an interface is unknown or Android routes it unexpectedly.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            Text(
                "Connected USB devices",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            if (state.inventory.devices.isEmpty()) {
                Text("None detected", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                state.inventory.devices.forEach { device ->
                    Surface(
                        Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Column(Modifier.padding(15.dp)) {
                            Text(device.displayName, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Manufacturer: ${device.manufacturer.ifBlank { "not reported" }}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                "VID/PID: ${formatId(device.vendorId)}/${formatId(device.productId)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                "Android audio ID: ${device.androidAudioDeviceId ?: "not matched"}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                "Rates: ${device.supportedSampleRates.ifEmpty {
                                    listOf(
                                        "not reported",
                                    )
                                }.joinToString()}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                "Channels: ${device.supportedChannelCounts.ifEmpty {
                                    listOf(
                                        "not reported",
                                    )
                                }.joinToString()}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("Android audio inputs", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            state.inventory.audioInputs.forEach { input ->
                Text(
                    "${input.id} · ${input.productName.ifBlank { "Unnamed input" }} · type ${input.type}",
                    modifier = Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(Modifier.height(20.dp))
            Text(
                "Current configuration",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(state.configuration.shortLabel, modifier = Modifier.padding(top = 8.dp))
            Text(
                "Backend: Android AudioRecord with preferred-device routing",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(18.dp))
            Text(
                "No network, analytics, or telemetry is used. Audio stays on this device.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(30.dp))
        }
    }
}

@Composable
private fun BrandTitle() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(Color(0xFFEA5B47)), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Rounded.GraphicEq,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Text("Patchline", fontWeight = FontWeight.Bold)
    }
}

private fun formatId(value: Int?): String = value?.let { "%04x".format(it and 0xffff) } ?: "?"

private fun formatDuration(milliseconds: Long): String {
    val totalSeconds = (milliseconds / 1_000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3_600
    val minutes = (totalSeconds % 3_600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%02d:%02d".format(minutes, seconds)
}
