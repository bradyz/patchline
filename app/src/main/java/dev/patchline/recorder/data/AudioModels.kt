package dev.patchline.recorder.data

enum class RecordingSource {
    AUTOMATIC,
    USB_DEVICE,
    PHONE_MIC,
}

enum class RecordingNameFormat(
    val title: String,
    val subtitle: String,
) {
    DATE_TIME("Date and time", "2026-09-03_18-42-15"),
    SEQUENTIAL("Recording number", "Recording 1, Recording 2, Recording 3"),
    DATE("Recording + date", "Recording 2026-09-03"),
}

enum class SavePreset(
    val title: String,
    val subtitle: String,
    val bitrate: Int?,
    val extension: String,
    val mimeType: String,
) {
    COMPACT("Compact", "Opus · approximately 128 kbps", 128_000, "opus", "audio/ogg"),
    HIGH_QUALITY("High quality", "Opus · approximately 192 kbps", 192_000, "opus", "audio/ogg"),
    ORIGINAL("Original", "Lossless WAV", null, "wav", "audio/wav"),
}

data class RecordingConfiguration(
    val sampleRate: Int = 44_100,
    val channels: Int = 2,
    val pcmBits: Int = 16,
    val source: RecordingSource = RecordingSource.USB_DEVICE,
    val savePreset: SavePreset = SavePreset.COMPACT,
    val isAssumed: Boolean = false,
) {
    val channelLabel: String get() = if (channels == 1) "Mono" else "Stereo"
    val shortLabel: String get() = "$sampleRate Hz · $pcmBits-bit · $channelLabel"
}

data class DeviceProfile(
    val key: String,
    val name: String,
    val manufacturer: String,
    val category: String,
    val recommended: RecordingConfiguration,
    val notes: List<String>,
)

data class UsbInterfaceSummary(
    val id: Int,
    val interfaceClass: Int,
    val subclass: Int,
    val protocol: Int,
)

data class ExternalAudioDevice(
    val stableId: String,
    val manufacturer: String,
    val productName: String,
    val vendorId: Int? = null,
    val productId: Int? = null,
    val usbClass: Int? = null,
    val usbInterfaces: List<UsbInterfaceSummary> = emptyList(),
    val usbPermissionGranted: Boolean = true,
    val androidAudioDeviceId: Int? = null,
    val androidAudioDeviceType: Int? = null,
    val supportedSampleRates: List<Int> = emptyList(),
    val supportedChannelCounts: List<Int> = emptyList(),
    val supportedEncodings: List<Int> = emptyList(),
    val profile: DeviceProfile? = null,
) {
    val displayName: String
        get() = productName.ifBlank { manufacturer.ifBlank { "USB audio device" } }

    val isUsbBacked: Boolean get() = vendorId != null || androidAudioDeviceId != null

    val hasDetectedCapabilities: Boolean
        get() = supportedSampleRates.isNotEmpty() || supportedChannelCounts.isNotEmpty()
}

data class AndroidAudioInputSummary(
    val id: Int,
    val type: Int,
    val productName: String,
    val address: String,
    val sampleRates: List<Int>,
    val channelCounts: List<Int>,
    val encodings: List<Int> = emptyList(),
)

data class DeviceInventory(
    val devices: List<ExternalAudioDevice> = emptyList(),
    val audioInputs: List<AndroidAudioInputSummary> = emptyList(),
    val refreshedAt: Long = 0L,
)

data class RecordingResult(
    val file: java.io.File,
    val durationMs: Long,
    val configuration: RecordingConfiguration,
    val routedDeviceName: String?,
    val completedNormally: Boolean,
    val errorMessage: String? = null,
)

data class RecordingProgress(
    val elapsedMs: Long = 0L,
    val level: Float = 0f,
)
