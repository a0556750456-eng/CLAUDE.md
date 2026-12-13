package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StageSevenRulesTest {
    @Test
    fun whitelistChecksDomainBoundaryAndScheme() {
        val sites = setOf("https://example.com/")
        assertTrue(isBrowserUrlAllowed("https://sub.example.com/page", sites))
        assertFalse(isBrowserUrlAllowed("https://example.com.evil.test/", sites))
        assertFalse(isBrowserUrlAllowed("https://example.com@evil.test/", sites))
        assertFalse(isBrowserUrlAllowed("http://example.com/", sites))
        assertFalse(isBrowserUrlAllowed("file:///example.com", sites))
        assertFalse(isBrowserUrlAllowed("https://example.com:8443/", sites))
    }

    @Test
    fun siteInputRejectsUnsafeAuthority() {
        assertEquals("https://example.com/path", normalizeBrowserSite("Example.com/path"))
        assertNull(normalizeBrowserSite("https://user@example.com/"))
        assertNull(normalizeBrowserSite("http://example.com/"))
        assertNull(normalizeBrowserSite("https://example.com/?redirect=elsewhere"))
    }

    @Test
    fun externalVideoEvidenceRecognizesVisiblePathsAndExtensions() {
        assertTrue(isExternalVideoEvidence("/storage/ABCD-1234/Movies/test.MP4"))
        assertTrue(isExternalVideoEvidence("content://com.android.externalstorage.documents/document/ABCD-1234%3AMovies%2Ffilm.mkv"))
        assertTrue(isExternalVideoEvidence("/storage/emulated/0/Movies/test.mp4"))
        assertTrue(isExternalVideoEvidence("film.webm"))
        assertTrue(isExternalVideoEvidence("USB OTG"))
        assertFalse(isExternalVideoEvidence("Holiday photographs"))
    }
}
