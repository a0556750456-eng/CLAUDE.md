package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrpAccountIdTest {
    @Test
    fun acceptsNumericGoogleUserIds() {
        assertTrue(isValidFrpAccountId("123456789012345678901"))
    }

    @Test
    fun rejectsEmailEmptyAndMalformedIds() {
        listOf("", "1234", "user@example.com", "12345x", "１２３４５", "1".repeat(33))
            .forEach { assertFalse(isValidFrpAccountId(it)) }
    }
}
