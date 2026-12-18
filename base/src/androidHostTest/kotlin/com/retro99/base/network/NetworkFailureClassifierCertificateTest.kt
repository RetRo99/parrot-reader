package com.retro99.base.network

import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateExpiredException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLProtocolException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0161: only a certificate-trust failure may say "certificate"; the real JVM exception types. */
class NetworkFailureClassifierCertificateTest {
    @Test
    fun `a handshake that failed on an untrusted chain is a certificate failure`() {
        val failure = classifyNetworkFailure(
            SSLHandshakeException("PKIX path building failed").initCause(CertPathValidatorException("Trust anchor for certification path not found.")),
        )

        assertEquals("ssl_error", failure.errorType)
        assertTrue(failure.isCertificateTrust)
    }

    @Test
    fun `an expired certificate is a certificate failure`() {
        val failure = classifyNetworkFailure(SSLHandshakeException("bad").initCause(CertificateExpiredException("NotAfter")))

        assertTrue(failure.isCertificateTrust)
    }

    @Test
    fun `other TLS failures stay TLS failures but are not certificate failures`() {
        for (e in listOf(SSLHandshakeException("Connection reset"), SSLHandshakeException("Received fatal alert: handshake_failure"), SSLProtocolException("Read error"), SSLException("Unsupported or unrecognized SSL message"))) {
            val failure = classifyNetworkFailure(e)
            assertEquals("ssl_error", failure.errorType)
            assertFalse(failure.isCertificateTrust, e.message)
        }
    }

    /** QA-BUG-0331: a certificate for another host name is the certificate's fault, not "couldn't reach". */
    @Test
    fun `a certificate for another host name is a certificate failure`() {
        val failure = classifyNetworkFailure(SSLPeerUnverifiedException("Hostname books.example.org not verified:\n    certificate: sha256/abc\n    DN: CN=other.example.org"))

        assertEquals("ssl_error", failure.errorType)
        assertTrue(failure.isCertificateTrust)
    }

    @Test
    fun `a peer unverified failure wrapped in a handshake failure is a certificate failure`() {
        val failure = classifyNetworkFailure(SSLHandshakeException("bad").initCause(SSLPeerUnverifiedException("Hostname x not verified")))

        assertTrue(failure.isCertificateTrust)
    }
}
