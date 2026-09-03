package dev.patchline.recorder.device

import android.content.Context
import dev.patchline.recorder.data.DeviceProfile
import dev.patchline.recorder.data.RecordingConfiguration
import dev.patchline.recorder.data.RecordingSource
import dev.patchline.recorder.data.SavePreset
import org.json.JSONObject

class DeviceProfileRepository(private val context: Context) {
    private val profiles: Map<String, DeviceProfile> by lazy {
        parse(context.assets.open(FILE_NAME).bufferedReader().use { it.readText() })
    }

    fun find(
        vendorId: Int?,
        productId: Int?,
    ): DeviceProfile? {
        if (vendorId == null || productId == null) return null
        return profiles[profileKey(vendorId, productId)]
    }

    companion object {
        private const val FILE_NAME = "audio_devices.json"

        fun profileKey(
            vendorId: Int,
            productId: Int,
        ): String = "%04x:%04x".format(vendorId and 0xffff, productId and 0xffff)

        fun parse(json: String): Map<String, DeviceProfile> {
            val root = JSONObject(json)
            val devices = root.optJSONObject("devices") ?: root
            val result = mutableMapOf<String, DeviceProfile>()
            val keys = devices.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key == "schemaVersion") continue
                val entry = devices.optJSONObject(key) ?: continue
                val recommended = entry.optJSONObject("recommended") ?: JSONObject()
                val preset =
                    when (recommended.optString("saveCodec", "opus")) {
                        "wav", "pcm" -> SavePreset.ORIGINAL
                        else ->
                            when (recommended.optInt("saveBitrate", 160_000)) {
                                192_000 -> SavePreset.HIGH_QUALITY
                                else -> SavePreset.COMPACT
                            }
                    }
                val notesJson = entry.optJSONArray("notes")
                val notes =
                    buildList {
                        if (notesJson != null) {
                            for (index in 0 until notesJson.length()) add(notesJson.optString(index))
                        }
                    }
                result[key.lowercase()] =
                    DeviceProfile(
                        key = key.lowercase(),
                        name = entry.optString("name", "USB audio device"),
                        manufacturer = entry.optString("manufacturer", ""),
                        category = entry.optString("category", "unknown"),
                        recommended =
                            RecordingConfiguration(
                                sampleRate = recommended.optInt("sampleRate", 44_100),
                                channels = recommended.optInt("channels", 2),
                                source = RecordingSource.USB_DEVICE,
                                savePreset = preset,
                                isAssumed = false,
                            ),
                        notes = notes,
                    )
            }
            return result
        }
    }
}
