package dev.patchline.recorder.storage

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import dev.patchline.recorder.data.RecordingConfiguration
import dev.patchline.recorder.data.SavePreset
import dev.patchline.recorder.recording.AndroidRecordingEncoder
import dev.patchline.recorder.recording.RecordingEncoder
import dev.patchline.recorder.recording.WavFileReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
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
        durationMs: Long? = null,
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
                    durationMs?.takeIf { it > 0L }?.let { put(MediaStore.Audio.Media.DURATION, it) }
                }
            val resolver = context.contentResolver
            val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri =
                resolver.insert(collection, values)
                    ?: return@withContext Result.failure(IllegalStateException("Android could not create the saved file."))

            var encodedTemporary: File? = null
            try {
                temporaryDirectory.mkdirs()
                encodedTemporary = File.createTempFile("export-", ".${preset.extension}", temporaryDirectory)
                val outputFile = encodedTemporary ?: error("Could not create a temporary export file.")
                if (preset == SavePreset.ORIGINAL) {
                    sourceWav.copyTo(outputFile, overwrite = true)
                } else {
                    encoder.encode(sourceWav, outputFile, preset)
                }
                resolver.openOutputStream(uri, "w")?.use { output ->
                    outputFile.inputStream().use { input -> input.copyTo(output) }
                    output.flush()
                } ?: error("Android could not open the saved file.")
                val published =
                    resolver.update(
                        uri,
                        ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) },
                        null,
                        null,
                    )
                check(published > 0) { "Android could not publish the saved file." }
                if (!keepOriginal && sourceWav.exists() && !sourceWav.delete()) {
                    error("The recording was saved, but its temporary WAV could not be removed.")
                }
                Result.success(SavedRecording(uri.toString(), filename, preset))
            } catch (error: Exception) {
                resolver.delete(uri, null, null)
                Result.failure(error)
            } finally {
                encodedTemporary?.delete()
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

data class LibraryRecording(
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val dateAddedSeconds: Long,
)

class RecordingLibrary(private val context: Context) {
    private val preferences = context.getSharedPreferences(INDEX_PREFERENCES, Context.MODE_PRIVATE)

    fun register(
        saved: SavedRecording,
        durationMs: Long,
    ) {
        val previous = readIndex()
        val updated =
            JSONArray().apply {
                put(
                    JSONObject().apply {
                        put("uri", saved.uri)
                        put("displayName", saved.filename)
                        put("mimeType", saved.preset.mimeType)
                        put("sizeBytes", 0L)
                        put("durationMs", durationMs.coerceAtLeast(0L))
                        put("dateAddedSeconds", System.currentTimeMillis() / 1_000L)
                    },
                )
                for (index in 0 until previous.length().coerceAtMost(MAX_INDEX_ENTRIES - 1)) {
                    val entry = previous.optJSONObject(index) ?: continue
                    if (entry.optString("uri") != saved.uri) put(entry)
                }
            }
        preferences.edit().putString(INDEX_KEY, updated.toString()).apply()
    }

    suspend fun list(): List<LibraryRecording> =
        withContext(Dispatchers.IO) {
            val indexed = readIndexEntries()
            val discovered = runCatching { queryMediaStore() }.getOrDefault(emptyList())
            buildMap {
                indexed.forEach { put(it.uri, it) }
                discovered.forEach { put(it.uri, it) }
            }.values.sortedByDescending { it.dateAddedSeconds }
        }

    suspend fun delete(recording: LibraryRecording): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val deleted = context.contentResolver.delete(Uri.parse(recording.uri), null, null)
                check(deleted > 0) { "Android could not delete ${recording.displayName}." }
                removeFromIndex(recording.uri)
            }
        }

    private fun queryMediaStore(): List<LibraryRecording> {
        val resolver = context.contentResolver
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val projection =
            arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.MediaColumns.RELATIVE_PATH,
            )
        val selection =
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR " +
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        val selectionArgs = arrayOf(SAVED_RELATIVE_PATH, "$SAVED_RELATIVE_PATH/")
        val results = mutableListOf<LibraryRecording>()
        resolver.query(
            collection,
            projection,
            selection,
            selectionArgs,
            "${MediaStore.Audio.Media.DATE_ADDED} DESC",
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val mimeColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            while (cursor.moveToNext()) {
                val mimeType = cursor.getString(mimeColumn).orEmpty()
                if (mimeType !in SUPPORTED_MIME_TYPES) continue
                val id = cursor.getLong(idColumn)
                results +=
                    LibraryRecording(
                        uri = ContentUris.withAppendedId(collection, id).toString(),
                        displayName = cursor.getString(nameColumn).orEmpty(),
                        mimeType = mimeType,
                        sizeBytes = cursor.getLong(sizeColumn).coerceAtLeast(0L),
                        durationMs = if (cursor.isNull(durationColumn)) 0L else cursor.getLong(durationColumn).coerceAtLeast(0L),
                        dateAddedSeconds = if (cursor.isNull(dateColumn)) 0L else cursor.getLong(dateColumn),
                    )
            }
        }
        return results
    }

    private fun parseIndexEntry(entry: JSONObject): LibraryRecording? {
        val uri = entry.optString("uri").takeIf { it.isNotBlank() } ?: return null
        return LibraryRecording(
            uri = uri,
            displayName = entry.optString("displayName", "Recording"),
            mimeType = entry.optString("mimeType", "audio/ogg"),
            sizeBytes = entry.optLong("sizeBytes", 0L).coerceAtLeast(0L),
            durationMs = entry.optLong("durationMs", 0L).coerceAtLeast(0L),
            dateAddedSeconds = entry.optLong("dateAddedSeconds", 0L),
        )
    }

    private fun readIndex(): JSONArray =
        runCatching { JSONArray(preferences.getString(INDEX_KEY, "[]")) }.getOrDefault(JSONArray())

    private fun readIndexEntries(): List<LibraryRecording> {
        val index = readIndex()
        return buildList {
            for (entryIndex in 0 until index.length()) {
                index.optJSONObject(entryIndex)?.let { parseIndexEntry(it)?.let(::add) }
            }
        }
    }

    private fun removeFromIndex(uri: String) {
        val previous = readIndex()
        val updated =
            JSONArray().apply {
                for (index in 0 until previous.length()) {
                    val entry = previous.optJSONObject(index) ?: continue
                    if (entry.optString("uri") != uri) put(entry)
                }
            }
        preferences.edit().putString(INDEX_KEY, updated.toString()).apply()
    }

    private companion object {
        private const val INDEX_PREFERENCES = "patchline-recording-index"
        private const val INDEX_KEY = "saved-recordings"
        private const val MAX_INDEX_ENTRIES = 100
        val SUPPORTED_MIME_TYPES = setOf("audio/ogg", "audio/wav", "audio/x-wav")
    }
}

private val SAVED_RELATIVE_PATH = "${Environment.DIRECTORY_MUSIC}/Patchline"

data class SavedRecording(
    val uri: String,
    val filename: String,
    val preset: SavePreset,
)
