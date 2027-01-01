package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogPrivacyTest {
    @Test
    fun sanitizeRemovesIpAndMacAddresses() {
        val sanitized = ErrorReporting.sanitize(
            "client 192.168.1.42:5353 mac AA:BB:CC:DD:EE:FF " +
                "alt aa-bb-cc-dd-ee-00 cisco aabb.ccdd.eeff " +
                "v6 fe80::1ff:fe23:4567 full 2001:0db8:85a3:0000:0000:8a2e:0370:7334 " +
                "loopback ::1 mapped ::ffff:10.0.0.7 bracket [2001:db8::1]:443",
        )
        assertFalse(sanitized.contains("192.168"))
        assertFalse(sanitized.contains("AA:BB"))
        assertFalse(sanitized.contains("aa-bb"))
        assertFalse(sanitized.contains("aabb"))
        assertFalse(sanitized.contains("fe80"))
        assertFalse(sanitized.contains("2001"))
        assertFalse(sanitized.contains("10.0.0.7"))
        assertTrue(sanitized.contains("[ip]"))
        assertTrue(sanitized.contains("[mac]"))
    }

    @Test
    fun sanitizeRemovesAttemptedDomainsAndUrls() {
        val sanitized = ErrorReporting.sanitize(
            "DNS blocked for secret-site.example.com and www.bank.co.il:443 " +
                "opened https://private.example.org/path?q=1 and xn--nxasmq6b.example " +
                "log line: query for sub.domain-example.net failed",
        )
        assertFalse(sanitized.contains("secret-site"))
        assertFalse(sanitized.contains("bank.co.il"))
        assertFalse(sanitized.contains("private.example.org"))
        assertFalse(sanitized.contains("xn--"))
        assertFalse(sanitized.contains("domain-example"))
        assertTrue(sanitized.contains("[domain]"))
        assertTrue(sanitized.contains("[url]"))
    }

    @Test
    fun sanitizeKeepsHebrewVersionAndClassNames() {
        val text = "הפעלת VPN נכשלה בגרסה 1.4.7 com.manul.lock.Foo::class"
        assertEquals(text, ErrorReporting.sanitize(text))
    }

    @Test
    fun crashTraceImportedExactlyOnce() {
        assertTrue(shouldImportCrashTrace(1_000L, 0L))
        assertTrue(shouldImportCrashTrace(2_000L, 1_000L))
        assertFalse(shouldImportCrashTrace(1_000L, 1_000L))
        assertFalse(shouldImportCrashTrace(0L, 0L))
        assertFalse(shouldImportCrashTrace(-1L, 0L))
    }
}

class FullRestoreReportCleanTest {
    private fun step(
        status: FullRestoreStatus,
        critical: Boolean = false,
    ) = FullRestoreStep("s", "שלב", "Step", critical, status, "")

    private fun report(
        steps: List<FullRestoreStep>,
        manual: List<FullRestoreManualAction> = emptyList(),
    ) = FullRestoreReport(steps, deviceOwner = true, profileOwner = false,
        adminActive = true, hebrew = true, manualActions = manual)

    @Test
    fun successAndSkippedIsClean() {
        val report = report(
            listOf(step(FullRestoreStatus.SUCCESS), step(FullRestoreStatus.SKIPPED)),
        )
        assertTrue(report.isClean)
        assertTrue(report.canDeactivate)
    }

    @Test
    fun partialIsNotCleanEvenWhenDeactivationAllowed() {
        val report = report(
            listOf(
                step(FullRestoreStatus.SUCCESS, critical = true),
                step(FullRestoreStatus.PARTIAL),
            ),
        )
        assertFalse(report.isClean)
        assertTrue(report.canDeactivate)
    }

    @Test
    fun failedAndManualActionsAreNotClean() {
        assertFalse(report(listOf(step(FullRestoreStatus.FAILED))).isClean)
        val manual = FullRestoreManualAction("a", "ידני", "Manual", "act", false)
        assertFalse(
            report(listOf(step(FullRestoreStatus.SUCCESS)), listOf(manual)).isClean,
        )
    }
}
