package dev.patchline.recorder.recording

import java.io.File
import java.util.Random

/** Converts a 24-bit PCM WAV to 16-bit with TPDF dither, for encoders that only take 16-bit input. */
object PcmBitDepthConverter {
    fun to16Bit(
        source: File,
        destination: File,
    ) {
        WavFileReader(source).use { reader ->
            val info = reader.info
            require(info.bitsPerSample == 24) { "Only 24-bit PCM input can be converted" }
            WavFileWriter(destination, info.sampleRate, info.channels, 16).use { writer ->
                val input = ByteArray(3 * info.channels * 4_096)
                val output = ByteArray(input.size / 3 * 2)
                val random = Random(DITHER_SEED)
                while (true) {
                    var filled = 0
                    while (filled < input.size) {
                        val count = reader.read(input, filled, input.size - filled)
                        if (count <= 0) break
                        filled += count
                    }
                    val samples = filled / 3
                    if (samples == 0) break
                    for (sample in 0 until samples) {
                        val offset = sample * 3
                        val value =
                            (input[offset].toInt() and 0xff) or
                                ((input[offset + 1].toInt() and 0xff) shl 8) or
                                (input[offset + 2].toInt() shl 16)
                        val dithered = value + random.nextInt(256) - random.nextInt(256)
                        val reduced = (dithered shr 8).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        output[sample * 2] = (reduced and 0xff).toByte()
                        output[sample * 2 + 1] = ((reduced shr 8) and 0xff).toByte()
                    }
                    writer.write(output, samples * 2)
                    if (filled < input.size) break
                }
            }
        }
    }

    private const val DITHER_SEED = 0x5eed_1234L
}
