package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class StageNineRulesTest {
    @Test
    fun allowsOnlyHttpsOriginAndSubdomains() {
        assertTrue(isWithinLockedWebDomain("https://example.com", "https://example.com/page"))
        assertTrue(isWithinLockedWebDomain("https://example.com", "https://shop.example.com"))
        assertFalse(isWithinLockedWebDomain("https://example.com", "http://example.com"))
        assertFalse(isWithinLockedWebDomain("https://example.com", "https://example.com.attacker.test"))
    }

    @Test
    fun rejectsCredentialsAndMalformedUrls() {
        assertFalse(isWithinLockedWebDomain("https://user@example.com", "https://example.com"))
        assertFalse(isWithinLockedWebDomain("https://example.com", "https://user@example.com"))
        assertFalse(isWithinLockedWebDomain("not a url", "https://example.com"))
    }

    @Test
    fun usesTheUpcomingShabbatAndReturnsAnOfflinePortionName() {
        val friday = weeklyTorahPortion(LocalDate.of(2024, 1, 5), inIsrael = false, useHebrewNames = false)
        val shabbat = weeklyTorahPortion(LocalDate.of(2024, 1, 6), inIsrael = false, useHebrewNames = false)
        val hebrew = weeklyTorahPortion(LocalDate.of(2024, 1, 6), inIsrael = false, useHebrewNames = true)

        assertEquals("Shemos", friday)
        assertEquals(shabbat, friday)
        assertEquals("שמות", hebrew)
    }
}
