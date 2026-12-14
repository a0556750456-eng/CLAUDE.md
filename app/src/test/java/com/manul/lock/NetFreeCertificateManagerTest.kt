package com.manul.lock

import java.security.cert.CertificateFactory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class NetFreeCertificateManagerTest {
    @Test
    fun pemAndDerProduceIdenticalInstallableDerAndFingerprint() {
        val pem = """
            -----BEGIN CERTIFICATE-----
            MIIDFzCCAf+gAwIBAgIUVylpCVVZbow+y4o39v5v3eQOSDIwDQYJKoZIhvcNAQEL
            BQAwGjEYMBYGA1UEAwwPTmV0RnJlZSBUZXN0IENBMCAXDTI2MTIxNDEzMDM1NFoY
            DzIxMjYxMTIwMTMwMzU0WjAaMRgwFgYDVQQDDA9OZXRGcmVlIFRlc3QgQ0EwggEi
            MA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIBAQC4noF74a+N01R0nVt+gTiHsgpb
            XNE3NFsTx8VQx84pGP74HSqqNG/0o4yIpaQsyUpHHcm/rR8EBrmqrgWokswBOgMD
            pQ7il6brvVEkeBjfP3RcS9WSB14UVxMDPYoEIMyenp6gMkviPWGxYG+UDF7/rD6Z
            dj4z9CwAj1GSx+G3+2WU7DNBB/OxMnvgt8NMtXi6uEc995OpM7YwcVo5sZIfVoS4
            Tzr83kOvJvXd8oER1OUEbpChRj7a8qQnxSR5lVft2E/jojPy7/8BSnCKGDFgnAry
            ww4BOcg3YORn+6PF1c0piWjzWO1XiUlAmXR3vWvSC/JjPark30v+P+GQ6YH5AgMB
            AAGjUzBRMB0GA1UdDgQWBBRHRjnQnZnFtxScBQZ7f7bHeOK5AjAfBgNVHSMEGDAW
            gBRHRjnQnZnFtxScBQZ7f7bHeOK5AjAPBgNVHRMBAf8EBTADAQH/MA0GCSqGSIb3
            DQEBCwUAA4IBAQAcWoxZYb72k9Ndr8bxSs/1Gbi49tdqboLBwO9WhdSdbg4Z2Vb3
            mu2H5QY00627rHken7xYlJRZR3eXUxKVQDq0M4KQsgYkDhn44OPCwSinLkcifUYF
            9LKInhTxMR1ZeU3wSvq09RRWbPFKJ1H8Hv9ELi+nAQgaWllZNUUvEF4IExOneH52
            dUTt/8ohk2YHauZ0izlOc7EDyq21HVxi2KZKJkRg4na0w7SMmYY/Buhp3lmHoeEj
            TntpheEq3okaUkRl/BgTCuAdakp6bB8xDKDfTd/+KDI9z/+7G2dSZO2ydBnrQPaI
            MDVnL5xglAKE3CkDGLySr99QVIMgO6/1daDk
            -----END CERTIFICATE-----
        """.trimIndent().toByteArray()
        val der = CertificateFactory.getInstance("X.509").generateCertificate(pem.inputStream()).encoded
        val fromPem = NetFreeCertificateManager.parseCertificate(pem, true)
        val fromDer = NetFreeCertificateManager.parseCertificate(der, true)
        assertArrayEquals(der, fromPem.bytes)
        assertArrayEquals(der, fromDer.bytes)
        assertEquals(fromDer.sha256, fromPem.sha256)
        assertTrue(fromPem.downloadedOverHttp)
    }

    @Test
    fun invalidCertificateIsRejected() {
        try {
            NetFreeCertificateManager.parseCertificate("not a certificate".toByteArray(), false)
            fail("Invalid certificate was accepted")
        } catch (_: java.io.IOException) {
        }
    }
}
