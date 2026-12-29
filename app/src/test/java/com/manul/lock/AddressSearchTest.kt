package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressSearchTest {
    @Test
    fun oneLineQueryTriesOfficialStreetTitle() {
        // Officially "רבי יהודה הנשיא 92, אלעד" -- typed without the title.
        val variants = addressQueryVariants("יהודה הנשיא 92 אלעד")
        assertEquals("יהודה הנשיא 92 אלעד", variants.first())
        assertTrue("רבי יהודה הנשיא 92 אלעד" in variants)
    }

    @Test
    fun typedCityOutranksSameStreetInWrongCity() {
        val query = "יהודה הנשיא 92 אלעד"
        val elad = addressMatchScore(query, "רבי יהודה הנשיא 92, אלעד, 4082413")
        val herzliya = addressMatchScore(query, "יהודה הנשיא 92, הרצליה, 4600839")
        val cityOnly = addressMatchScore(query, "אלעד, ישראל")
        assertTrue(elad > herzliya)
        assertTrue(herzliya > cityOnly)
    }

    @Test
    fun titleAlreadyTypedIsNotDoubled() {
        val variants = addressQueryVariants("רבי יהודה הנשיא 92 אלעד")
        assertTrue(variants.none { it.startsWith("רבי רבי") })
    }
}
