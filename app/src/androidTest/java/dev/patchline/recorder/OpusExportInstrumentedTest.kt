package dev.patchline.recorder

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
import java.io.File
import kotlin.math.PI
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
        } finally {
            input.delete()
            output.delete()
        }
    }
}
