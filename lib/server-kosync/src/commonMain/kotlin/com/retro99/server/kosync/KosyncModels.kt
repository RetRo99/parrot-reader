package com.retro99.server.kosync

/** The place the server holds for one document (`GET /syncs/progress/:document`), already checked to be a real one. */
data class KosyncRemoteProgress(
    val document: String,
    /** An EPUB XPointer, or a PDF page number as text. Never empty. */
    val progress: String,
    /** KOReader's own layout share, 0..1. Not comparable with Parrot's. */
    val percentage: Double,
    val device: String?,
    val deviceId: String?,
    /** Server clock, epoch seconds: when the server stored it, not when the person read. */
    val timestamp: Long?,
)

/** The body of `PUT /syncs/progress`. [progress] is always sent as a JSON string. */
data class KosyncPutProgress(
    val document: String,
    val progress: String,
    val percentage: Double,
    val device: String,
    val deviceId: String,
)

/** The server's answer to a PUT: `{document, timestamp}`; both may be missing on a server that says less. */
data class KosyncAck(val document: String?, val timestamp: Long?)

/** This install, as the server sees it. [id] must never be KOReader's own. */
data class KosyncDevice(val name: String, val id: String)

/** Why a server is not one Parrot can use. */
enum class KosyncBadServer {
    /** 412: the server refused the `Accept: application/vnd.koreader.v1+json` header. */
    AcceptRejected,

    /** An HTML or unreadable answer where the protocol answers JSON, or a 404 on a route that must exist. */
    NotKosync,

    /** A 3xx. Never followed: the login headers must go only to the address the person typed. */
    Redirected,
}

sealed interface KosyncError {
    /** 401: the user or key is wrong. */
    data object Unauthorized : KosyncError

    /** 402 with code 2002. */
    data object UserExists : KosyncError

    /** 402 with code 2005. */
    data object RegistrationClosed : KosyncError

    /** 403 (codes 2003, 2004): the server refused the request itself. */
    data class InvalidRequest(val code: Int?, val message: String?) : KosyncError

    /** No answer ([status] null), or a gateway answer (502, 503, 504, 52x such as Cloudflare's 522). [isCertificate]: the TLS certificate was not trusted (a self-signed server). */
    data class Unreachable(val status: Int?, val isTimeout: Boolean = false, val isCertificate: Boolean = false) : KosyncError

    /** Any other 4xx or 5xx. */
    data class ServerError(val status: Int, val code: Int?, val message: String?) : KosyncError

    /** The address answered, but not like a kosync server. */
    data class BadServer(val status: Int, val reason: KosyncBadServer, val location: String? = null) : KosyncError
}

sealed interface KosyncResult<out T> {
    data class Success<out T>(val value: T) : KosyncResult<T>
    data class Failure(val error: KosyncError) : KosyncResult<Nothing>
}
