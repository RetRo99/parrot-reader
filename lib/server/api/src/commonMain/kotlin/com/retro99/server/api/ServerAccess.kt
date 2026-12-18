package com.retro99.server.api

import io.ktor.http.Url
import kotlinx.serialization.Serializable
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** One custom HTTP header a person set on a server. The value is a secret: never printed. */
@Serializable
data class ServerHeader(val name: String, val value: String) {
    override fun toString(): String = "ServerHeader(name=$name, value=***)"
}

/** Why a header cannot be saved. The screen turns each into a sentence. */
sealed interface HeaderProblem {
    data object NameEmpty : HeaderProblem
    data object NameInvalid : HeaderProblem
    data object NameTooLong : HeaderProblem
    /** Parrot sets this header itself for this kind of server. */
    data class Reserved(val name: String) : HeaderProblem
    /** A browser does not let a page set this header. */
    data class BrowserForbidden(val name: String) : HeaderProblem
    data object ValueEmpty : HeaderProblem
    data object ValueInvalid : HeaderProblem
    data object ValueTooLong : HeaderProblem
    data class Duplicate(val name: String) : HeaderProblem
    data object TooMany : HeaderProblem
}

data class TypedHeaders(val headers: List<ServerHeader>, val problem: HeaderProblem?)

object ServerHeaders {
    const val MAX_HEADERS = 10
    private const val MAX_NAME = 64
    private const val MAX_VALUE = 2000

    private val alwaysReserved = setOf(
        "host", "content-length", "content-type", "content-encoding", "transfer-encoding", "connection",
        "keep-alive", "upgrade", "te", "trailer", "expect", "range", "accept-encoding",
    )

    /** What a browser's fetch refuses to set (the Fetch standard's forbidden request-header names). */
    private val browserForbidden = setOf(
        "accept-charset", "accept-encoding", "access-control-request-headers", "access-control-request-method",
        "connection", "content-length", "cookie", "cookie2", "date", "dnt", "expect", "host", "keep-alive",
        "origin", "referer", "set-cookie", "te", "trailer", "transfer-encoding", "upgrade", "via",
    )

    /** Headers Parrot sends itself for [type], which a custom header must not replace. */
    fun reservedFor(type: ServerType): Set<String> = alwaysReserved + when (type) {
        ServerType.Audiobookshelf, ServerType.Storyteller, ServerType.Opds, ServerType.Webdav -> setOf("authorization")
        ServerType.Kosync -> setOf("accept", "x-auth-user", "x-auth-key")
        else -> emptySet()
    }

    /** False for the kinds of server that have no such setting. */
    fun supports(type: ServerType): Boolean =
        type == ServerType.Audiobookshelf || type == ServerType.Storyteller || type == ServerType.Opds || type == ServerType.Webdav || type == ServerType.Kosync

    /** The first problem with adding [candidate] to [existing], or null. [browser] is true on the web. */
    fun problemWith(existing: List<ServerHeader>, candidate: ServerHeader, type: ServerType, browser: Boolean): HeaderProblem? {
        val name = candidate.name
        val lower = name.lowercase()
        return when {
            name.isEmpty() -> HeaderProblem.NameEmpty
            name.length > MAX_NAME -> HeaderProblem.NameTooLong
            !name.all(::isTokenChar) -> HeaderProblem.NameInvalid
            lower in reservedFor(type) -> HeaderProblem.Reserved(name)
            browser && (lower in browserForbidden || lower.startsWith("sec-") || lower.startsWith("proxy-")) -> HeaderProblem.BrowserForbidden(name)
            candidate.value.isEmpty() -> HeaderProblem.ValueEmpty
            candidate.value.length > MAX_VALUE -> HeaderProblem.ValueTooLong
            !candidate.value.all { it in ' '..'~' } -> HeaderProblem.ValueInvalid
            existing.any { it.name.equals(name, ignoreCase = true) } -> HeaderProblem.Duplicate(name)
            existing.size >= MAX_HEADERS -> HeaderProblem.TooMany
            else -> null
        }
    }

    /** [headers] with the row typed in the name and value fields: nothing typed leaves them, a half-typed or invalid row is a [problem]. */
    fun withTyped(headers: List<ServerHeader>, name: String, value: String, type: ServerType, browser: Boolean): TypedHeaders {
        val candidate = ServerHeader(name.trim(), value.trim())
        if (candidate.name.isEmpty() && candidate.value.isEmpty()) return TypedHeaders(headers, null)
        val found = problemWith(headers, candidate, type, browser)
        return if (found == null) TypedHeaders(headers + candidate, null) else TypedHeaders(headers, found)
    }

    /** The first problem in a whole list, or null. */
    fun check(headers: List<ServerHeader>, type: ServerType, browser: Boolean): HeaderProblem? {
        headers.forEachIndexed { index, header ->
            problemWith(headers.take(index), header, type, browser)?.let { return it }
        }
        return null
    }

    private fun isTokenChar(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "!#$%&'*+-.^_`|~"
}

/**
 * How requests to a server are changed by what the person set on it: custom headers, and a local
 * address that is used instead of the main one while it answers. Implemented over the registry;
 * [NoServerAccess] changes nothing.
 *
 * Rules (the custom headers are for the outside proxy, the local address is a LAN shortcut):
 * - custom headers go only to the main address of the one server they belong to, never to its local address;
 * - the local address is used only on Wi-Fi or Ethernet (never mobile data) and only when it is a LAN address
 *   ([isLanHost]); the reachability probe carries no headers and no credentials.
 */
interface ServerAccess {
    /**
     * What to do to a request for [url]: the headers of the registered server whose main address holds it
     * (same scheme, host, port and base path; none for any other address), and [url] moved from that
     * server's main address to its local one while the local one is in use (then without headers).
     * A server that is not saved yet can be named with [pendingServerAccess].
     */
    suspend fun forRequest(url: String): RequestAccess

    /** The local address of [serverId] was refused or lost in the middle of a request: ask again next time. */
    fun localFailed(serverId: String)
}

/**
 * The outcome of [ServerAccess.forRequest]. [localOf] is the server whose local address [url] was moved to; then
 * [headers] is empty and [mainUrl] with [mainHeaders] is what a retry on the main address sends.
 */
data class RequestAccess(
    val url: String,
    val headers: List<ServerHeader> = emptyList(),
    val localOf: String? = null,
    val mainUrl: String = url,
    val mainHeaders: List<ServerHeader> = headers,
)

object NoServerAccess : ServerAccess {
    override suspend fun forRequest(url: String) = RequestAccess(url)
    override fun localFailed(serverId: String) = Unit
}

/**
 * A server the person is adding and has not saved yet: requests made inside
 * `withContext(pendingServerAccess(...))` get its headers and local address like a saved server's
 * (the connection test, the sign-in).
 */
class PendingServerAccess(val config: ServerConfig) : AbstractCoroutineContextElement(Key) {
    /** Set by whoever keeps answers about this server; run when the add ends ([withPendingServerAccess]). */
    var onFinished: (suspend () -> Unit)? = null

    companion object Key : CoroutineContext.Key<PendingServerAccess>
}

fun pendingServerAccess(type: ServerType, baseUrl: String, headers: List<ServerHeader>, localAddress: String?): CoroutineContext.Element =
    // The id carries the address: what is remembered about one server being added is never used for another.
    PendingServerAccess(ServerConfig("$PENDING_SERVER_ID:${type.name}:$baseUrl", "", type, baseUrl, 0L, headers = headers, localAddress = localAddress))

const val PENDING_SERVER_ID = "pending"

/** [call] inside [pendingServerAccess]; whatever was remembered about the server is dropped when it ends, done or failed. */
suspend fun <T> withPendingServerAccess(type: ServerType, baseUrl: String, headers: List<ServerHeader>, localAddress: String?, call: suspend () -> T): T {
    val element = pendingServerAccess(type, baseUrl, headers, localAddress) as PendingServerAccess
    try {
        return kotlinx.coroutines.withContext(element) { call() }
    } finally {
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { element.onFinished?.invoke() }
    }
}

/**
 * [this], just created for [type] at [baseUrl], with the headers and local address the person typed while adding it
 * ([PendingServerAccess] in the caller's context). Unchanged when there is none for this very server.
 */
fun ServerConfig.withPendingAccess(pending: PendingServerAccess?): ServerConfig {
    val typed = pending?.config ?: return this
    if (typed.type != type || !com.retro99.base.server.ServerAddress.sameServer(typed.baseUrl, baseUrl)) return this
    return copy(headers = typed.headers.ifEmpty { headers }, localAddress = typed.localAddress ?: localAddress)
}

/**
 * What the form keeps of the [headers] typed for [previous] once the person edits the address to [new]: all of them while the
 * host stays (a path or scheme fix), none for another host (a secret typed for one host must not go to the next one).
 * Nothing typed in the address yet keeps them.
 */
fun headersAfterAddressChange(headers: List<ServerHeader>, previous: String, new: String): List<ServerHeader> =
    if (headers.isEmpty() || previous.isBlank() || addressHost(previous) == addressHost(new)) headers else emptyList()

private fun addressHost(address: String): String =
    address.trim().substringAfter("://", address.trim()).substringBefore('/').substringBefore('?').substringBefore('#')
        .substringAfterLast('@').let { if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':') }.lowercase()

/** [ServerRegistry.addServer], keeping what the person typed in Advanced while adding it (see [pendingServerAccess]). */
suspend fun ServerRegistry.addServerWithPendingAccess(name: String, type: ServerType, baseUrl: String, instanceIds: List<String> = emptyList()): ServerConfig {
    val added = addServer(name, type, baseUrl, instanceIds)
    val withAccess = added.withPendingAccess(kotlin.coroutines.coroutineContext[PendingServerAccess])
    if (withAccess != added) updateServer(withAccess)
    return withAccess
}

/** Why a typed local address is not accepted. The screen turns each into a sentence. */
enum class LocalAddressProblem { NotAnAddress, NotOnTheLocalNetwork }

/** The saved local address, normalised, or null when [input] is blank or not an http(s) address. */
fun normalizeLocalAddress(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
    val scheme = withScheme.substringBefore("://").lowercase()
    if (scheme != "http" && scheme != "https") return null
    return withScheme.trimEnd('/').takeIf { com.retro99.base.server.ServerAddress.isValid(it) }
}

/** The first reason [normalized] (from [normalizeLocalAddress]) cannot be a local address, or null. */
fun localAddressProblem(normalized: String?): LocalAddressProblem? = when {
    normalized == null -> LocalAddressProblem.NotAnAddress
    !isLanAddress(normalized) -> LocalAddressProblem.NotOnTheLocalNetwork
    else -> null
}

/** True when [url]'s host is a LAN address: see [isLanHost]. The host is the one a client connects to (Ktor's reading), never a part of the userinfo, path or tail. */
fun isLanAddress(url: String): Boolean {
    // A backslash is a slash to some parsers and not to others: the host would then depend on the parser.
    if ('\\' in url) return false
    val host = try { Url(url.trim()).host } catch (_: Exception) { return false }
    return isLanHost(host)
}

/**
 * A private or link-local host: IPv4 10/8, 172.16/12, 192.168/16 and 169.254/16 (written as plain decimal octets: a
 * leading zero reads as octal to some resolvers, so it is refused); IPv6 unique-local fc00::/7 and link-local
 * fe80::/10; and the names `.local`, `.lan` and `.home.arpa`. A name is only a candidate: whoever uses it resolves
 * it first and needs every address to pass this check again. Anything else is not trusted to be on the home network.
 */
fun isLanHost(rawHost: String): Boolean {
    val host = rawHost.trim().trim('[', ']').lowercase().trimEnd('.')
    if (host.isEmpty()) return false
    if (':' in host) {
        // "::1" (the device itself) and "::ffff:a.b.c.d" (an IPv4 address in disguise) have no such first group.
        val group = host.substringBefore(':').takeIf { it.isNotEmpty() }?.toIntOrNull(16) ?: return false
        return group in 0xfc00..0xfdff || group in 0xfe80..0xfebf
    }
    val parts = host.split('.')
    if (parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all { it in '0'..'9' } && (p.length == 1 || p[0] != '0') && p.toInt() <= 255 }) {
        val a = parts[0].toInt()
        val b = parts[1].toInt()
        return a == 10 || a == 172 && b in 16..31 || a == 192 && b == 168 || a == 169 && b == 254
    }
    return host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa")
}
