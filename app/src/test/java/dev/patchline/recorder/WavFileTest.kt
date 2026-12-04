package dev.patchline.recorder

import dev.patchline.recorder.recording.PcmBitDepthConverter
import dev.patchline.recorder.recording.WavFileReader
import dev.patchline.recorder.recording.WavFileWriter
import dev.patchline.recorder.recording.levelFromPcm16
import dev.patchline.recorder.recording.levelFromPcm24
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WavFileTest {
    @Test
    fun writerProducesReadablePcmWav() {
        val file = File.createTempFile("patchline-test-", ".wav")
        try {
            WavFileWriter(file, 44_100, 2).use { writer ->
                writer.write(ByteArray(44_100 * 2 * 2))
            }
            WavFileReader.readInfo(file).let { info ->
                assertEquals(44_100, info.sampleRate)
                assertEquals(2, info.channels)
                assertEquals(176_400L, info.dataSize)
                assertEquals(1_000L, info.durationMs)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun writer24BitRoundTrips() {
        val file = File.createTempFile("patchline-test-", ".wav")
        try {
            WavFileWriter(file, 48_000, 2, 24).use { writer ->
                writer.write(ByteArray(48_000 * 2 * 3))
            }
            WavFileReader.readInfo(file).let { info ->
                assertEquals(24, info.bitsPerSample)
                assertEquals(288_000L, info.dataSize)
                assertEquals(1_000L, info.durationMs)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun unfinishedTakeIsRecoverable() {
        val file = File.createTempFile("patchline-test-", ".wav")
        try {
            // Simulate a killed process: audio reaches disk but close() never runs.
            val writer = WavFileWriter(file, 48_000, 2, 24)
            writer.write(ByteArray(48_000 * 2 * 3))
            writer.sync()
            writer.write(ByteArray(600))
            writer.sync()
            java.io.FileOutputStream(file, true).use { it.write(ByteArray(5)) }

            assertEquals(288_600L, WavFileWriter.repairHeader(file))
            assertEquals(288_600L, WavFileReader.readInfo(file).dataSize)
        } finally {
            file.delete()
        }
    }

    @Test
    fun syncLeavesAPlayableHeaderBeforeClose() {
        val file = File.createTempFile("patchline-test-", ".wav")
        try {
            val writer = WavFileWriter(file, 48_000, 1, 16)
            writer.write(ByteArray(96_000))
            writer.sync()
            assertEquals(96_000L, WavFileReader.readInfo(file).dataSize)
            writer.close()
        } finally {
            file.delete()
        }
    }

    @Test
    fun converts24BitTo16BitWithoutChangingLength() {
        val source = File.createTempFile("patchline-test-", ".wav")
        val target = File.createTempFile("patchline-test-", ".wav")
        try {
            // Full-scale positive sample: 0x7fffff.
            val frame = byteArrayOf(0xff.toByte(), 0xff.toByte(), 0x7f)
            WavFileWriter(source, 48_000, 1, 24).use { writer ->
                repeat(48_000) { writer.write(frame) }
            }
            PcmBitDepthConverter.to16Bit(source, target)
            WavFileReader(target).use { reader ->
                assertEquals(16, reader.info.bitsPerSample)
                assertEquals(96_000L, reader.info.dataSize)
                val bytes = ByteArray(2)
                reader.read(bytes)
                assertTrue(levelFromPcm16(bytes, 2) > 0.99f)
            }
        } finally {
            source.delete()
            target.delete()
        }
    }

    @Test
    fun pcm24LevelIsNormalized() {
        val loud = byteArrayOf(0xff.toByte(), 0xff.toByte(), 0x7f)
        assertTrue(levelFromPcm24(loud, loud.size) > 0.99f)
    }

    @Test
    fun pcmLevelIsNormalized() {
        val loud = byteArrayOf(0xff.toByte(), 0x7f, 0, 0)
        assertTrue(levelFromPcm16(loud, loud.size) > 0.99f)
    }
}
