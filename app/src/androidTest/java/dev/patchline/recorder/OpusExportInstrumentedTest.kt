package dev.patchline.recorder

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.patchline.recorder.data.SavePreset
import dev.patchline.recorder.recording.AndroidRecordingEncoder
import dev.patchline.recorder.recording.WavFileWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class OpusExportInstrumentedTest {
    @Test
    fun mock44100StereoWavExportsAsPlayable48kOpus() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val input = File.createTempFile("patchline-mock-", ".wav", context.cacheDir)
        val output = File.createTempFile("patchline-mock-", ".opus", context.cacheDir)
        try {
            val sampleRate = 44_100
            val pcm = ByteArray(sampleRate * 2 * 2)
            for (frame in 0 until sampleRate) {
                val sample = (sin(2.0 * PI * 440.0 * frame / sampleRate) * 20_000.0).roundToInt()
                repeat(2) { channel ->
                    val offset = (frame * 2 + channel) * 2
                    pcm[offset] = sample.toByte()
                    pcm[offset + 1] = (sample shr 8).toByte()
                }
            }
            WavFileWriter(input, sampleRate, 2).use { it.write(pcm) }

            AndroidRecordingEncoder().encode(input, output, SavePreset.HIGH_QUALITY)

            assertTrue(output.isFile)
            assertTrue(output.length() > 1_000L)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(output.absolutePath)
                assertTrue(extractor.trackCount > 0)
                val format = extractor.getTrackFormat(0)
                assertEquals(MediaFormat.MIMETYPE_AUDIO_OPUS, format.getString(MediaFormat.KEY_MIME))
                assertEquals(48_000, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                assertTrue(format.getLong(MediaFormat.KEY_DURATION) >= 900_000L)
            } finally {
                extractor.release()
            }
            val decoded = decodePcm(output)
            assertEquals(48_000, decoded.sampleRate)
            val frameBytes = decoded.channels * 2
            assertTrue(decoded.pcm.size >= frameBytes * 24_000)
            var crossings = 0
            var previous = pcmSample(decoded.pcm, 0)
            val frameCount = (decoded.pcm.size / frameBytes).coerceAtMost(decoded.sampleRate)
            for (frame in 1 until frameCount) {
                val current = pcmSample(decoded.pcm, frame * frameBytes)
                if (previous <= 0 && current > 0) crossings++
                previous = current
            }
            val measuredFrequency = crossings * decoded.sampleRate.toDouble() / frameCount
            assertTrue("Decoded tone changed pitch: $measuredFrequency Hz", abs(measuredFrequency - 440.0) < 5.0)
        } finally {
            input.delete()
            output.delete()
        }
    }

    private fun decodePcm(file: File): DecodedPcm {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            extractor.selectTrack(0)
            val inputFormat = extractor.getTrackFormat(0)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: error("Missing Opus MIME type")
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()
            val bufferInfo = MediaCodec.BufferInfo()
            val pcm = ByteArrayOutputStream()
            var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var inputEnded = false
            var outputEnded = false
            var iterations = 0
            while (!outputEnded && iterations++ < MAX_DECODE_ITERATIONS) {
                if (!inputEnded) {
                    val inputIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inputIndex) ?: error("Missing decoder input buffer")
                        val size = extractor.readSampleData(inputBuffer, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputEnded = true
                        } else {
                            decoder.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                when (val outputIndex = decoder.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outputFormat = decoder.outputFormat
                        sampleRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                    else ->
                        if (outputIndex >= 0) {
                            val outputBuffer = decoder.getOutputBuffer(outputIndex)
                            if (outputBuffer != null && bufferInfo.size > 0) {
                                outputBuffer.position(bufferInfo.offset)
                                outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                                val bytes = ByteArray(bufferInfo.size)
                                outputBuffer.get(bytes)
                                pcm.write(bytes)
                            }
                            outputEnded = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            decoder.releaseOutputBuffer(outputIndex, false)
                        }
                }
            }
            check(outputEnded) { "Opus decoder did not reach end of stream" }
            return DecodedPcm(pcm.toByteArray(), sampleRate, channels)
        } finally {
            extractor.release()
            decoder?.runCatching { stop() }
            decoder?.release()
        }
    }

    private fun pcmSample(
        bytes: ByteArray,
        offset: Int,
    ): Int = ((bytes[offset].toInt() and 0xff) or (bytes[offset + 1].toInt() shl 8)).toShort().toInt()

    private data class DecodedPcm(
        val pcm: ByteArray,
        val sampleRate: Int,
        val channels: Int,
    )

    private companion object {
        const val MAX_DECODE_ITERATIONS = 10_000
        const val TIMEOUT_US = 10_000L
    }
}
