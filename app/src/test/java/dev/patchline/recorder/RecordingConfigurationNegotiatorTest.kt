package dev.patchline.recorder

import android.media.AudioFormat
import dev.patchline.recorder.data.DeviceProfile
import dev.patchline.recorder.data.ExternalAudioDevice
import dev.patchline.recorder.data.RecordingConfiguration
import dev.patchline.recorder.device.RecordingConfigurationNegotiator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingConfigurationNegotiatorTest {
    @Test
    fun unknownDeviceUsesReportedNonstandardRate() {
        val candidates =
            RecordingConfigurationNegotiator.candidates(
                device(sampleRates = listOf(96_000), channelCounts = listOf(2)),
            )

        assertEquals(96_000, candidates.first().sampleRate)
        assertEquals(2, candidates.first().channels)
        assertFalse(candidates.first().isAssumed)
    }

    @Test
    fun unknownMonoDeviceFallsBackToMono() {
        val candidates =
            RecordingConfigurationNegotiator.candidates(
                device(sampleRates = listOf(48_000), channelCounts = listOf(1)),
            )

        assertEquals(48_000, candidates.first().sampleRate)
        assertEquals(1, candidates.first().channels)
        assertFalse(candidates.first().isAssumed)
    }

    @Test
    fun unknownDeviceWithoutCapabilitiesTriesSafeDefaults() {
        val candidates = RecordingConfigurationNegotiator.candidates(device())

        assertEquals(listOf(48_000, 44_100), candidates.map { it.sampleRate }.distinct())
        assertTrue(candidates.all { it.isAssumed })
    }

    @Test
    fun profileIsPreferredWhenRuntimeCapabilitiesAgree() {
        val profile = profile()
        val candidates =
            RecordingConfigurationNegotiator.candidates(
                device(sampleRates = listOf(44_100, 48_000), channelCounts = listOf(2), profile = profile),
            )

        assertEquals(44_100, candidates.first().sampleRate)
        assertEquals(2, candidates.first().channels)
        assertFalse(candidates.first().isAssumed)
    }

    @Test
    fun profileIsNotTriedWhenRuntimeCapabilitiesContradictIt() {
        val candidates =
            RecordingConfigurationNegotiator.candidates(
                device(sampleRates = listOf(96_000), channelCounts = listOf(1), profile = profile()),
            )

        assertEquals(96_000, candidates.first().sampleRate)
        assertEquals(1, candidates.first().channels)
    }

    @Test
    fun prefers48kAnd24BitWhenTheDeviceReportsBoth() {
        val candidates =
            RecordingConfigurationNegotiator.candidates(
                device(sampleRates = listOf(44_100, 48_000), channelCounts = listOf(2)),
            )

        assertEquals(48_000, candidates.first().sampleRate)
        assertEquals(24, candidates.first().pcmBits)
        assertEquals(16, candidates[1].pcmBits)
        assertEquals(48_000, candidates[1].sampleRate)
    }

    @Test
    fun sixteenBitOnlyDeviceIsNotOffered24Bit() {
        val candidates =
            RecordingConfigurationNegotiator.candidates(
                device(
                    sampleRates = listOf(48_000),
                    channelCounts = listOf(2),
                    encodings = listOf(AudioFormat.ENCODING_PCM_16BIT),
                ),
            )

        assertTrue(candidates.all { it.pcmBits == 16 })
    }

    private fun profile() =
        DeviceProfile(
            key = "1234:0001",
            name = "Known interface",
            manufacturer = "Example",
            category = "interface",
            recommended = RecordingConfiguration(sampleRate = 44_100, channels = 2),
            notes = emptyList(),
        )

    private fun device(
        sampleRates: List<Int> = emptyList(),
        channelCounts: List<Int> = emptyList(),
        profile: DeviceProfile? = null,
        encodings: List<Int> = emptyList(),
    ) = ExternalAudioDevice(
        stableId = "usb:test",
        manufacturer = "Example",
        productName = "Interface",
        vendorId = 0x1234,
        productId = 1,
        usbPermissionGranted = true,
        androidAudioDeviceId = 10,
        supportedSampleRates = sampleRates,
        supportedChannelCounts = channelCounts,
        supportedEncodings = encodings,
        profile = profile,
    )
}
