package dev.patchline.recorder

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.patchline.recorder.data.DeviceInventory
import dev.patchline.recorder.data.ExternalAudioDevice
import dev.patchline.recorder.data.RecordingConfiguration
import dev.patchline.recorder.data.RecordingNameFormat
import dev.patchline.recorder.data.RecordingProgress
import dev.patchline.recorder.data.RecordingResult
import dev.patchline.recorder.data.RecordingSource
import dev.patchline.recorder.data.SavePreset
import dev.patchline.recorder.device.RecordingConfigurationNegotiator
import dev.patchline.recorder.device.UsbAudioDeviceManager
import dev.patchline.recorder.recording.AudioPlaybackController
import dev.patchline.recorder.recording.AudioRecorderEngine
import dev.patchline.recorder.recording.RecordingNaming
import dev.patchline.recorder.recording.RecordingService
import dev.patchline.recorder.recording.WavFileReader
import dev.patchline.recorder.recording.WavFileWriter
import dev.patchline.recorder.recording.WavInfo
import dev.patchline.recorder.storage.LibraryRecording
import dev.patchline.recorder.storage.RecordingLibrary
import dev.patchline.recorder.storage.RecordingStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class AppScreen { READY, RECORDING, REVIEW, RECORDINGS, SETTINGS, DIAGNOSTICS }

data class ReviewUiState(
    val sourceFile: File,
    val durationMs: Long,
    val configuration: RecordingConfiguration,
    val name: String,
    val preset: SavePreset,
    val keepOriginal: Boolean,
    val warning: String? = null,
)

data class PatchlineUiState(
    val screen: AppScreen = AppScreen.READY,
    val screenStack: List<AppScreen> = emptyList(),
    val inventory: DeviceInventory = DeviceInventory(),
    val selectedDeviceId: String? = null,
    val sourcePreference: RecordingSource = RecordingSource.AUTOMATIC,
    val defaultNameFormat: RecordingNameFormat = RecordingNameFormat.DATE_TIME,
    val configuration: RecordingConfiguration = RecordingConfiguration(source = RecordingSource.PHONE_MIC),
    val progress: RecordingProgress = RecordingProgress(),
    val review: ReviewUiState? = null,
    val playbackPositionMs: Int = 0,
    val playbackDurationMs: Int = 0,
    val playbackIsPlaying: Boolean = false,
    val activeRecordingUri: String? = null,
    val recordings: List<LibraryRecording> = emptyList(),
    val deletingRecordingUri: String? = null,
    val isSaving: Boolean = false,
    val message: String? = null,
    val saveError: String? = null,
    val pendingRecovery: File? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val deviceManager = UsbAudioDeviceManager(application)
    private val storage = RecordingStorage(application)
    private val recordingLibrary = RecordingLibrary(application)
    private val recorder = AudioRecorderEngine(application, application.getSystemService(AudioManager::class.java))
    private val playback = AudioPlaybackController(application)
    private val _uiState =
        MutableStateFlow(
            PatchlineUiState(
                sourcePreference = readSourcePreference(),
                defaultNameFormat = readNameFormat(),
                configuration = phoneConfiguration(),
            ),
        )
    val uiState: StateFlow<PatchlineUiState> = _uiState.asStateFlow()

    init {
        playback.onStateChanged = { playbackState ->
            _uiState.update {
                it.copy(
                    playbackPositionMs = playbackState.positionMs,
                    playbackIsPlaying = playbackState.isPlaying,
                    playbackDurationMs = playbackState.durationMs,
                )
            }
        }
        recorder.onSessionEnded = {
            viewModelScope.launch(Dispatchers.Main) { stopRecording() }
        }
        deviceManager.start()
        refreshRecordings()
        viewModelScope.launch {
            deviceManager.inventory.collectLatest { inventory ->
                val previousState = _uiState.value
                val selectedId = previousState.selectedDeviceId
                val selected =
                    inventory.devices.firstOrNull { it.stableId == selectedId }
                        ?: inventory.devices.firstOrNull()
                val usbRecordingWasActive =
                    previousState.screen == AppScreen.RECORDING &&
                        previousState.configuration.source == RecordingSource.USB_DEVICE
                val selectedDeviceWasRemoved =
                    usbRecordingWasActive &&
                        if (selectedId == null) inventory.devices.isEmpty() else inventory.devices.none { it.stableId == selectedId }
                val disconnectedDeviceName =
                    previousState.inventory.devices.firstOrNull { it.stableId == selectedId }?.displayName
                _uiState.update {
                    it.copy(
                        inventory = inventory,
                        selectedDeviceId = selected?.stableId,
                        configuration =
                            if (previousState.screen == AppScreen.RECORDING) {
                                it.configuration
                            } else {
                                selected?.let(::suggestedConfiguration) ?: phoneConfiguration()
                            },
                    )
                }
                if (selectedDeviceWasRemoved) {
                    stopRecording(disconnectedDeviceName = disconnectedDeviceName)
                }
            }
        }
        viewModelScope.launch {
            recorder.progress.collectLatest { progress ->
                _uiState.update { it.copy(progress = progress) }
            }
        }
        viewModelScope.launch(Dispatchers.IO) { findRecovery() }
        viewModelScope.launch {
            while (isActive) {
                delay(200)
                when (_uiState.value.screen) {
                    AppScreen.RECORDING ->
                        recorder.progress.value.let { progress ->
                            _uiState.update { it.copy(progress = progress) }
                        }
                    AppScreen.REVIEW -> playback.refreshPosition()
                    else -> Unit
                }
            }
        }
    }

    fun selectedDevice(): ExternalAudioDevice? =
        _uiState.value.inventory.devices.firstOrNull { it.stableId == _uiState.value.selectedDeviceId }

    fun selectDevice(id: String) {
        val device = _uiState.value.inventory.devices.firstOrNull { it.stableId == id } ?: return
        _uiState.update {
            it.copy(
                selectedDeviceId = id,
                configuration = suggestedConfiguration(device),
                message = null,
            )
        }
    }

    fun startRecording() {
        val state = _uiState.value
        val device = selectedDevice()
        val source =
            when {
                state.sourcePreference == RecordingSource.PHONE_MIC -> RecordingSource.PHONE_MIC
                device != null -> RecordingSource.USB_DEVICE
                else -> RecordingSource.PHONE_MIC
            }
        if (source == RecordingSource.USB_DEVICE && device != null && !device.usbPermissionGranted) {
            if (!deviceManager.requestPermission(device)) {
                _uiState.update {
                    it.copy(message = "Allow Patchline to use the USB device, then tap Record again.")
                }
                return
            }
        }

        val configurations =
            if (source == RecordingSource.USB_DEVICE) {
                RecordingConfigurationNegotiator.candidates(device!!)
            } else {
                listOf(phoneConfiguration())
            }
        viewModelScope.launch(Dispatchers.IO) {
            val file = storage.createTemporaryWav()
            val result =
                recorder.start(
                    file,
                    if (source == RecordingSource.USB_DEVICE) device else null,
                    configurations,
                )
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = { acceptedConfiguration ->
                        val backgroundWarning =
                            runCatching { RecordingService.start(getApplication()) }
                                .exceptionOrNull()
                                ?.let { "Recording may stop if the screen turns off: ${it.message}" }
                        _uiState.update {
                            it.copy(
                                screen = AppScreen.RECORDING,
                                configuration = acceptedConfiguration,
                                progress = RecordingProgress(),
                                message = backgroundWarning,
                                saveError = null,
                            )
                        }
                    },
                    onFailure = { error ->
                        file.delete()
                        _uiState.update {
                            it.copy(message = error.message ?: "Could not start recording.")
                        }
                    },
                )
            }
        }
    }

    fun stopRecording(disconnectedDeviceName: String? = null) {
        if (_uiState.value.screen != AppScreen.RECORDING) return
        viewModelScope.launch(Dispatchers.IO) {
            val result = recorder.stop()
            RecordingService.stop(getApplication())
            withContext(Dispatchers.Main) {
                if (result == null) {
                    _uiState.update {
                        it.copy(
                            screen = AppScreen.READY,
                            message = "The recording could not be finalized.",
                        )
                    }
                } else {
                    showReview(
                        result,
                        disconnectedDeviceName?.let {
                            "$it disconnected. This partial recording was preserved."
                        } ?: result.errorMessage,
                    )
                }
            }
        }
    }

    fun updateReviewName(name: String) =
        _uiState.update {
            it.copy(review = it.review?.copy(name = name))
        }

    fun choosePreset(preset: SavePreset) {
        preferences.edit().putString(KEY_PRESET, preset.name).apply()
        _uiState.update { it.copy(review = it.review?.copy(preset = preset)) }
    }

    fun defaultSavePreset(): SavePreset = readPreset()

    fun defaultNameFormat(): RecordingNameFormat = readNameFormat()

    fun chooseNameFormat(format: RecordingNameFormat) {
        preferences.edit().putString(KEY_NAME_FORMAT, format.name).apply()
        _uiState.update { it.copy(defaultNameFormat = format) }
    }

    fun keepOriginalDefault(): Boolean = preferences.getBoolean(KEY_KEEP_ORIGINAL, false)

    fun setKeepOriginalDefault(keep: Boolean) {
        preferences.edit().putBoolean(KEY_KEEP_ORIGINAL, keep).apply()
    }

    fun setKeepOriginal(keep: Boolean) {
        preferences.edit().putBoolean(KEY_KEEP_ORIGINAL, keep).apply()
        _uiState.update { it.copy(review = it.review?.copy(keepOriginal = keep)) }
    }

    fun saveReview() {
        val review = _uiState.value.review ?: return
        if (_uiState.value.isSaving) return
        _uiState.update { it.copy(isSaving = true, saveError = null) }
        playback.release()
        viewModelScope.launch(Dispatchers.IO) {
            val result =
                storage.save(
                    review.sourceFile,
                    review.name,
                    review.preset,
                    review.keepOriginal,
                    durationMs = review.durationMs,
                )
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = { saved ->
                        recordingLibrary.register(saved, review.durationMs)
                        _uiState.update {
                            it.copy(
                                screen = AppScreen.READY,
                                review = null,
                                isSaving = false,
                                pendingRecovery = null,
                                message = "Saved to Music/Patchline as ${saved.filename}.",
                            )
                        }
                        refreshRecordings()
                    },
                    onFailure = { error ->
                        _uiState.update {
                            it.copy(
                                isSaving = false,
                                saveError = error.message ?: "The recording was not saved. The original WAV is safe.",
                            )
                        }
                    },
                )
            }
        }
    }

    fun discardReview() {
        val file = _uiState.value.review?.sourceFile ?: _uiState.value.pendingRecovery ?: return
        playback.release()
        storage.deleteTemporary(file)
        _uiState.update { it.copy(screen = AppScreen.READY, review = null, pendingRecovery = null, message = null) }
    }

    fun reviewRecovery() {
        val file = _uiState.value.pendingRecovery ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                WavFileWriter.repairHeader(file)
                val info = WavFileReader.readInfo(file)
                withContext(Dispatchers.Main) {
                    showReview(
                        RecordingResult(
                            file = file,
                            durationMs = info.durationMs,
                            configuration = configurationFromWav(info),
                            routedDeviceName = null,
                            completedNormally = false,
                            errorMessage = "Recovered an unsaved WAV from an earlier session.",
                        ),
                        "Recovered an unsaved WAV from an earlier session.",
                    )
                }
            } catch (error: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(message = "The pending recording could not be opened: ${error.message}") }
                }
            }
        }
    }

    fun playPause() = playback.toggle()

    fun seekPlayback(positionMs: Int) = playback.seekTo(positionMs)

    fun playRecording(recording: LibraryRecording) {
        val state = _uiState.value
        try {
            if (state.activeRecordingUri == recording.uri &&
                state.playbackPositionMs < state.playbackDurationMs
            ) {
                playback.toggle()
            } else {
                playback.prepare(Uri.parse(recording.uri))
                _uiState.update { it.copy(activeRecordingUri = recording.uri) }
                playback.toggle()
            }
        } catch (error: Exception) {
            _uiState.update { it.copy(message = error.message ?: "This recording could not be played.") }
        }
    }

    fun refreshRecordings() {
        viewModelScope.launch {
            val recordings = recordingLibrary.list()
            _uiState.update { it.copy(recordings = recordings) }
        }
    }

    fun openRecordings() {
        refreshRecordings()
        openSection(AppScreen.RECORDINGS)
    }

    fun deleteRecording(recording: LibraryRecording) {
        if (_uiState.value.deletingRecordingUri != null) return
        if (_uiState.value.activeRecordingUri == recording.uri) playback.release()
        _uiState.update {
            it.copy(
                deletingRecordingUri = recording.uri,
                activeRecordingUri = it.activeRecordingUri.takeUnless { uri -> uri == recording.uri },
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val result = recordingLibrary.delete(recording)
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = {
                        _uiState.update {
                            it.copy(
                                deletingRecordingUri = null,
                                message = "Deleted ${recording.displayName}.",
                            )
                        }
                        refreshRecordings()
                    },
                    onFailure = { error ->
                        _uiState.update {
                            it.copy(
                                deletingRecordingUri = null,
                                message = error.message ?: "This recording could not be deleted.",
                            )
                        }
                    },
                )
            }
        }
    }

    fun openSettings() = openSection(AppScreen.SETTINGS)

    fun openDiagnostics() = openSection(AppScreen.DIAGNOSTICS)

    fun handleBack() {
        if (_uiState.value.screen == AppScreen.RECORDING) {
            stopRecording()
        } else {
            goBack()
        }
    }

    fun goBack() {
        playback.release()
        _uiState.update { state ->
            val previousScreen = state.screenStack.lastOrNull() ?: AppScreen.READY
            state.copy(
                screen = previousScreen,
                screenStack = state.screenStack.dropLast(1),
                activeRecordingUri = null,
                message = null,
            )
        }
    }

    fun setSource(source: RecordingSource) {
        preferences.edit().putString(KEY_SOURCE, source.name).apply()
        _uiState.update { it.copy(sourcePreference = source, message = null) }
    }

    fun copyDiagnostics() {
        val clipboard = getApplication<Application>().getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("Patchline diagnostics", deviceManager.diagnosticsText()))
        _uiState.update { it.copy(message = "Diagnostics copied to the clipboard.") }
    }

    fun diagnosticsText(): String = deviceManager.diagnosticsText()

    override fun onCleared() {
        playback.release()
        recorder.release()
        RecordingService.stop(getApplication())
        deviceManager.stop()
        super.onCleared()
    }

    private fun showReview(
        result: RecordingResult,
        warning: String?,
    ) {
        val preset = readPreset()
        val playbackError = runCatching { playback.prepare(result.file) }.exceptionOrNull()
        val reviewWarning =
            listOfNotNull(warning, playbackError?.let { "Playback is unavailable for this take: ${it.message}" })
                .joinToString(" ")
                .ifBlank { null }
        _uiState.update {
            it.copy(
                screen = AppScreen.REVIEW,
                review =
                    ReviewUiState(
                        sourceFile = result.file,
                        durationMs = result.durationMs,
                        configuration = result.configuration,
                        name =
                            RecordingNaming.generate(
                                format = readNameFormat(),
                                timestamp = System.currentTimeMillis(),
                                existingNames = _uiState.value.recordings.map { it.displayName },
                            ),
                        preset = preset,
                        keepOriginal = preferences.getBoolean(KEY_KEEP_ORIGINAL, false),
                        warning = reviewWarning,
                    ),
                playbackPositionMs = 0,
                playbackIsPlaying = false,
                playbackDurationMs = result.durationMs.toInt(),
                activeRecordingUri = null,
                progress = RecordingProgress(),
                message = null,
            )
        }
    }

    private fun openSection(screen: AppScreen) {
        _uiState.update { state ->
            if (state.screen == screen) {
                state
            } else {
                state.copy(
                    screen = screen,
                    screenStack = state.screenStack + state.screen,
                    message = null,
                )
            }
        }
    }

    private suspend fun findRecovery() {
        val file = storage.latestTemporaryWav() ?: return
        withContext(Dispatchers.Main) { _uiState.update { it.copy(pendingRecovery = file) } }
    }

    private fun suggestedConfiguration(device: ExternalAudioDevice): RecordingConfiguration =
        RecordingConfigurationNegotiator.candidates(device).firstOrNull()
            ?: RecordingConfiguration(source = RecordingSource.USB_DEVICE, isAssumed = true)

    private fun phoneConfiguration() =
        RecordingConfiguration(
            sampleRate = 48_000,
            channels = 1,
            source = RecordingSource.PHONE_MIC,
            isAssumed = true,
        )

    private fun configurationFromWav(info: WavInfo) =
        RecordingConfiguration(
            sampleRate = info.sampleRate,
            channels = info.channels,
            pcmBits = info.bitsPerSample,
            source = RecordingSource.USB_DEVICE,
        )

    private fun readSourcePreference(): RecordingSource =
        runCatching {
            RecordingSource.valueOf(preferences.getString(KEY_SOURCE, RecordingSource.AUTOMATIC.name).orEmpty())
        }.getOrDefault(RecordingSource.AUTOMATIC)

    private fun readPreset(): SavePreset =
        runCatching {
            SavePreset.valueOf(preferences.getString(KEY_PRESET, SavePreset.ORIGINAL.name).orEmpty())
        }.getOrDefault(SavePreset.ORIGINAL)

    private fun readNameFormat(): RecordingNameFormat =
        runCatching {
            RecordingNameFormat.valueOf(
                preferences.getString(KEY_NAME_FORMAT, RecordingNameFormat.DATE_TIME.name).orEmpty(),
            )
        }.getOrDefault(RecordingNameFormat.DATE_TIME)

    private companion object {
        const val PREFERENCES_NAME = "patchline-preferences"
        const val KEY_SOURCE = "recording-source"
        const val KEY_PRESET = "default-save-preset"
        const val KEY_NAME_FORMAT = "recording-name-format"
        const val KEY_KEEP_ORIGINAL = "keep-original"
    }
}
