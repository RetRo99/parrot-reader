package com.retro99.base.network

data class NetworkFailureClassification(
    val errorType: String,
    val isTimeout: Boolean,
    val isConnectivity: Boolean,
    val isExpectedFailure: Boolean,
    /** A TLS failure whose cause is the server's certificate not being trusted (not any TLS failure): QA-BUG-0161. */
    val isCertificateTrust: Boolean = false,
)

/** True when the failure means the server or the internet could not be reached in time. */
val NetworkFailureClassification.isUnreachable: Boolean get() = isConnectivity || isTimeout

/**
 * The one rule for "was this a network failure, and which kind" (Android, iPhone, web).
 * Classifies expected transport failures without placing throwable messages in telemetry.
 */
fun classifyNetworkFailure(throwable: Throwable): NetworkFailureClassification {
    val causes = generateSequence(throwable) { it.cause }.take(MAX_CAUSE_DEPTH).toList()
    val typeNames = causes.mapNotNull { it::class.simpleName?.lowercase() }.toSet()
    val text = causes.joinToString("\n") { it.message.orEmpty() }.lowercase()
    return classify(typeNames, text)
}

/** The same rule for an error kept only as text (a stored sync error, a sign-in error's description). */
fun isNetworkFailureText(text: String): Boolean = text.lowercase().let { lower ->
    classify(KNOWN_TYPES.filterTo(mutableSetOf()) { it in lower }, lower).isUnreachable
}

private fun classify(typeNames: Set<String>, text: String): NetworkFailureClassification {
    fun matches(types: Set<String>, phrases: List<String>) = typeNames.any { it in types } || phrases.any { it in text }
    return when {
        matches(CONNECT_TIMEOUT_TYPES, emptyList()) ->
            NetworkFailureClassification("connect_timeout", isTimeout = true, isConnectivity = false, isExpectedFailure = true)

        matches(SOCKET_TIMEOUT_TYPES, TIMEOUT_PHRASES) ->
            NetworkFailureClassification("socket_timeout", isTimeout = true, isConnectivity = false, isExpectedFailure = true)

        // Before connection: an SSLHandshakeException("Connection reset") is a TLS failure (OPDS TLS_UNTRUSTED).
        // Only class names and iPhone's TLS codes here: a message's words can be a host name ("ssl.example.com").
        typeNames.any { it.startsWith("ssl") } || matches(TLS_FAILURE_TYPES, TLS_CODES) ->
            if (typeNames.any { it in CERTIFICATE_TYPES } || CERTIFICATE_CODES.any { it in text }) certificateFailure else tlsFailure

        matches(DNS_FAILURE_TYPES, DNS_PHRASES) ->
            NetworkFailureClassification("dns_resolution_failed", isTimeout = false, isConnectivity = true, isExpectedFailure = true)

        matches(ROUTE_FAILURE_TYPES, ROUTE_PHRASES) ->
            NetworkFailureClassification("network_unreachable", isTimeout = false, isConnectivity = true, isExpectedFailure = true)

        matches(CONNECTION_FAILURE_TYPES, CONNECTION_PHRASES + BROWSER_FETCH_FAILURES) ->
            NetworkFailureClassification("connection_failed", isTimeout = false, isConnectivity = true, isExpectedFailure = true)

        TLS_PHRASES.any { it in text } -> tlsFailure

        text.contains("broken pipe") ->
            NetworkFailureClassification("broken_pipe", isTimeout = false, isConnectivity = true, isExpectedFailure = true)

        else ->
            NetworkFailureClassification("unknown", isTimeout = false, isConnectivity = false, isExpectedFailure = false)
    }
}

// Exception class names, lowercase.
private val CONNECT_TIMEOUT_TYPES = setOf("connecttimeoutexception", "httprequesttimeoutexception")
private val SOCKET_TIMEOUT_TYPES = setOf("sockettimeoutexception")
private val DNS_FAILURE_TYPES = setOf("unknownhostexception", "unresolvedaddressexception")
private val ROUTE_FAILURE_TYPES = setOf("noroutetohostexception")
private val CONNECTION_FAILURE_TYPES = setOf("connectexception", "connectionexception")
private val TLS_FAILURE_TYPES = setOf("sslhandshakeexception", "sslpeerunverifiedexception")
private val KNOWN_TYPES = CONNECT_TIMEOUT_TYPES + SOCKET_TIMEOUT_TYPES + DNS_FAILURE_TYPES + ROUTE_FAILURE_TYPES +
    CONNECTION_FAILURE_TYPES + TLS_FAILURE_TYPES

// Message words, lowercase. iPhone's Ktor engine reports an NSError: `NSURLErrorDomain Code=-1009 "..."`.
private val TIMEOUT_PHRASES = listOf("timeout", "timed out", "code=-1001")
private val DNS_PHRASES = listOf(
    "unable to resolve", "host not found", "unknownhost", "unresolvedaddress",
    "code=-1003", "hostname could not be found",
)
private val ROUTE_PHRASES = listOf(
    "network is unreachable", "offline", "not connected to the internet", "code=-1009",
)
private val CONNECTION_PHRASES = listOf(
    "connection refused", "connection reset", "failed to connect", "connectexception",
    "code=-1004", "could not connect to the server", "code=-1005", "network connection was lost",
)
private val TLS_CODES = (1200..1206).map { "code=-$it" }
private val TLS_PHRASES = listOf("ssl", "tls", "certificate")
// JVM: the cause under an SSLHandshakeException. iPhone: bad date, untrusted, unknown root, not yet valid (-1200 is any TLS failure).
private val CERTIFICATE_TYPES = setOf(
    "certpathvalidatorexception", "certpathbuilderexception", "certificateexception", "certificateexpiredexception",
    "certificatenotyetvalidexception", "validatorexception",
    // QA-BUG-0331: a certificate for another host name (OkHttp "Hostname x not verified"); iPhone reports it as -1202.
    "sslpeerunverifiedexception",
)
private val CERTIFICATE_CODES = (1201..1204).map { "code=-$it" }
private val certificateFailure = NetworkFailureClassification("ssl_error", isTimeout = false, isConnectivity = false, isExpectedFailure = true, isCertificateTrust = true)
private val tlsFailure = NetworkFailureClassification("ssl_error", isTimeout = false, isConnectivity = false, isExpectedFailure = true)

// What a browser's fetch() says when it gets no answer: Chromium, Ktor's wrapper of it, Firefox, Safari.
// web/app/src/wasmJsMain/resources/server-notice.mjs keeps the same list (NO_ANSWER); web/tools/server-notice-check.mjs compares them.
val BROWSER_FETCH_FAILURES = listOf("failed to fetch", "fail to fetch", "networkerror when attempting to fetch resource", "load failed")

private const val MAX_CAUSE_DEPTH = 8
