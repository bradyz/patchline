package dev.patchline.recorder

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.patchline.recorder.data.SavePreset
import dev.patchline.recorder.recording.RecordingEncoder
import dev.patchline.recorder.storage.RecordingLibrary
import dev.patchline.recorder.storage.RecordingStorage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RecordingStorageInstrumentedTest {
    @Test
    fun successfulExportRemovesTemporaryWav() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val source = createMockWav(context)
            val encoder = RecordingEncoder { _, destination, _ -> destination.writeText("mock opus") }
            val storage = RecordingStorage(context, encoder)
            var savedUri: Uri? = null
            try {
                val result =
                    storage.save(
                        source,
                        "cleanup-${UUID.randomUUID()}",
                        SavePreset.COMPACT,
                        keepOriginal = false,
                    )
                assertTrue(result.isSuccess)
                val saved = result.getOrThrow()
                savedUri = Uri.parse(saved.uri)
                assertFalse("The temporary source WAV should be removed after a successful save", source.exists())
                assertTrue(RecordingLibrary(context).list().any { it.uri == saved.uri })
            } finally {
                savedUri?.let { context.contentResolver.delete(it, null, null) }
                source.delete()
            }
        }

    @Test
    fun failedExportPreservesTemporaryWav() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val source = createMockWav(context)
            val encoder = RecordingEncoder { _, _, _ -> throw IOException("mock conversion failed") }
            try {
                val result =
                    RecordingStorage(context, encoder).save(
                        source,
                        "failed-${UUID.randomUUID()}",
                        SavePreset.COMPACT,
                        keepOriginal = false,
                    )
                assertTrue(result.isFailure)
                assertTrue("The source WAV must survive a failed conversion", source.exists())
            } finally {
                source.delete()
            }
        }

    @Test
    fun deletingSavedRecordingRemovesItFromTheLibrary() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val source = createMockWav(context)
            val storage =
                RecordingStorage(
                    context,
                    RecordingEncoder { _, destination, _ -> destination.writeText("mock opus") },
                )
            var savedUri: Uri? = null
            try {
                val saved =
                    storage.save(
                        source,
                        "delete-${UUID.randomUUID()}",
                        SavePreset.COMPACT,
                        keepOriginal = false,
                    ).getOrThrow()
                savedUri = Uri.parse(saved.uri)
                val library = RecordingLibrary(context)
                val recording = library.list().first { it.uri == saved.uri }

                assertTrue(library.delete(recording).isSuccess)
                assertFalse(library.list().any { it.uri == saved.uri })
            } finally {
                savedUri?.let { context.contentResolver.delete(it, null, null) }
                source.delete()
            }
        }

    private fun createMockWav(context: Context): File {
        val source = File.createTempFile("patchline-storage-", ".wav", context.cacheDir)
        source.writeBytes(ByteArray(44) { 0 })
        return source
    }
}
