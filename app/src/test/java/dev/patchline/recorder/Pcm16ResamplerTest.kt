package dev.patchline.recorder

import dev.patchline.recorder.recording.Pcm16Resampler
import dev.patchline.recorder.recording.WavFileReader
import dev.patchline.recorder.recording.WavFileWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

class Pcm16ResamplerTest {
    @Test
    fun mockGp5WavResamplesToOpusClockWithoutChangingPitch() {
        val input = File.createTempFile("patchline-gp5-mock-", ".wav")
        val output = File.createTempFile("patchline-opus-pcm-", ".wav")
        try {
            val inputRate = 44_100
            val channels = 2
            val frequency = 440.0
            val pcm = ByteArray(inputRate * channels * 2)
            for (frame in 0 until inputRate) {
                val sample = (sin(2.0 * PI * frequency * frame / inputRate) * 20_000.0).roundToInt()
                for (channel in 0 until channels) {
                    val offset = (frame * channels + channel) * 2
                    pcm[offset] = sample.toByte()
                    pcm[offset + 1] = (sample shr 8).toByte()
                }
            }
            WavFileWriter(input, inputRate, channels).use { it.write(pcm) }

            Pcm16Resampler.resample(input, output, 48_000)

            val info = WavFileReader.readInfo(output)
            assertEquals(48_000, info.sampleRate)
            assertEquals(2, info.channels)
            assertEquals(48_000L * channels * 2L, info.dataSize)
            assertEquals(1_000L, info.durationMs)

            val resampled = ByteArray(info.dataSize.toInt())
            WavFileReader(output).use { reader ->
                var offset = 0
                while (offset < resampled.size) {
                    val read = reader.read(resampled, offset, resampled.size - offset)
                    if (read < 0) break
                    offset += read
                }
            }
            var zeroCrossings = 0
            var previous = pcmSample(resampled, 0)
            for (frame in 1 until 48_000) {
                val current = pcmSample(resampled, frame * channels * 2)
                if (previous <= 0 && current > 0) zeroCrossings++
                previous = current
            }
            val measuredFrequency = zeroCrossings * 48_000.0 / 48_000.0
            assertTrue(
                "Expected approximately 440 Hz, got $measuredFrequency",
                abs(measuredFrequency - frequency) < 1.0,
            )
        } finally {
            input.delete()
            output.delete()
        }
    }

    private fun pcmSample(
        bytes: ByteArray,
        offset: Int,
    ): Int = ((bytes[offset].toInt() and 0xff) or (bytes[offset + 1].toInt() shl 8)).toShort().toInt()
}
