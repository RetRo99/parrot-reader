package com.retro99.server.kosync

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import java.security.cert.CertPathValidatorException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** QA-BUG-0161: real JVM TLS exceptions; only an untrusted certificate says so. */
class KosyncApiTlsTest {
    private fun errorOf(thrown: Exception) = runTest {
        val api = KosyncApi(HttpClient(MockEngine { throw thrown }), "https://nas.home:7200")
        error = assertIs<KosyncResult.Failure>(api.authenticate(KosyncAuth("rok", "x"))).error
    }.let { error }

    private var error: KosyncError? = null

    @Test
    fun `an untrusted certificate says the certificate is not trusted`() {
        val thrown = SSLHandshakeException("PKIX path building failed").also { it.initCause(CertPathValidatorException("Trust anchor for certification path not found.")) }

        assertEquals(KosyncError.Unreachable(null, isCertificate = true), errorOf(thrown))
    }

    @Test
    fun `any other handshake failure is the ordinary not-reachable text`() {
        assertEquals(KosyncError.Unreachable(null), errorOf(SSLHandshakeException("Received fatal alert: handshake_failure")))
    }
}
