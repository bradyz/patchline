package dev.patchline.recorder.recording

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.max

data class WavInfo(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val dataOffset: Long,
    val dataSize: Long,
) {
    val durationMs: Long
        get() =
            if (sampleRate == 0 || channels == 0 || bitsPerSample == 0) {
                0L
            } else {
                dataSize * 1_000L / (sampleRate * channels * (bitsPerSample / 8))
            }
}

class WavFileWriter(
    private val file: File,
    private val sampleRate: Int,
    private val channels: Int,
    private val bitsPerSample: Int = 16,
) : Closeable {
    private val output = BufferedOutputStream(FileOutputStream(file))
    private var dataBytes = 0L
    private var closed = false

    init {
        writeHeader(dataLength = 0L)
    }

    fun write(
        bytes: ByteArray,
        length: Int = bytes.size,
    ) {
        check(!closed) { "WAV writer is closed" }
        output.write(bytes, 0, length)
        dataBytes += length
    }

    override fun close() {
        if (closed) return
        closed = true
        output.flush()
        output.close()
        RandomAccessFile(file, "rw").use { randomAccessFile ->
            randomAccessFile.seek(0)
            writeHeaderTo(randomAccessFile, dataBytes)
        }
    }

    private fun writeHeader(dataLength: Long) {
        writeHeaderTo(output, dataLength)
    }

    private fun writeHeaderTo(
        target: RandomAccessFile,
        dataLength: Long,
    ) {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        target.writeAscii("RIFF")
        target.writeIntLe(36L + dataLength)
        target.writeAscii("WAVE")
        target.writeAscii("fmt ")
        target.writeIntLe(16)
        target.writeShortLe(1)
        target.writeShortLe(channels)
        target.writeIntLe(sampleRate)
        target.writeIntLe(byteRate)
        target.writeShortLe(channels * bitsPerSample / 8)
        target.writeShortLe(bitsPerSample)
        target.writeAscii("data")
        target.writeIntLe(dataLength)
    }

    private fun writeHeaderTo(
        target: java.io.OutputStream,
        dataLength: Long,
    ) {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        target.writeAscii("RIFF")
        target.writeIntLe((36L + dataLength).toInt())
        target.writeAscii("WAVE")
        target.writeAscii("fmt ")
        target.writeIntLe(16)
        target.writeShortLe(1)
        target.writeShortLe(channels)
        target.writeIntLe(sampleRate)
        target.writeIntLe(byteRate)
        target.writeShortLe(channels * bitsPerSample / 8)
        target.writeShortLe(bitsPerSample)
        target.writeAscii("data")
        target.writeIntLe(dataLength.toInt())
    }
}

class WavFileReader(private val file: File) : Closeable {
    private val input = BufferedInputStream(FileInputStream(file))
    val info: WavInfo
    private var remaining: Long

    init {
        info = parseHeader(input)
        remaining = info.dataSize
    }

    fun read(buffer: ByteArray): Int {
        return read(buffer, 0, buffer.size)
    }

    fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (remaining <= 0) return -1
        require(offset >= 0 && length >= 0 && offset + length <= buffer.size) { "Invalid WAV read range" }
        val requested = minOf(length.toLong(), remaining).toInt()
        val count = input.read(buffer, offset, requested)
        if (count > 0) remaining -= count
        return count
    }

    override fun close() = input.close()

    companion object {
        fun readInfo(file: File): WavInfo = WavFileReader(file).use { it.info }

        private fun parseHeader(input: BufferedInputStream): WavInfo {
            require(input.readAscii(4) == "RIFF") { "Not a RIFF file" }
            input.readIntLe()
            require(input.readAscii(4) == "WAVE") { "Not a WAVE file" }

            var sampleRate = 0
            var channels = 0
            var bitsPerSample = 0
            var dataOffset = 0L
            var dataSize = 0L
            var foundFormat = false
            var foundData = false
            var consumed = 12L

            while (!foundData) {
                val chunkId = input.readAsciiOrNull(4) ?: break
                val chunkSize = input.readIntLe().toLong() and 0xffff_ffffL
                consumed += 8
                when (chunkId) {
                    "fmt " -> {
                        val format = input.readShortLe()
                        channels = input.readShortLe()
                        sampleRate = input.readIntLe()
                        input.readIntLe()
                        input.readShortLe()
                        bitsPerSample = input.readShortLe()
                        val remainingFormatBytes = chunkSize - 16
                        if (remainingFormatBytes > 0) input.skipFully(remainingFormatBytes)
                        require(format == 1) { "Only PCM WAV input is supported" }
                        foundFormat = true
                    }
                    "data" -> {
                        dataOffset = consumed
                        dataSize = chunkSize
                        foundData = true
                    }
                    else -> input.skipFully(chunkSize)
                }
                consumed += chunkSize
                if (chunkSize % 2L != 0L && !foundData) {
                    input.skipFully(1)
                    consumed++
                }
            }
            require(foundFormat && foundData) { "WAV file is missing fmt or data chunk" }
            require(bitsPerSample == 16) { "Only 16-bit PCM input is supported" }
            return WavInfo(sampleRate, channels, bitsPerSample, dataOffset, dataSize)
        }
    }
}

fun levelFromPcm16(
    bytes: ByteArray,
    length: Int,
): Float {
    if (length < 2) return 0f
    var peak = 0
    var index = 0
    while (index + 1 < length) {
        val value = (bytes[index].toInt() and 0xff) or (bytes[index + 1].toInt() shl 8)
        peak = max(peak, abs(value.toShort().toInt()))
        index += 2
    }
    return (peak / 32_767f).coerceIn(0f, 1f)
}

private fun java.io.OutputStream.writeAscii(value: String) = write(value.toByteArray(Charsets.US_ASCII))

private fun java.io.OutputStream.writeShortLe(value: Int) {
    write(value and 0xff)
    write((value shr 8) and 0xff)
}

private fun java.io.OutputStream.writeIntLe(value: Int) {
    write(value and 0xff)
    write((value shr 8) and 0xff)
    write((value shr 16) and 0xff)
    write((value shr 24) and 0xff)
}

private fun BufferedInputStream.readAscii(length: Int): String {
    val bytes = ByteArray(length)
    readFully(bytes)
    return bytes.toString(Charsets.US_ASCII)
}

private fun BufferedInputStream.readAsciiOrNull(length: Int): String? {
    val bytes = ByteArray(length)
    var offset = 0
    while (offset < length) {
        val count = read(bytes, offset, length - offset)
        if (count == -1) return null
        offset += count
    }
    return bytes.toString(Charsets.US_ASCII)
}

private fun BufferedInputStream.readIntLe(): Int {
    val a = read()
    val b = read()
    val c = read()
    val d = read()
    require(d >= 0) { "Unexpected end of WAV header" }
    return a or (b shl 8) or (c shl 16) or (d shl 24)
}

private fun BufferedInputStream.readShortLe(): Int {
    val a = read()
    val b = read()
    require(b >= 0) { "Unexpected end of WAV header" }
    return a or (b shl 8)
}

private fun BufferedInputStream.readFully(bytes: ByteArray) {
    var offset = 0
    while (offset < bytes.size) {
        val count = read(bytes, offset, bytes.size - offset)
        require(count >= 0) { "Unexpected end of WAV header" }
        offset += count
    }
}

private fun BufferedInputStream.skipFully(count: Long) {
    var remaining = count
    while (remaining > 0) {
        val skipped = skip(remaining)
        if (skipped > 0) {
            remaining -= skipped
        } else {
            require(read() >= 0) { "Unexpected end of WAV file" }
            remaining--
        }
    }
}

private fun RandomAccessFile.writeAscii(value: String) = write(value.toByteArray(Charsets.US_ASCII))

private fun RandomAccessFile.writeShortLe(value: Int) {
    write(value and 0xff)
    write((value shr 8) and 0xff)
}

private fun RandomAccessFile.writeIntLe(value: Int) = writeIntLe(value.toLong())

private fun RandomAccessFile.writeIntLe(value: Long) {
    write((value and 0xff).toInt())
    write(((value shr 8) and 0xff).toInt())
    write(((value shr 16) and 0xff).toInt())
    write(((value shr 24) and 0xff).toInt())
}
