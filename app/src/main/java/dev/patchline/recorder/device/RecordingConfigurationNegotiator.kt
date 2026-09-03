package dev.patchline.recorder.device

import dev.patchline.recorder.data.ExternalAudioDevice
import dev.patchline.recorder.data.RecordingConfiguration
import dev.patchline.recorder.data.RecordingSource

/**
 * Builds a small, ordered set of configurations to try for an Android-visible USB input.
 *
 * A device profile can express a tested preference, but runtime capabilities always win when
 * they are available. Unknown devices are still usable: when Android exposes no capabilities we
 * try conservative PCM defaults and let AudioRecord decide which one it can initialize.
 */
object RecordingConfigurationNegotiator {
    private val commonSampleRates = listOf(44_100, 48_000, 32_000, 88_200, 96_000)

    fun candidates(device: ExternalAudioDevice): List<RecordingConfiguration> {
        val profileConfiguration = device.profile?.recommended
        val detectedRates = device.supportedSampleRates.filter { it > 0 }.distinct()
        val detectedChannels = device.supportedChannelCounts.filter { it in 1..2 }.distinct()
        val sampleRates = orderedSampleRates(profileConfiguration?.sampleRate, detectedRates)
        val channels = orderedChannels(profileConfiguration?.channels, detectedChannels)
        val isAssumed = profileConfiguration == null && (detectedRates.isEmpty() || detectedChannels.isEmpty())
        val baseConfiguration = profileConfiguration ?: RecordingConfiguration()
        val result = mutableListOf<RecordingConfiguration>()

        fun add(
            sampleRate: Int,
            channelCount: Int,
        ) {
            if (sampleRate <= 0 || channelCount !in 1..2) return
            result +=
                baseConfiguration.copy(
                    sampleRate = sampleRate,
                    channels = channelCount,
                    source = RecordingSource.USB_DEVICE,
                    isAssumed = isAssumed,
                )
        }

        if (profileConfiguration != null &&
            (detectedRates.isEmpty() || profileConfiguration.sampleRate in detectedRates) &&
            (detectedChannels.isEmpty() || profileConfiguration.channels in detectedChannels)
        ) {
            add(profileConfiguration.sampleRate, profileConfiguration.channels)
        }
        sampleRates.forEach { sampleRate ->
            channels.forEach { channelCount -> add(sampleRate, channelCount) }
        }

        return result.distinctBy { Triple(it.sampleRate, it.channels, it.pcmBits) }
    }

    private fun orderedSampleRates(
        preferredRate: Int?,
        detectedRates: List<Int>,
    ): List<Int> {
        if (detectedRates.isNotEmpty()) {
            return (listOfNotNull(preferredRate) + commonSampleRates + detectedRates)
                .filter { it in detectedRates }
                .distinct()
        }

        return listOfNotNull(preferredRate, DEFAULT_SAMPLE_RATE, 44_100).distinct()
    }

    private fun orderedChannels(
        preferredChannels: Int?,
        detectedChannels: List<Int>,
    ): List<Int> {
        if (detectedChannels.isNotEmpty()) {
            return (listOfNotNull(preferredChannels) + listOf(2, 1) + detectedChannels)
                .filter { it in detectedChannels }
                .distinct()
        }

        return listOfNotNull(preferredChannels, 2, 1).distinct()
    }

    private const val DEFAULT_SAMPLE_RATE = 48_000
}
