package dev.patchline.recorder.recording

import dev.patchline.recorder.data.RecordingNameFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object RecordingNaming {
    fun generate(
        format: RecordingNameFormat,
        timestamp: Long,
        existingNames: Iterable<String> = emptyList(),
    ): String =
        when (format) {
            RecordingNameFormat.DATE_TIME -> formatTimestamp("yyyy-MM-dd_HH-mm-ss", timestamp)
            RecordingNameFormat.SEQUENTIAL -> "Recording ${nextNumber(existingNames)}"
            RecordingNameFormat.DATE -> "Recording ${formatTimestamp("yyyy-MM-dd", timestamp)}"
        }

    private fun nextNumber(existingNames: Iterable<String>): Int {
        val numberPattern = Regex("Recording\\s+(\\d+)", RegexOption.IGNORE_CASE)
        return existingNames
            .map { it.substringBeforeLast('.', it) }
            .mapNotNull { numberPattern.matchEntire(it.trim())?.groupValues?.getOrNull(1)?.toIntOrNull() }
            .maxOrNull()
            ?.plus(1)
            ?: 1
    }

    private fun formatTimestamp(
        pattern: String,
        timestamp: Long,
    ): String = SimpleDateFormat(pattern, Locale.US).format(Date(timestamp))
}
