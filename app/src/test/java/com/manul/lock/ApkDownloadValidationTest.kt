package com.manul.lock

import org.junit.Assert.assertThrows
import org.junit.Test

class ApkDownloadValidationTest {
    @Test
    fun rejectsMissingSmallOversizedOrMismatchedLengths() {
        val max = 100_000_000L
        validateApkLength(1_000_001, 1_000_001, max)
        listOf(-1L, 1_000_000L, max + 1).forEach { length ->
            assertThrows(IllegalArgumentException::class.java) { validateApkLength(length, 0, max) }
        }
        assertThrows(IllegalArgumentException::class.java) { validateApkLength(2_000_000, 2_000_001, max) }
        assertThrows(IllegalArgumentException::class.java) { validateDownloadedApkLength(1_999_999, 2_000_000) }
    }

    @Test
    fun rejectsNonZipHeaders() {
        validateApkHeader(byteArrayOf(0x50, 0x4b, 0x03, 0x04))
        assertThrows(IllegalArgumentException::class.java) { validateApkHeader("PK<!".toByteArray()) }
        assertThrows(IllegalArgumentException::class.java) { validateApkHeader(byteArrayOf(0x50, 0x4b)) }
    }
}
