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
        outputFile.parentFile?.mkdirs()

        var lastError: Exception? = null
        val distinctConfigurations = configurations.distinctBy { Triple(it.sampleRate, it.channels, it.pcmBits) }
        for (configuration in distinctConfigurations) {
            val audioRecord =
                try {
                    buildAudioRecord(device, configuration)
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
                    WavFileWriter(outputFile, configuration.sampleRate, configuration.channels)
                } catch (error: Exception) {
                    audioRecord.release()
                    return Result.failure(error)
                }

            try {
                audioRecord.startRecording()
                val routedDevice = audioRecord.routedDevice
                if (configuration.source == RecordingSource.USB_DEVICE &&
                    routedDevice != null && !routedDevice.isUsbType()
                ) {
                    throw IllegalStateException(
                        "Android routed this input to ${routedDevice.productName}, not the USB device.",
                    )
                }
                val session = Session(audioRecord, writer, outputFile, configuration)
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
        session.stopRequested.set(true)
        runCatching { session.audioRecord.stop() }
        session.thread.join(STOP_JOIN_TIMEOUT_MS)
        if (session.thread.isAlive) {
            session.audioRecord.release()
        }
        activeSession = null
        return session.result
    }

    @Synchronized
    fun release() {
        if (activeSession != null) stop()
    }

    @SuppressLint("MissingPermission")
    private fun buildAudioRecord(
        device: ExternalAudioDevice?,
        configuration: RecordingConfiguration,
    ): AudioRecord {
        val minBuffer =
            AudioRecord.getMinBufferSize(
                configuration.sampleRate,
                if (configuration.channels == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
        require(minBuffer > 0) { "The requested sample rate is not supported by Android." }
        val bufferSize = maxOf(minBuffer * 2, configuration.sampleRate * configuration.channels / 5)
        val preferredAudioDevice =
            device?.androidAudioDeviceId?.let { id ->
                audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.id == id }
            }
        val sources = listOf(MediaRecorder.AudioSource.UNPROCESSED, MediaRecorder.AudioSource.DEFAULT)
        var lastError: Exception? = null
        for (source in sources) {
            try {
                val record =
                    AudioRecord.Builder()
                        .setAudioSource(source)
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setSampleRate(configuration.sampleRate)
                                .setChannelMask(
                                    if (configuration.channels == 1) {
                                        AudioFormat.CHANNEL_IN_MONO
                                    } else {
                                        AudioFormat.CHANNEL_IN_STEREO
                                    },
                                )
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .build(),
                        )
                        .setBufferSizeInBytes(bufferSize)
                        .build()
                if (preferredAudioDevice != null) record.preferredDevice = preferredAudioDevice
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
    ) {
        val stopRequested = AtomicBoolean(false)
        var result: RecordingResult? = null
        val finished = CountDownLatch(1)
        val thread = Thread(::capture, "PatchlineAudioCapture")
        private val routeLossMessage = AtomicReference<String?>(null)
        private val routingListener =
            AudioRouting.OnRoutingChangedListener { routing ->
                if (configuration.source == RecordingSource.USB_DEVICE) {
                    val routedDevice = routing.routedDevice
                    if (routedDevice != null && !routedDevice.isUsbType()) {
                        interrupt(
                            "Android changed the USB input route to ${routedDevice.productName}. The partial WAV was preserved.",
                        )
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
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val buffer = ByteArray(16 * 1024)
            val startTime = System.nanoTime()
            var lastLevel = 0f
            var interruptedMessage: String? = null
            try {
                while (!stopRequested.get()) {
                    val read = audioRecord.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    when {
                        read > 0 -> {
                            writer.write(buffer, read)
                            val level = levelFromPcm16(buffer, read)
                            lastLevel = (lastLevel * 0.72f + level * 0.28f).coerceIn(0f, 1f)
                            _progress.value =
                                RecordingProgress(
                                    elapsedMs = (System.nanoTime() - startTime) / 1_000_000L,
                                    level = lastLevel,
                                )
                        }
                        read == AudioRecord.ERROR_DEAD_OBJECT -> {
                            interruptedMessage = "The USB audio device disconnected. The partial WAV was preserved."
                            break
                        }
                        read < 0 -> {
                            interruptedMessage = "Android stopped delivering audio. The partial WAV was preserved."
                            break
                        }
                    }
                }
            } catch (error: Exception) {
                interruptedMessage = "Recording was interrupted: ${error.message ?: "unknown audio error"}."
            } finally {
                audioRecord.removeOnRoutingChangedListener(routingListener)
                writer.close()
                audioRecord.release()
                val elapsedMs = (System.nanoTime() - startTime) / 1_000_000L
                val errorMessage = routeLossMessage.get() ?: interruptedMessage
                result =
                    RecordingResult(
                        file = file,
                        durationMs = elapsedMs,
                        configuration = configuration,
                        routedDeviceName = audioRecord.routedDevice?.productName?.toString(),
                        completedNormally = errorMessage == null,
                        errorMessage = errorMessage,
                    )
                finished.countDown()
            }
        }
    }

    private companion object {
        const val STOP_JOIN_TIMEOUT_MS = 2_000L
    }
}

private fun AudioDeviceInfo.isUsbType(): Boolean =
    type == AudioDeviceInfo.TYPE_USB_DEVICE ||
        type == AudioDeviceInfo.TYPE_USB_HEADSET ||
        type == AudioDeviceInfo.TYPE_USB_ACCESSORY
