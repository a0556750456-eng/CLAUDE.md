package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BluetoothNameTest {
    @Test
    fun realNamesAreKeptIncludingHexLookingAndNumericModels() {
        assertEquals("BEATS", cleanBluetoothName("BEATS", "AA:BB:CC:DD:EE:FF"))
        assertEquals("DELL", cleanBluetoothName(" DELL ", "AA:BB:CC:DD:EE:FF"))
        assertEquals("1234", cleanBluetoothName("1234", "AA:BB:CC:DD:EE:FF"))
        assertEquals("WH-1000XM5", cleanBluetoothName("WH-1000XM5", "AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun addressesUuidsAndSignalValuesAreNotNames() {
        assertNull(cleanBluetoothName("AA:BB:CC:DD:EE:FF", "AA:BB:CC:DD:EE:FF"))
        assertNull(cleanBluetoothName("aa-bb-cc-dd-ee-ff", null))
        assertNull(
            cleanBluetoothName(
                "0000110b-0000-1000-8000-00805f9b34fb",
                "AA:BB:CC:DD:EE:FF",
            ),
        )
        assertNull(cleanBluetoothName("-70 dBm", "AA:BB:CC:DD:EE:FF"))
        assertNull(cleanBluetoothName("  ", "AA:BB:CC:DD:EE:FF"))
        assertNull(cleanBluetoothName(null, "AA:BB:CC:DD:EE:FF"))
    }
}
