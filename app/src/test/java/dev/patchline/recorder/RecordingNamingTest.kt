package dev.patchline.recorder

import dev.patchline.recorder.data.RecordingNameFormat
import dev.patchline.recorder.recording.RecordingNaming
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordingNamingTest {
    @Test
    fun sequentialNamesContinueAfterTheHighestExistingNumber() {
        val name =
            RecordingNaming.generate(
                RecordingNameFormat.SEQUENTIAL,
                timestamp = 0L,
                existingNames = listOf("Recording 1.opus", "Recording 7.wav", "Guitar take.opus"),
            )

        assertEquals("Recording 8", name)
    }

    @Test
    fun sequentialNamesStartAtOne() {
        assertEquals(
            "Recording 1",
            RecordingNaming.generate(RecordingNameFormat.SEQUENTIAL, timestamp = 0L),
        )
    }

    @Test
    fun dateNamesUseStableIsoDateFormat() {
        assertEquals(
            "Recording 1970-01-01",
            RecordingNaming.generate(RecordingNameFormat.DATE, timestamp = 0L),
        )
    }
}
