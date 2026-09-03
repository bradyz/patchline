package dev.patchline.recorder.recording

import java.io.File
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Small, offline linear resampler for the 16-bit PCM used by V1.
 *
 * Opus encoders operate in a 48 kHz clock domain. Capture remains at the
 * device's native rate; this class is only used while exporting a copy.
 */
object Pcm16Resampler {
    fun resample(
        source: File,
        destination: File,
        outputSampleRate: Int,
    ) {
        WavFileReader(source).use { reader ->
            val inputInfo = reader.info
            require(inputInfo.bitsPerSample == 16) { "Only 16-bit PCM input is supported" }
            require(inputInfo.channels > 0) { "WAV file has no audio channels" }
            require(inputInfo.sampleRate > 0 && outputSampleRate > 0) { "Invalid WAV sample rate" }

            val frameBytes = inputInfo.channels * 2
            val inputFrames = inputInfo.dataSize / frameBytes
            val outputFrames =
                (inputFrames * outputSampleRate + inputInfo.sampleRate / 2L) / inputInfo.sampleRate

            WavFileWriter(destination, outputSampleRate, inputInfo.channels).use { writer ->
                if (inputFrames > 0L && outputFrames > 0L) {
                    val frameReader = PcmFrameReader(reader, frameBytes, inputInfo.channels)
                    var previous = ShortArray(inputInfo.channels)
                    var next = ShortArray(inputInfo.channels)
                    check(frameReader.readInto(previous)) { "WAV file has no complete PCM frames" }
                    var nextAvailable = frameReader.readInto(next)
                    if (!nextAvailable) next = previous.copyOf()

                    var currentInputFrame = 0L
                    val outputFrame = ByteArray(frameBytes)
                    for (outputFrameIndex in 0 until outputFrames) {
                        val sourcePosition = outputFrameIndex.toDouble() * inputInfo.sampleRate / outputSampleRate
                        val sourceFrame = floor(sourcePosition).toLong()
                        val fraction = (sourcePosition - sourceFrame).toFloat()

                        while (currentInputFrame < sourceFrame) {
                            val swap = previous
                            previous = next
                            next = swap
                            currentInputFrame++
                            nextAvailable = nextAvailable && frameReader.readInto(next)
                            if (!nextAvailable) next = previous.copyOf()
                        }

                        var channel = 0
                        while (channel < inputInfo.channels) {
                            val interpolated =
                                previous[channel] +
                                    (next[channel] - previous[channel]) * fraction
                            val sample =
                                interpolated.roundToInt().coerceIn(
                                    Short.MIN_VALUE.toInt(),
                                    Short.MAX_VALUE.toInt(),
                                )
                            val offset = channel * 2
                            outputFrame[offset] = sample.toByte()
                            outputFrame[offset + 1] = (sample shr 8).toByte()
                            channel++
                        }
                        writer.write(outputFrame)
                    }
                }
            }
        }
    }

    private class PcmFrameReader(
        private val reader: WavFileReader,
        private val frameBytes: Int,
        private val channels: Int,
    ) {
        private val bytes = ByteArray(frameBytes)

        fun readInto(target: ShortArray): Boolean {
            var offset = 0
            while (offset < bytes.size) {
                val count = reader.read(bytes, offset, bytes.size - offset)
                if (count < 0) return false
                offset += count
            }
            var channel = 0
            while (channel < channels) {
                val byteOffset = channel * 2
                target[channel] =
                    ((bytes[byteOffset].toInt() and 0xff) or (bytes[byteOffset + 1].toInt() shl 8)).toShort()
                channel++
            }
            return true
        }
    }
}
