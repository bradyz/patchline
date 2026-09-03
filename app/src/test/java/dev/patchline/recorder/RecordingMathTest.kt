package dev.patchline.recorder

import dev.patchline.recorder.data.SavePreset
import dev.patchline.recorder.recording.RecordingMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingMathTest {
    @Test
    fun compactEstimateUsesTheConfiguredBitrate() {
        val estimate = RecordingMath.estimatedBytes(10_000, 44_100, 2, SavePreset.COMPACT)
        assertTrue(estimate in 160_000L..162_000L)
    }

    @Test
    fun originalEstimateIsPcmSize() {
        assertEquals(176_400L, RecordingMath.estimatedBytes(1_000, 44_100, 2, SavePreset.ORIGINAL))
    }
}
