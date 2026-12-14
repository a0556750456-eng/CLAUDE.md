package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadProgressTest {
    @Test fun percentageUsesAllDownloadedBytesAndClamps() {
        assertEquals(0, downloadPercentage(0, 100))
        assertEquals(64, downloadPercentage(64, 100))
        assertEquals(100, downloadPercentage(101, 100))
        assertEquals(75, downloadPercentage(150, 200))
        assertNull(downloadPercentage(10, null))
        assertNull(downloadPercentage(10, 0))
    }
}
