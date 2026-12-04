package dev.patchline.recorder.recording

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import dev.patchline.recorder.data.SavePreset
import java.io.File

fun interface RecordingEncoder {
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
        validateOpus(destination)
    }

    private fun encodeOpus(
        sourceWav: File,
        destination: File,
        bitrate: Int,
    ) {
        if (WavFileReader.readInfo(sourceWav).bitsPerSample == 16) {
            encodeOpus16(sourceWav, destination, bitrate)
            return
        }
        val pcm16 = File.createTempFile("opus-16bit-", ".wav", destination.parentFile)
        try {
            PcmBitDepthConverter.to16Bit(sourceWav, pcm16)
            encodeOpus16(pcm16, destination, bitrate)
        } finally {
            pcm16.delete()
        }
    }

    private fun encodeOpus16(
        sourceWav: File,
        destination: File,
        bitrate: Int,
    ) {
        val sourceInfo = WavFileReader.readInfo(sourceWav)
        val resampledWav =
            if (sourceInfo.sampleRate == OPUS_SAMPLE_RATE) {
                null
            } else {
                File.createTempFile("opus-pcm-", ".wav", destination.parentFile).also {
                    try {
                        Pcm16Resampler.resample(sourceWav, it, OPUS_SAMPLE_RATE)
                    } catch (error: Exception) {
                        it.delete()
                        throw error
                    }
                }
            }
        val reader =
            try {
                WavFileReader(resampledWav ?: sourceWav)
            } catch (error: Exception) {
                resampledWav?.delete()
                throw error
            }
        val codec =
            try {
                MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
            } catch (error: Exception) {
                reader.close()
                resampledWav?.delete()
                throw error
            }
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1
        var inputEnded = false
        var outputEnded = false
        var inputFrames = 0L
        val bufferInfo = MediaCodec.BufferInfo()
        try {
            val format =
                MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_OPUS,
                    OPUS_SAMPLE_RATE,
                    reader.info.channels,
                ).apply {
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
                    setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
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
                        val frameBytes = reader.info.channels * (reader.info.bitsPerSample / 8)
                        val requestedBytes = minOf(inputBuffer.remaining(), 16 * 1024)
                        val alignedBytes = requestedBytes - requestedBytes % frameBytes
                        check(alignedBytes > 0) { "Codec input buffer is too small for a PCM frame" }
                        val pcm = ByteArray(alignedBytes)
                        val read = reader.read(pcm)
                        if (read < 0) {
                            codec.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                inputFrames * 1_000_000L / reader.info.sampleRate,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputEnded = true
                        } else {
                            check(read % frameBytes == 0) { "WAV read did not end on a PCM frame" }
                            inputBuffer.put(pcm, 0, read)
                            val frameCount = read / frameBytes
                            codec.queueInputBuffer(
                                inputIndex,
                                0,
                                read,
                                inputFrames * 1_000_000L / reader.info.sampleRate,
                                0,
                            )
                            inputFrames += frameCount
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
            resampledWav?.delete()
            runCatching { codec.stop() }
            codec.release()
            if (muxerStarted) runCatching { muxer?.stop() }
            muxer?.release()
        }
    }

    private fun validateOpus(file: File) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            check(extractor.trackCount > 0) { "Android produced an Opus file with no audio track" }
            val format = extractor.getTrackFormat(0)
            check(format.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_OPUS) {
                "Android produced an unexpected audio container"
            }
            check(format.getInteger(MediaFormat.KEY_SAMPLE_RATE) == OPUS_SAMPLE_RATE) {
                "Android produced an Opus stream with an invalid sample-rate clock"
            }
            check(format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) in 1..2) {
                "Android produced an Opus stream with an unsupported channel count"
            }
            check(format.getLong(MediaFormat.KEY_DURATION) > 0L) { "Android produced an empty Opus stream" }
        } finally {
            extractor.release()
        }
    }

    private companion object {
        const val OPUS_SAMPLE_RATE = 48_000
        const val TIMEOUT_US = 10_000L
    }
}
