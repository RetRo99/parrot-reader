package com.retro99.network.implementation

import com.retro99.analytics.testing.RecordingAnalytics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.retro99.base.network.classifyNetworkFailure
import com.retro99.base.network.isNetworkFailureText
import com.retro99.base.network.isUnreachable
import com.retro99.base.result.AppError
import com.retro99.base.result.log
import com.retro99.analytics.api.DiagnosticContext

class NetworkFailureClassifierTest {

    @Test
    fun recognizesConnectionFailuresThroughCauseChainWithoutExceptionReporting() {
        val failure = classifyNetworkFailure(
            IllegalStateException("request failed", ConnectException("connection refused")),
        )

        assertEquals("connection_failed", failure.errorType)
        assertFalse(failure.isTimeout)
        assertTrue(failure.isConnectivity)
        assertTrue(failure.isExpectedFailure)
        assertFalse(
            AppError.NetworkError(
                throwable = ConnectException("connection refused"),
                isConnectivity = failure.isConnectivity,
                isTimeout = failure.isTimeout,
                isExpectedFailure = failure.isExpectedFailure,
            ).shouldReportException,
        )
    }

    @Test
    fun recognizesTimeoutAndDnsFailuresAsExpectedOutcomes() {
        val timeout = classifyNetworkFailure(SocketTimeoutException("timeout"))
        val requestTimeout = classifyNetworkFailure(HttpRequestTimeoutException("request timeout"))
        val dns = classifyNetworkFailure(IllegalStateException("request", UnknownHostException("dns")))

        assertEquals("socket_timeout", timeout.errorType)
        assertTrue(timeout.isTimeout)
        assertTrue(timeout.isExpectedFailure)
        assertEquals("connect_timeout", requestTimeout.errorType)
        assertTrue(requestTimeout.isTimeout)
        assertTrue(requestTimeout.isExpectedFailure)
        assertFalse(
            AppError.NetworkError(
                throwable = SocketTimeoutException("timeout"),
                isConnectivity = timeout.isConnectivity,
                isTimeout = timeout.isTimeout,
                isExpectedFailure = timeout.isExpectedFailure,
            ).shouldReportException,
        )
        assertEquals("dns_resolution_failed", dns.errorType)
        assertTrue(dns.isConnectivity)
        assertTrue(dns.isExpectedFailure)
    }

    // A browser's fetch() rejects with only a message when nothing answers (web).
    @Test
    fun chromeFetchFailureIsAConnectionFailure() = assertBrowserFetchFailure("Failed to fetch")

    @Test
    fun ktorFetchFailureIsAConnectionFailure() = assertBrowserFetchFailure("Fail to fetch")

    @Test
    fun firefoxFetchFailureIsAConnectionFailure() =
        assertBrowserFetchFailure("NetworkError when attempting to fetch resource.")

    @Test
    fun safariFetchFailureIsAConnectionFailure() = assertBrowserFetchFailure("Load failed")

    @Test
    fun browserFetchFailureUnderAnotherMessageIsAConnectionFailure() {
        val failure = classifyNetworkFailure(IllegalStateException("request failed", Exception("TypeError: Failed to fetch")))

        assertEquals("connection_failed", failure.errorType)
        assertTrue(failure.isConnectivity)
    }

    private fun assertBrowserFetchFailure(message: String) {
        val failure = classifyNetworkFailure(Error(message))

        assertEquals("connection_failed", failure.errorType)
        assertFalse(failure.isTimeout)
        assertTrue(failure.isConnectivity)
        assertTrue(failure.isExpectedFailure)
    }

    // iPhone: Ktor's Darwin engine throws DarwinHttpRequestException(NSError) for every NSURLError but the timeout.
    @Test
    fun iphoneOfflineIsUnreachable() = assertDarwin(-1009, "The Internet connection appears to be offline.", "network_unreachable")

    @Test
    fun iphoneUnknownHostIsUnreachable() = assertDarwin(-1003, "A server with the specified hostname could not be found.", "dns_resolution_failed")

    @Test
    fun iphoneNoServerIsUnreachable() = assertDarwin(-1004, "Could not connect to the server.", "connection_failed")

    @Test
    fun iphoneLostConnectionIsUnreachable() = assertDarwin(-1005, "The network connection was lost.", "connection_failed")

    @Test
    fun iphoneTimeoutIsATimeout() = assertDarwin(-1001, "The request timed out.", "socket_timeout")

    @Test
    fun iphoneUntrustedCertificateIsATlsFailure() {
        val failure = classifyNetworkFailure(DarwinHttpRequestException(darwin(-1202, "The certificate for this server is invalid.")))

        assertEquals("ssl_error", failure.errorType)
        assertTrue(failure.isExpectedFailure)
        assertFalse(failure.isUnreachable)
    }

    @Test
    fun iphoneCertificateTrustCodesAreCertificateFailuresButGenericTlsIsNot() {
        fun trust(code: Int) = classifyNetworkFailure(DarwinHttpRequestException(darwin(code, "x"))).isCertificateTrust
        for (code in listOf(-1201, -1202, -1203, -1204)) assertTrue(trust(code), "code $code")
        for (code in listOf(-1200, -1205, -1206)) assertFalse(trust(code), "code $code")
        assertEquals("ssl_error", classifyNetworkFailure(DarwinHttpRequestException(darwin(-1200, "x"))).errorType)
    }

    private fun darwin(code: Int, text: String) =
        "Exception in http request: Error Domain=NSURLErrorDomain Code=$code \"$text\" UserInfo={NSLocalizedDescription=$text}"

    private fun assertDarwin(code: Int, text: String, errorType: String) {
        val failure = classifyNetworkFailure(IllegalStateException("request", DarwinHttpRequestException(darwin(code, text))))

        assertEquals(errorType, failure.errorType)
        assertTrue(failure.isUnreachable)
        assertTrue(failure.isExpectedFailure)
    }

    @Test
    fun everyPhraseTheCloudListMatchedIsStillANetworkFailureText() {
        listOf(
            "offline", "failed to connect", "unknownhost", "unable to resolve", "network is unreachable",
            "fail to fetch", "failed to fetch", "unresolvedaddress", "connectexception",
            "not connected to the internet", "timeout", "timed out",
        ).forEach { phrase -> assertTrue(isNetworkFailureText("Error: ${phrase.uppercase()} here"), phrase) }
        assertTrue(isNetworkFailureText("java.net.UnknownHostException: parrot.example"))
        assertTrue(isNetworkFailureText("TypeError: Load failed"))
        assertTrue(isNetworkFailureText("NetworkError when attempting to fetch resource."))
    }

    @Test
    fun otherTextIsNotANetworkFailureText() {
        assertFalse(isNetworkFailureText("SQL private diagnostic"))
        assertFalse(isNetworkFailureText("JWT expired"))
    }

    @Test
    fun keepsUnexpectedIoFailuresActionable() {
        val failure = classifyNetworkFailure(UnexpectedStorageIOException("disk write failed"))

        assertEquals("unknown", failure.errorType)
        assertFalse(failure.isConnectivity)
        assertFalse(failure.isExpectedFailure)
        assertTrue(AppError.NetworkError(UnexpectedStorageIOException("disk write failed")).shouldReportException)
        assertFalse(AppError.ApiError(code = 401).shouldReportException)
    }

    // OPDS maps ssl_error to TLS_UNTRUSTED; a reset during the handshake must not read as unreachable.
    @Test
    fun handshakeResetIsATlsFailure() {
        assertEquals("ssl_error", classifyNetworkFailure(SSLHandshakeException("Connection reset")).errorType)
        assertEquals(
            "ssl_error",
            classifyNetworkFailure(SSLException("handshake", SocketException("Connection reset"))).errorType,
        )
    }

    // A host or path that holds a TLS word is still a DNS or connection failure.
    @Test
    fun aTlsWordInAHostNameIsNotATlsFailure() {
        assertEquals(
            "dns_resolution_failed",
            classifyNetworkFailure(UnknownHostException("Unable to resolve host \"ssl.example.com\"")).errorType,
        )
        assertEquals("connection_failed", classifyNetworkFailure(ConnectException("Failed to connect to tls.example.com/10.0.0.1:443")).errorType)
        assertEquals("unknown", classifyNetworkFailure(ClassLoadingException("boom")).errorType)
        assertEquals("ssl_error", classifyNetworkFailure(Exception("Trust anchor for certification path not found: certificate")).errorType)
    }

    @Test
    fun anySslExceptionIsATlsFailure() {
        assertEquals("ssl_error", classifyNetworkFailure(SSLException("Read error")).errorType)
        assertEquals("ssl_error", classifyNetworkFailure(SSLProtocolException("Read error")).errorType)
        assertFalse(classifyNetworkFailure(SSLException("Read error")).isUnreachable)
    }

    @Test
    fun expectedNetworkAndHttpOutcomesDoNotBecomeCrashlyticsExceptionsAtPropagationBoundary() {
        val analytics = RecordingAnalytics()

        AppError.NetworkError(ConnectException("connection refused"), isConnectivity = true)
            .log(analytics, DiagnosticContext(operation = "test"))
        AppError.NetworkError(SocketTimeoutException("timeout"), isTimeout = true)
            .log(analytics, DiagnosticContext(operation = "test"))
        AppError.ApiError(404, "not found").log(analytics, DiagnosticContext(operation = "test"))

        assertEquals(0, analytics.exceptions.size)
    }
}

private class ConnectException(message: String) : Exception(message)
private class SocketTimeoutException(message: String) : Exception(message)
private class HttpRequestTimeoutException(message: String) : Exception(message)
private class UnknownHostException(message: String) : Exception(message)
private class UnexpectedStorageIOException(message: String) : Exception(message)
private class DarwinHttpRequestException(message: String) : Exception(message)
private class SSLHandshakeException(message: String) : Exception(message)
private class ClassLoadingException(message: String) : Exception(message)
private open class SSLException(message: String, cause: Throwable? = null) : Exception(message, cause)
private class SSLProtocolException(message: String) : SSLException(message)
private class SocketException(message: String) : Exception(message)
