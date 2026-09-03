package dev.patchline.recorder.storage

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import dev.patchline.recorder.data.RecordingConfiguration
import dev.patchline.recorder.data.SavePreset
import dev.patchline.recorder.recording.AndroidRecordingEncoder
import dev.patchline.recorder.recording.RecordingEncoder
import dev.patchline.recorder.recording.WavFileReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordingStorage(
    private val context: Context,
    private val encoder: RecordingEncoder = AndroidRecordingEncoder(),
) {
    private val temporaryDirectory = File(context.filesDir, "temp-recordings")

    fun createTemporaryWav(): File {
        temporaryDirectory.mkdirs()
        return File(temporaryDirectory, "capture-${System.currentTimeMillis()}.wav")
    }

    fun latestTemporaryWav(): File? =
        temporaryDirectory.listFiles { file ->
            file.extension.equals("wav", ignoreCase = true) && file.length() >= 44L
        }?.maxByOrNull { it.lastModified() }

    fun inspect(file: File): RecordingConfiguration {
        val info = WavFileReader.readInfo(file)
        return RecordingConfiguration(
            sampleRate = info.sampleRate,
            channels = info.channels,
            pcmBits = info.bitsPerSample,
            source = dev.patchline.recorder.data.RecordingSource.USB_DEVICE,
        )
    }

    suspend fun save(
        sourceWav: File,
        displayName: String,
        preset: SavePreset,
        keepOriginal: Boolean,
    ): Result<SavedRecording> =
        withContext(Dispatchers.IO) {
            val safeBaseName = sanitizeBaseName(displayName)
            val filename = "$safeBaseName.${preset.extension}"
            val values =
                ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, filename)
                    put(MediaStore.Audio.Media.MIME_TYPE, preset.mimeType)
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Patchline")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
            val resolver = context.contentResolver
            val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri =
                resolver.insert(collection, values)
                    ?: return@withContext Result.failure(IllegalStateException("Android could not create the saved file."))

            val encodedTemporary = File.createTempFile("export-", ".${preset.extension}", temporaryDirectory)
            try {
                if (preset == SavePreset.ORIGINAL) {
                    sourceWav.copyTo(encodedTemporary, overwrite = true)
                } else {
                    encoder.encode(sourceWav, encodedTemporary, preset)
                }
                resolver.openOutputStream(uri, "w")?.use { output ->
                    encodedTemporary.inputStream().use { input -> input.copyTo(output) }
                    output.flush()
                } ?: error("Android could not open the saved file.")
                resolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) },
                    null,
                    null,
                )
                if (!keepOriginal) sourceWav.delete()
                Result.success(SavedRecording(uri.toString(), filename, preset))
            } catch (error: Exception) {
                resolver.delete(uri, null, null)
                Result.failure(error)
            } finally {
                encodedTemporary.delete()
            }
        }

    fun deleteTemporary(file: File): Boolean = file.delete()

    fun defaultDisplayName(timestamp: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(timestamp))

    private fun sanitizeBaseName(value: String): String {
        val sanitized =
            value.trim()
                .replace(Regex("[^A-Za-z0-9._ -]"), "_")
                .replace(Regex("\\s+"), " ")
                .trim('.', ' ')
        return sanitized.ifBlank { defaultDisplayName() }.take(80)
    }
}

data class SavedRecording(
    val uri: String,
    val filename: String,
    val preset: SavePreset,
)
