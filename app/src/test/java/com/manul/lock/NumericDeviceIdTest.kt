package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NumericDeviceIdTest {
    @Test
    fun generatedDeviceCodesAreExactlyTwentyDigits() {
        repeat(500) {
            val code = generateNumericDeviceId()
            assertEquals(20, code.length)
            assertTrue(code.all(Char::isDigit))
            assertTrue(code.first() != '0')
        }
    }

    @Test
    fun generatedDeviceCodesAreUniqueAcrossSample() {
        val codes = List(500) { generateNumericDeviceId() }
        assertEquals(codes.size, codes.toSet().size)
    }
}
