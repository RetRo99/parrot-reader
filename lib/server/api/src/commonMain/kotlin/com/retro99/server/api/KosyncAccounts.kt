package com.retro99.server.api

import kotlinx.coroutines.flow.Flow

/** The one KOReader sync account, as the screens see it: no key, no password. */
data class KosyncAccount(
    val serverId: String,
    val address: String,
    val username: String,
    /** False: nothing goes to KOReader and nothing is asked of it (`ServerConfig.enabled`). */
    val autoSync: Boolean,
    /** Epoch millis of the last time the server took or gave a place; null before the first. */
    val lastExchangeAt: Long?,
    /** What the last sync run reported; null when all is well or auto sync is off. */
    val trouble: KosyncProblem?,
    /** Custom headers and local address of the server (see [ServerAccess]). */
    val headers: List<ServerHeader> = emptyList(),
    val localAddress: String? = null,
)

/** Why a step failed, in the terms the screens put into words. */
sealed interface KosyncProblem {
    /** The typed name or password was refused. The server did answer. */
    data object WrongLogin : KosyncProblem

    /** The key saved for the account was refused: sign in again. */
    data object SavedLoginRefused : KosyncProblem
    data object UserTaken : KosyncProblem
    data object RegistrationClosed : KosyncProblem

    /** The address answered with a gateway error (such as Cloudflare's 522), or timed out ([status] null). */
    data class NotAnswering(val status: Int?) : KosyncProblem

    /** The server answered over TLS with a certificate this device does not trust (a self-signed one). */
    data object CertificateNotTrusted : KosyncProblem

    /** No connection to the address at all. */
    data object Unreachable : KosyncProblem
    data object NotKosync : KosyncProblem
    data class Moved(val address: String?) : KosyncProblem
    data class ServerError(val status: Int) : KosyncProblem
    data object Refused : KosyncProblem

    /**
     * An address typed with no scheme got no answer over https but a KOReader sync server answers over http. Nothing with a login
     * was sent: the person is asked, and a login goes over http only after they agree (and the address says http://).
     */
    data object OnlyHttp : KosyncProblem

    /** Not an http(s) address; nothing was asked. */
    data object BadAddress : KosyncProblem
    data class Other(val text: String) : KosyncProblem
}

sealed interface KosyncOutcome<out T> {
    data class Done<out T>(val value: T) : KosyncOutcome<T>
    data class Failed(val problem: KosyncProblem) : KosyncOutcome<Nothing>
}

/** What a good test connection learned. */
sealed interface KosyncChecked {
    /** The address is a KOReader sync server (no login was typed). */
    data object ServerAnswers : KosyncChecked

    /** No login was typed, the address had no scheme, https got no answer and http did: nothing was sent but the credential-free check. */
    data object OnlyHttpAnswers : KosyncChecked
    data class SignedInAs(val username: String) : KosyncChecked
}

/** What "Pull now" for one book found. */
sealed interface KosyncPulled {
    /** KOReader was asked; a place that came in follows the usual rules. */
    data object Checked : KosyncPulled

    /** There is no EPUB or PDF file of the book on this device to match with KOReader. */
    data object NoFile : KosyncPulled

    /** The server had not answered when the open's wait ended; what it says is applied when it does. */
    data object StillChecking : KosyncPulled

    /** A book KOReader cannot hold: a MOBI or AZW3 that Parrot converted to EPUB on import. */
    data object NotSynced : KosyncPulled

    /** No account, or auto sync is off. */
    data object Off : KosyncPulled
    data class Trouble(val problem: KosyncProblem) : KosyncPulled
}

/**
 * What the settings screen and the book page know of KOReader sync. Implemented by `lib/server-kosync`; the screens depend
 * on this and never on the protocol client.
 */
interface KosyncAccounts {
    /** The signed-in KOReader account, or null. Emits again when its state, its trouble or its last exchange changes. */
    fun observeAccount(): Flow<KosyncAccount?>

    /** Asks the server: with no name and password only whether it is a KOReader sync server. Stores nothing. */
    suspend fun testConnection(address: String, username: String, password: String): KosyncOutcome<KosyncChecked>

    /** Signs in and keeps the account, on, with the place of the book read last queued. */
    suspend fun signIn(address: String, username: String, password: String): KosyncOutcome<Unit>

    /** Registers the name on the server and keeps the account like [signIn]. */
    suspend fun createAccount(address: String, username: String, password: String): KosyncOutcome<Unit>

    /** The saved account against its server, now: reachable, and the saved login accepted. */
    suspend fun checkConnection(): KosyncOutcome<Unit>

    suspend fun setAutoSync(on: Boolean)

    /** Saves the account server's custom headers and local address. */
    suspend fun setAccess(headers: List<ServerHeader>, localAddress: String?) {}

    /** Removes the account: its login, its entry and its trouble. Books, places and other accounts stay. */
    suspend fun remove()

    /** False for a book KOReader has no copy of to match: a MOBI or AZW3 converted to EPUB on import. */
    suspend fun syncsBook(bookUuid: String): Boolean

    /** Asks KOReader for this book's place now, as opening the book does. */
    suspend fun pullNow(bookUuid: String): KosyncPulled
}

/**
 * The address as the sync calls need it: trimmed, a scheme (https when none is typed), no trailing slash. Null when it is not
 * an http(s) address: blank, spaces inside, another scheme, no host, or a name and password in it.
 */
fun kosyncAddress(input: String): String? {
    val typed = input.trim()
    if (typed.isEmpty() || typed.any { it.isWhitespace() }) return null
    val withScheme = when {
        typed.contains("://") -> typed
        // "javascript:alert(1)" is another scheme; "nas.home:8443" and "localhost:80" are a host and a port.
        typed.contains(':') && typed.substringBefore(':').all(Char::isLetter) && typed.substringAfter(':').firstOrNull()?.isDigit() != true -> return null
        else -> "https://$typed"
    }
    val scheme = withScheme.substringBefore("://").lowercase()
    if (scheme != "http" && scheme != "https") return null
    val rest = withScheme.substringAfter("://").trimEnd('/')
    val host = rest.substringBefore('/')
    if (host.isEmpty() || host.contains('@')) return null
    return "$scheme://$rest"
}

/** True for an address typed with http://, which sends the login in the clear. */
fun isPlainHttp(input: String): Boolean = input.trim().startsWith("http://", ignoreCase = true)
