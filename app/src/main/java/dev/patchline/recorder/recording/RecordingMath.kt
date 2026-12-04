package dev.patchline.recorder.recording

import dev.patchline.recorder.data.SavePreset
import kotlin.math.roundToInt

object RecordingMath {
    fun estimatedBytes(
        durationMs: Long,
        sampleRate: Int,
        channels: Int,
        preset: SavePreset,
        pcmBits: Int = 16,
    ): Long {
        val seconds = durationMs.coerceAtLeast(0L) / 1_000.0
        return when (preset) {
            SavePreset.ORIGINAL -> (seconds * sampleRate * channels * pcmBits / 8.0).roundToInt().toLong()
            else -> (seconds * (preset.bitrate ?: 0) / 8.0 + 1_024.0).roundToInt().toLong()
        }
    }

    fun formatBytes(bytes: Long): String =
        when {
            bytes < 1_000L -> "$bytes B"
            bytes < 1_000_000L -> "${(bytes / 1_000.0).roundToInt()} kB"
            else -> "${String.format("%.1f", bytes / 1_000_000.0)} MB"
        }
}
