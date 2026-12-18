package com.retro99.reader.domain.ask

import com.retro99.base.server.isLocalNetworkHost
import io.ktor.http.Url
import kotlinx.coroutines.flow.Flow

/** Why a typed-in service cannot be used. */
enum class AskConfigProblem { NO_URL, BAD_URL, INSECURE_URL, NO_MODEL, KEY_UNREADABLE }

/**
 * The AI service the reader typed in: an OpenAI-compatible [baseUrl] ("https://api.openai.com/v1", an OpenRouter or a
 * local Ollama address), a [model] name and an [apiKey] (empty for a local service that needs none).
 * The key never appears in [toString], and the class is not serializable, so no encoder can write it out by accident.
 */
data class AskServiceConfig(
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
    /** A key was stored but could not be read back (the web's sealed key lost its browser key): it has to be typed again. */
    val keyUnreadable: Boolean = false,
) {
    override fun toString(): String = "AskServiceConfig(host=${host.orEmpty()}, model=$model, key=${if (apiKey.isBlank()) "none" else "set"})"

    private val parts: UrlParts? get() = parseUrl(baseUrl.trim())

    /** The host the text and the key go to, or null when the address is not usable. */
    val host: String? get() = parts?.host

    /** The first thing wrong with the setup, or null when it can be used. */
    fun problem(): AskConfigProblem? {
        val url = baseUrl.trim()
        if (url.isEmpty()) return AskConfigProblem.NO_URL
        val parsed = parseUrl(url) ?: return AskConfigProblem.BAD_URL
        if (parsed.scheme == "http") httpAddressProblem(parsed.host)?.let { return it }
        if (model.isBlank()) return AskConfigProblem.NO_MODEL
        if (keyUnreadable) return AskConfigProblem.KEY_UNREADABLE
        return null
    }

    /** The chat endpoint: the typed address plus "/chat/completions" unless it already ends so. Null when [problem] is not null. */
    val endpoint: String?
        get() {
            if (problem() != null) return null
            val url = baseUrl.trim().trimEnd('/')
            return if (url.endsWith("/chat/completions")) url else "$url/chat/completions"
        }

    val isUsable: Boolean get() = problem() == null
}

internal class UrlParts(val scheme: String, val host: String, val port: Int)

/**
 * The scheme and host of an address as the HTTP client will read them, or null for an address that cannot be trusted to mean one thing:
 * a backslash (a slash to a browser), a user name or password (the part before "@" is not the host), spaces and control characters,
 * a missing "//" or an empty host. Parsed by Ktor's own URL parser, the one the request goes through.
 */
internal fun parseUrl(url: String): UrlParts? {
    if (url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
    val scheme = url.substringBefore("://", "").lowercase()
    if (scheme != "http" && scheme != "https") return null
    // Ktor fills an empty host with "localhost" and reads "https:///v1" as host "v1", so the host is also read from the text, and both must agree.
    val authority = url.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' }
    val written = if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
    if (written.isEmpty()) return null
    val parsed = runCatching { Url(url) }.getOrNull() ?: return null
    if (!parsed.host.equals(written, ignoreCase = true)) return null
    if (parsed.protocol.name != scheme || parsed.user != null || parsed.password != null) return null
    val host = parsed.host.removeSurrounding("[", "]").lowercase()
    if (host.isEmpty() || host.any { it == '%' || it == '@' || it == '/' || it == '?' || it == '#' }) return null
    return UrlParts(scheme, host, parsed.port)
}

/** The problem with plain http to [host]: a bare address must be on this device or network; a name is judged by the engine, on what it resolves to. */
internal fun httpAddressProblem(host: String): AskConfigProblem? {
    // 2130706433, 0177.0.0.1 and 0x7f.1 are addresses to a system lookup and look like nothing to a person.
    val numeric = host.split('.').all { it.isNotEmpty() && (it.all(Char::isDigit) || it.startsWith("0x")) }
    if (numeric && !isIpLiteral(host)) return AskConfigProblem.BAD_URL
    if (isIpLiteral(host) && !isLocalAddress(host)) return AskConfigProblem.INSECURE_URL
    return null
}

private fun canonicalIpv4(text: String): List<Int>? {
    val parts = text.split('.')
    if (parts.size != 4) return null
    val octets = parts.map { part -> part.toIntOrNull()?.takeIf { it in 0..255 && it.toString() == part } ?: return null }
    return octets
}

/** A plain dotted IPv4 address or an IPv6 address (no brackets): the forms that need no lookup. */
fun isIpLiteral(host: String): Boolean = ':' in host || canonicalIpv4(host) != null

/**
 * Whether [address] (an IP address in text form) is on this device or this network: loopback, private (10/8, 172.16/12, 192.168/16),
 * link-local, or IPv6 unique-local, link-local and loopback, and IPv4 inside IPv6. Anything else, including a name, is false.
 */
fun isLocalAddress(address: String): Boolean {
    val text = address.trim().removeSurrounding("[", "]")
    if (':' in text) return text.any { it != ':' && it != '0' } && isLocalNetworkHost(text)
    val o = canonicalIpv4(text) ?: return false
    return o[0] == 10 || o[0] == 127 || o[0] == 172 && o[1] in 16..31 || o[0] == 192 && o[1] == 168 || o[0] == 169 && o[1] == 254
}

/** Whether [address] (an IP address in text form) is this device itself: 127.0.0.0/8, ::1 and IPv4-mapped loopback. */
fun isLoopbackAddress(address: String): Boolean {
    val text = address.trim().removeSurrounding("[", "]").lowercase()
    val v4 = text.removePrefix("::ffff:")
    return canonicalIpv4(v4)?.let { it[0] == 127 } ?: (text == "::1" || text == "0:0:0:0:0:0:0:1")
}

/** What can go wrong, in words the reader's screen can name; none carries the service's own message (it may echo the question). */
enum class AskError {
    /** No service is set up yet. */
    NOT_CONFIGURED,
    /** The key was refused (401, 403). */
    UNAUTHORIZED,
    /** Too many questions, or the account is out of credit (429). */
    RATE_LIMITED,
    /** The service does not know the model, or the address is wrong (404). */
    NOT_FOUND,
    /** The service refused the request (other 4xx) or the model refused to answer. */
    REFUSED,
    /** The question and the text were more than the model takes (413, or a context-length 400). */
    TOO_LONG,
    /** The service failed (5xx). */
    SERVER,
    /** The address is http:// and does not lead to a device on this network (checked on the address it resolved to). */
    INSECURE,
    /** The service did not answer in time. */
    TIMEOUT,
    /** The service could not be reached. */
    NETWORK,
    /** The service answered with something that is not a chat answer. */
    BAD_RESPONSE,
}

/** A failure with its [error] and, for a rate limit, how many [retryAfterSeconds] the service asked to wait. */
data class AskFailure(val error: AskError, val retryAfterSeconds: Long? = null)

/** The status of a failed HTTP answer as an [AskError]; [body] is only looked at for the words "context length", never kept. */
fun mapAskStatus(status: Int, body: String = "", retryAfterSeconds: Long? = null): AskFailure = when {
    status == 401 || status == 403 -> AskFailure(AskError.UNAUTHORIZED)
    status == 404 -> AskFailure(AskError.NOT_FOUND)
    status == 408 -> AskFailure(AskError.TIMEOUT)
    status == 413 -> AskFailure(AskError.TOO_LONG)
    status == 429 -> AskFailure(AskError.RATE_LIMITED, retryAfterSeconds?.coerceIn(0, 86_400))
    status == 400 && TOO_LONG_WORDS.any { it in body.lowercase() } -> AskFailure(AskError.TOO_LONG)
    status in 400..499 -> AskFailure(AskError.REFUSED)
    status in 500..599 -> AskFailure(AskError.SERVER)
    else -> AskFailure(AskError.BAD_RESPONSE)
}

private val TOO_LONG_WORDS = listOf("context length", "context_length", "maximum context", "too many tokens", "token limit")

/** One step of a streamed answer. */
sealed interface AskEvent {
    /** More of the answer. */
    data class Delta(val text: String) : AskEvent
    /** The answer is complete. */
    data object Done : AskEvent
    /** The answer reached the size limit and was cut off here: what arrived is kept, with a note. */
    data object Truncated : AskEvent
    data class Failed(val failure: AskFailure) : AskEvent
}

/** Asks the typed-in service; the flow ends after [AskEvent.Done] or [AskEvent.Failed]. Never logs the messages or the key. */
interface AskEngine {
    fun ask(config: AskServiceConfig, messages: List<AskMessage>): Flow<AskEvent>
}

/** The typed-in service and the note about it, kept on this device only. */
interface AskSettings {
    val service: Flow<AskServiceConfig>
    suspend fun current(): AskServiceConfig
    suspend fun save(config: AskServiceConfig)
    suspend fun clear()

    /** Whether the reader has accepted that the book's text goes to [host]. */
    fun noticeAccepted(host: String): Flow<Boolean>
    suspend fun acceptNotice(host: String)
}
