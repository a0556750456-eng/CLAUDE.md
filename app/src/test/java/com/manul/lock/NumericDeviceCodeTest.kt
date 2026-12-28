package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NumericDeviceCodeTest {
    @Test fun generatedCodesAreTwentyDigitsOnly() {
        repeat(500) {
            val code = generateNumericDeviceId()
            assertEquals(20, code.length)
            assertTrue(code.all { it.isDigit() })
            assertTrue(code.first() != '0')
            assertTrue(isNumericDeviceCode(code))
        }
    }

    @Test fun generatedCodesAreNotTheSameForEveryone() {
        val codes = (1..1000).map { generateNumericDeviceId() }.toSet()
        assertEquals(1000, codes.size)
    }

    @Test fun letterCodesAreRejected() {
        assertFalse(isNumericDeviceCode("abcdEFGH123456789012"))
        assertFalse(isNumericDeviceCode("12345"))
        assertFalse(isNumericDeviceCode(null))
        assertFalse(isNumericDeviceCode(""))
    }
}
