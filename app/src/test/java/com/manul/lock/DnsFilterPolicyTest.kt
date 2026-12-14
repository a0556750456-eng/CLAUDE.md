package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsFilterPolicyTest {
    @Test
    fun domainRulesMatchOnlyTheDomainAndItsSubdomains() {
        assertTrue(DnsFilterPolicy.matchesDomain("video.example.com", "example.com"))
        assertTrue(DnsFilterPolicy.matchesDomain("example.com", "*.example.com"))
        assertFalse(DnsFilterPolicy.matchesDomain("notexample.com", "example.com"))
        assertEquals("example.com", DnsFilterPolicy.normalizeDomain(" *.Example.com. "))
    }

    @Test
    fun parsesDnsQuestionAndCreatesNxDomainResponse() {
        val query = dnsQuery("blocked.example")
        val question = DnsFilterPolicy.parseQuestion(query, query.size)

        assertNotNull(question)
        assertEquals("blocked.example", question?.domain)
        assertEquals(query.size, question?.questionEnd)

        val response = DnsFilterPolicy.nxDomain(query, requireNotNull(question))
        val flags = ((response[2].toInt() and 0xff) shl 8) or (response[3].toInt() and 0xff)
        assertTrue((flags and 0x8000) != 0)
        assertEquals(3, flags and 0x000f)
        assertEquals(0, ((response[6].toInt() and 0xff) shl 8) or (response[7].toInt() and 0xff))
    }

    @Test
    fun safeSearchQuestionRewritePreservesTheClientQuestion() {
        val query = dnsQuery("www.google.com")
        val question = requireNotNull(DnsFilterPolicy.parseQuestion(query, query.size))
        val rewritten = requireNotNull(
            DnsFilterPolicy.responseName(query, query.size, question, "forcesafesearch.google.com"),
        )
        assertEquals("forcesafesearch.google.com", DnsFilterPolicy.parseQuestion(rewritten, rewritten.size)?.domain)
        rewritten[2] = (rewritten[2].toInt() or 0x80).toByte()
        val restored = requireNotNull(DnsFilterPolicy.restoreQuestionName(rewritten, "www.google.com"))
        assertEquals("www.google.com", DnsFilterPolicy.parseQuestion(restored, restored.size, allowResponse = true)?.domain)
    }

    private fun dnsQuery(domain: String): ByteArray {
        val question = java.io.ByteArrayOutputStream()
        domain.split('.').forEach { label ->
            val labelBytes = label.toByteArray(Charsets.US_ASCII)
            question.write(labelBytes.size)
            question.write(labelBytes)
        }
        question.write(byteArrayOf(0, 0, 1, 0, 1))
        return byteArrayOf(
            0x12, 0x34, 0x01, 0x00, 0x00, 0x01,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        ) + question.toByteArray()
    }
}
