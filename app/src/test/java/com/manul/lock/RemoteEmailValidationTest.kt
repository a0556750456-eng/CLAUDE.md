package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteEmailValidationTest {
    @Test
    fun acceptsCommonValidAddresses() {
        assertTrue(isValidRemoteEmailAddress("person@example.com"))
        assertTrue(isValidRemoteEmailAddress("first.last+tag@example.co.il"))
        assertTrue(isValidRemoteEmailAddress("  person@example.org  "))
    }

    @Test
    fun rejectsMalformedAddresses() {
        listOf(
            "",
            "person",
            "person@",
            "@example.com",
            "person@example",
            "person@example.c",
            "person..name@example.com",
            ".person@example.com",
            "person.@example.com",
            "person@example..com",
            "person @example.com",
        ).forEach { assertFalse("Expected invalid: $it", isValidRemoteEmailAddress(it)) }
    }
}
