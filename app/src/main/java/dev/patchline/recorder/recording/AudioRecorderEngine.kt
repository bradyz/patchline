package dev.patchline.recorder.recording

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRouting
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import dev.patchline.recorder.data.ExternalAudioDevice
import dev.patchline.recorder.data.RecordingConfiguration
import dev.patchline.recorder.data.RecordingProgress
import dev.patchline.recorder.data.RecordingResult
import dev.patchline.recorder.data.RecordingSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class AudioRecorderEngine(
    private val context: Context,
    private val audioManager: AudioManager,
) {
    private val _progress = MutableStateFlow(RecordingProgress())
    val progress: StateFlow<RecordingProgress> = _progress.asStateFlow()
    private val routingHandler = Handler(Looper.getMainLooper())
    private var activeSession: Session? = null

    /** Called on the capture thread when a take ends without [stop] being asked for. */
    @Volatile
    var onSessionEnded: ((RecordingResult) -> Unit)? = null

    @Synchronized
    fun start(
        outputFile: File,
        device: ExternalAudioDevice?,
        configurations: List<RecordingConfiguration>,
    ): Result<RecordingConfiguration> {
        if (activeSession != null) return Result.failure(IllegalStateException("Already recording"))
        if (configurations.isEmpty()) {
            return Result.failure(
                IllegalArgumentException("No recording configuration was supplied."),
            )
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return Result.failure(SecurityException("Microphone permission is not granted."))
        }
        val preferredAudioDevice =
            device?.androidAudioDeviceId?.let { id ->
                audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.id == id }
            }
        if (device != null && preferredAudioDevice == null) {
            return Result.failure(
                IllegalStateException(
                    "Android no longer lists ${device.displayName} as an input. Reconnect it and try again.",
                ),
            )
        }
        outputFile.parentFile?.mkdirs()

        var lastError: Exception? = null
        val distinctConfigurations =
            configurations
                .distinctBy { Triple(it.sampleRate, it.channels, it.pcmBits) }
                .filter { it.pcmBits == 16 || (it.pcmBits == 24 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) }
        for (configuration in distinctConfigurations) {
            val audioRecord =
                try {
                    buildAudioRecord(preferredAudioDevice, configuration)
                } catch (error: Exception) {
                    lastError = error
                    continue
                }
            if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                audioRecord.release()
                lastError = IllegalStateException("Android rejected ${configuration.shortLabel}.")
                continue
            }

            val writer =
                try {
                    WavFileWriter(outputFile, configuration.sampleRate, configuration.channels, configuration.pcmBits)
                } catch (error: Exception) {
                    audioRecord.release()
                    return Result.failure(error)
                }

            try {
                audioRecord.startRecording()
                check(audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    "Android did not start capturing ${configuration.shortLabel}."
                }
                routeMismatch(audioRecord.routedDevice, preferredAudioDevice)?.let { throw IllegalStateException(it) }
                val session = Session(audioRecord, writer, outputFile, configuration, preferredAudioDevice)
                session.registerRoutingListener()
                activeSession = session
                _progress.value = RecordingProgress()
                session.thread.start()
                return Result.success(configuration)
            } catch (error: Exception) {
                runCatching { audioRecord.stop() }
                audioRecord.release()
                runCatching { writer.close() }
                lastError = error
            }
        }

        return Result.failure(
            IllegalStateException(
                "Could not open a compatible audio input: ${lastError?.message ?: "no configuration was accepted"}",
                lastError,
            ),
        )
    }

    @Synchronized
    fun stop(): RecordingResult? {
        val session = activeSession ?: return null
        session.userStopped.set(true)
        session.stopRequested.set(true)
        runCatching { session.audioRecord.stop() }
        // The capture thread owns release(); releasing here while it is inside read() can crash in native code.
        val finished = session.finished.await(STOP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        activeSession = null
        return if (finished) session.result else null
    }

    @Synchronized
    fun release() {
        if (activeSession != null) stop()
    }

    @SuppressLint("MissingPermission")
    private fun buildAudioRecord(
        preferredAudioDevice: AudioDeviceInfo?,
        configuration: RecordingConfiguration,
    ): AudioRecord {
        val channelMask = if (configuration.channels == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO
        val encoding = if (configuration.pcmBits == 24) AudioFormat.ENCODING_PCM_24BIT_PACKED else AudioFormat.ENCODING_PCM_16BIT
        val minBuffer = AudioRecord.getMinBufferSize(configuration.sampleRate, channelMask, encoding)
        require(minBuffer > 0) { "Android does not support ${configuration.shortLabel}." }
        // Two seconds of headroom, so a slow flash write does not overrun the capture buffer.
        val bytesPerSecond = configuration.sampleRate * configuration.channels * configuration.pcmBits / 8
        val bufferSize = maxOf(minBuffer * 2, bytesPerSecond * 2)
        // VOICE_RECOGNITION must have no AGC or noise suppression by default (Android CDD), so it is the raw fallback.
        val unprocessedSupported =
            audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED).toBoolean()
        val sources =
            if (unprocessedSupported) {
                listOf(MediaRecorder.AudioSource.UNPROCESSED, MediaRecorder.AudioSource.VOICE_RECOGNITION)
            } else {
                listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.DEFAULT)
            }
        var lastError: Exception? = null
        for (source in sources) {
            try {
                val record =
                    AudioRecord.Builder()
                        .setAudioSource(source)
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setSampleRate(configuration.sampleRate)
                                .setChannelMask(channelMask)
                                .setEncoding(encoding)
                                .build(),
                        )
                        .setBufferSizeInBytes(bufferSize)
                        .build()
                if (preferredAudioDevice != null && !record.setPreferredDevice(preferredAudioDevice)) {
                    record.release()
                    error("Android refused to route recording to ${preferredAudioDevice.productName}.")
                }
                return record
            } catch (error: Exception) {
                lastError = error
            }
        }
        throw lastError ?: IllegalStateException("No AudioRecord source was available")
    }

    private inner class Session(
        val audioRecord: AudioRecord,
        val writer: WavFileWriter,
        val file: File,
        val configuration: RecordingConfiguration,
        val preferredDevice: AudioDeviceInfo?,
    ) {
        val stopRequested = AtomicBoolean(false)
        val userStopped = AtomicBoolean(false)

        @Volatile
        var result: RecordingResult? = null
        val finished = CountDownLatch(1)
        val thread = Thread(::capture, "PatchlineAudioCapture")
        private val routeLossMessage = AtomicReference<String?>(null)
        private val routingListener =
            AudioRouting.OnRoutingChangedListener { routing ->
                if (configuration.source == RecordingSource.USB_DEVICE) {
                    routeMismatch(routing.routedDevice, preferredDevice)?.let { message ->
                        interrupt("$message The partial WAV was preserved.")
                    }
                }
            }

        fun registerRoutingListener() {
            audioRecord.addOnRoutingChangedListener(routingListener, routingHandler)
        }

        private fun interrupt(message: String) {
            if (routeLossMessage.compareAndSet(null, message)) {
                stopRequested.set(true)
                runCatching { audioRecord.stop() }
            }
        }

        private fun capture() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val frameBytes = configuration.channels * configuration.pcmBits / 8
            // About 20 ms per read, always a whole number of frames.
            val buffer = ByteArray(frameBytes * maxOf(configuration.sampleRate / 50, 256))
            val startTime = System.nanoTime()
            var lastSync = startTime
            var lastLevel = 0f
            var routeChecked = false
            var interruptedMessage: String? = null
            try {
                while (!stopRequested.get()) {
                    val read = audioRecord.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    if (read == AudioRecord.ERROR_DEAD_OBJECT) {
                        interruptedMessage = "The USB audio device disconnected. The partial WAV was preserved."
                        break
                    }
                    if (read < 0) {
                        interruptedMessage = "Android stopped delivering audio. The partial WAV was preserved."
                        break
                    }
                    if (read == 0) continue
                    writer.write(buffer, read)
                    if (!routeChecked) {
                        // routedDevice is reliable only once audio flows, so verify it on the first buffer.
                        routeChecked = true
                        val mismatch = routeMismatch(audioRecord.routedDevice, preferredDevice)
                        if (mismatch != null) {
                            interruptedMessage = "$mismatch The take was stopped."
                            break
                        }
                    }
                    val level = levelFromPcm(buffer, read, configuration.pcmBits)
                    lastLevel = (lastLevel * 0.72f + level * 0.28f).coerceIn(0f, 1f)
                    _progress.value = RecordingProgress(elapsedMs = writer.durationMs, level = lastLevel)
                    val now = System.nanoTime()
                    if (now - lastSync >= SYNC_INTERVAL_NS) {
                        lastSync = now
                        writer.sync()
                        if (writer.dataBytes >= MAX_WAV_DATA_BYTES) {
                            interruptedMessage = "The take reached the 4 GB WAV limit and was stopped. Start a new take to continue."
                            break
                        }
                        if (file.usableSpace < MIN_FREE_BYTES) {
                            interruptedMessage = "Storage is almost full, so the take was stopped and preserved."
                            break
                        }
                    }
                }
            } catch (error: Exception) {
                interruptedMessage = "Recording was interrupted: ${error.message ?: "unknown audio error"}. The partial WAV was preserved."
            } finally {
                val routedName = runCatching { audioRecord.routedDevice?.productName?.toString() }.getOrNull()
                runCatching { audioRecord.removeOnRoutingChangedListener(routingListener) }
                runCatching { audioRecord.stop() }
                runCatching { audioRecord.release() }
                val closeError = runCatching { writer.close() }.exceptionOrNull()
                val errorMessage =
                    routeLossMessage.get()
                        ?: interruptedMessage
                        ?: closeError?.let { "The end of the take could not be written: ${it.message}" }
                val sessionResult =
                    RecordingResult(
                        file = file,
                        durationMs = writer.durationMs,
                        configuration = configuration,
                        routedDeviceName = routedName,
                        completedNormally = errorMessage == null,
                        errorMessage = errorMessage,
                    )
                result = sessionResult
                finished.countDown()
                if (!userStopped.get()) runCatching { onSessionEnded?.invoke(sessionResult) }
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
        const val SYNC_INTERVAL_NS = 2_000_000_000L
        const val MAX_WAV_DATA_BYTES = 4_000_000_000L
        const val MIN_FREE_BYTES = 64L * 1024 * 1024
    }
}

/** Returns a message when Android routed capture somewhere other than the chosen input, or null when it matches or is not known yet. */
private fun routeMismatch(
    routedDevice: AudioDeviceInfo?,
    preferredDevice: AudioDeviceInfo?,
): String? {
    if (routedDevice == null || preferredDevice == null || routedDevice.id == preferredDevice.id) return null
    return "Android recorded from ${routedDevice.productName} instead of ${preferredDevice.productName}."
}
