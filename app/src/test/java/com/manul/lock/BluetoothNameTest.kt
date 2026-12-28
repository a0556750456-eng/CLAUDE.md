package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BluetoothNameTest {
    @Test fun realNamesStay() {
        assertEquals("Galaxy Buds", cleanBluetoothName(" Galaxy Buds ", "AA:BB:CC:DD:EE:FF"))
        assertEquals("אוזניות", cleanBluetoothName("אוזניות", null))
    }

    @Test fun numbersAndSignalAreRejected() {
        assertNull(cleanBluetoothName("123456", null))
        assertNull(cleanBluetoothName("AA:BB:CC:DD:EE:FF", "AA:BB:CC:DD:EE:FF"))
        assertNull(cleanBluetoothName("-72 dBm", null))
    }
}
