package dev.patchline.recorder.recording

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import dev.patchline.recorder.data.SavePreset
import java.io.File
import java.nio.ByteBuffer

interface RecordingEncoder {
    fun encode(
        sourceWav: File,
        destination: File,
        preset: SavePreset,
    )
}

class AndroidRecordingEncoder : RecordingEncoder {
    override fun encode(
        sourceWav: File,
        destination: File,
        preset: SavePreset,
    ) {
        destination.parentFile?.mkdirs()
        if (preset == SavePreset.ORIGINAL) {
            sourceWav.copyTo(destination, overwrite = true)
            return
        }
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "Ogg/Opus export requires Android 10 or newer."
        }
        encodeOpus(sourceWav, destination, preset.bitrate ?: error("Opus preset has no bitrate"))
    }

    private fun encodeOpus(
        sourceWav: File,
        destination: File,
        bitrate: Int,
    ) {
        val reader = WavFileReader(sourceWav)
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1
        var inputEnded = false
        var outputEnded = false
        var presentationTimeUs = 0L
        val bufferInfo = MediaCodec.BufferInfo()
        try {
            val format =
                MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_OPUS,
                    reader.info.sampleRate,
                    reader.info.channels,
                ).apply {
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
                }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(destination.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)

            while (!outputEnded) {
                if (!inputEnded) {
                    val inputIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex) ?: error("Missing codec input buffer")
                        inputBuffer.clear()
                        val pcm = ByteArray(minOf(inputBuffer.remaining(), 16 * 1024))
                        val read = reader.read(pcm)
                        if (read < 0) {
                            codec.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                presentationTimeUs,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputEnded = true
                        } else {
                            val frameBytes = reader.info.channels * (reader.info.bitsPerSample / 8)
                            inputBuffer.put(pcm, 0, read)
                            val frameCount = if (frameBytes == 0) 0 else read / frameBytes
                            codec.queueInputBuffer(inputIndex, 0, read, presentationTimeUs, 0)
                            presentationTimeUs += frameCount * 1_000_000L / reader.info.sampleRate
                        }
                    }
                }

                when (val outputIndex = codec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(!muxerStarted) { "Opus encoder changed format twice" }
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                    else ->
                        if (outputIndex >= 0) {
                            val outputBuffer = codec.getOutputBuffer(outputIndex)
                            if (outputBuffer != null && bufferInfo.size > 0 &&
                                bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                            ) {
                                check(muxerStarted) { "Opus data arrived before output format" }
                                outputBuffer.position(bufferInfo.offset)
                                outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                                muxer.writeSampleData(trackIndex, outputBuffer, bufferInfo)
                            }
                            outputEnded = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            codec.releaseOutputBuffer(outputIndex, false)
                        }
                }
            }
            check(muxerStarted) { "Android did not produce an Opus stream" }
        } finally {
            reader.close()
            runCatching { codec.stop() }
            codec.release()
            if (muxerStarted) runCatching { muxer?.stop() }
            muxer?.release()
        }
    }

    private fun inputBufferArray(buffer: ByteBuffer): ByteArray {
        val size = minOf(buffer.remaining(), 16 * 1024)
        return ByteArray(size)
    }

    private companion object {
        const val TIMEOUT_US = 10_000L
    }
}
