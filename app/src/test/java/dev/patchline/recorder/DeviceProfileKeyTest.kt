package dev.patchline.recorder

import dev.patchline.recorder.device.DeviceProfileRepository
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceProfileKeyTest {
    @Test
    fun formatsUsbIdentifiersAsLowercaseFourDigitHex() {
        assertEquals("1234:00af", DeviceProfileRepository.profileKey(0x1234, 0x00af))
    }

    @Test
    fun masksValuesToTheUsbIdentifierWidth() {
        assertEquals("ffff:0001", DeviceProfileRepository.profileKey(0x1ffff, 0x10001))
    }
}
