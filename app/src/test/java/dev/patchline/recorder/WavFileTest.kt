package dev.patchline.recorder

import dev.patchline.recorder.recording.WavFileReader
import dev.patchline.recorder.recording.WavFileWriter
import dev.patchline.recorder.recording.levelFromPcm16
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
    fun pcmLevelIsNormalized() {
        val loud = byteArrayOf(0xff.toByte(), 0x7f, 0, 0)
        assertTrue(levelFromPcm16(loud, loud.size) > 0.99f)
    }
}
