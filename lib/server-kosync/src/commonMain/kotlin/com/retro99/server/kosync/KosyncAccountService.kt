package com.retro99.server.kosync

import com.retro99.server.api.DuplicateServerException
import com.retro99.server.api.KosyncAccount
import com.retro99.server.api.KosyncAccounts
import com.retro99.server.api.KosyncChecked
import com.retro99.server.api.KosyncOutcome
import com.retro99.server.api.KosyncProblem
import com.retro99.server.api.KosyncPulled
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.PendingServerAccess
import com.retro99.server.api.ServerHeader
import com.retro99.server.api.addServerWithPendingAccess
import com.retro99.server.api.withPendingAccess
import com.retro99.server.api.ServerType
import com.retro99.server.api.kosyncAddress
import com.retro99.sync.domain.SyncRepository
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncScope
import com.retro99.sync.domain.SyncTriggerReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** What the KOReader sync destination calls itself in `observeDestinationIssues`. */
internal const val KOSYNC_LABEL = "KOReader sync"

/**
 * What the settings screen and the book page do with the KOReader sync account: test, sign in, create, switch, remove, pull.
 * The password is turned into the key on the spot (by [KosyncAuthenticator]) and goes no further.
 */
@Single(binds = [KosyncAccounts::class])
class KosyncAccountService(
    private val authenticator: KosyncAuthenticator,
    private val apis: KosyncApiProvider,
    @Provided private val serverRegistry: ServerRegistry,
    private val mirror: KosyncPositionOutboxMirror,
    @Provided private val syncRepository: SyncRepository,
    @Provided private val locator: KosyncBookLocator,
    @Provided private val convertedBooks: KosyncConvertedBooks,
    private val issues: KosyncIssues,
) : KosyncAccounts {

    /** Where the sync after a sign in runs, so the screen does not wait for every destination. Tests set it. */
    internal var background: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun observeAccount(): Flow<KosyncAccount?> =
        combine(serverRegistry.observeAllServers(), serverRegistry.observeAuthenticatedServers(), syncRepository.observeDestinationIssues()) { all, signedIn, issues ->
            // A server another phone set up is listed signed out: the screen then offers "Sign in again" with the address filled in (no sign-in name travels).
            val server = all.firstOrNull { it.type == ServerType.Kosync }
            Triple(server, server != null && signedIn.any { it.id == server.id }, issues)
        }.map { (server, signedIn, issues) ->
            server?.let {
                KosyncAccount(
                    serverId = it.id,
                    address = it.baseUrl,
                    username = serverRegistry.getCredentials(it.id)?.username.orEmpty(),
                    autoSync = it.enabled,
                    lastExchangeAt = it.lastConnectedAt,
                    // Off: nothing is sent or asked, so an old trouble is not the account's now. No saved login: it has to be typed again.
                    trouble = if (!signedIn) KosyncProblem.SavedLoginRefused else if (it.enabled) issues[KOSYNC_LABEL]?.let(::troubleOf) else null,
                    headers = it.headers,
                    localAddress = it.localAddress,
                )
            }
        }.distinctUntilChanged()

    /**
     * True when [input] had no scheme (so https was only a guess), the call over https reached nothing, and a KOReader sync server
     * answers the credential-free `/healthcheck` over http. Only that is ever sent over http without the person's yes: never a login.
     * A server that answered over https, even with a refusal, is never asked again over the other scheme.
     */
    private suspend fun onlyHttpAnswers(input: String, url: String, first: KosyncOutcome<*>): Boolean =
        !input.contains("://") && first is KosyncOutcome.Failed && first.problem == KosyncProblem.Unreachable &&
            apis.create("http://" + url.removePrefix("https://")).healthcheck() is KosyncResult.Success

    /** [block] marked as the guessed https try when [input] had no scheme (see [KosyncGuessedScheme]). */
    private suspend fun <T> guess(input: String, block: suspend () -> T): T =
        if (input.contains("://")) block() else withContext(KosyncGuessedScheme) { block() }

    override suspend fun testConnection(address: String, username: String, password: String): KosyncOutcome<KosyncChecked> {
        val url = kosyncAddress(address) ?: return KosyncOutcome.Failed(KosyncProblem.BadAddress)
        val first = guess(address) { test(url, username, password) }
        if (!onlyHttpAnswers(address, url, first)) return first
        // A check that sends no login only says what it found; one with a login asks first. No login ever goes over http unasked.
        return if (username.isBlank() && password.isEmpty()) KosyncOutcome.Done(KosyncChecked.OnlyHttpAnswers)
        else KosyncOutcome.Failed(KosyncProblem.OnlyHttp)
    }

    private suspend fun test(url: String, username: String, password: String): KosyncOutcome<KosyncChecked> {
        val api = apis.create(url)
        (api.healthcheck() as? KosyncResult.Failure)?.let { return KosyncOutcome.Failed(it.error.toProblem()) }
        if (username.isBlank() && password.isEmpty()) return KosyncOutcome.Done(KosyncChecked.ServerAnswers)
        return when (val result = api.authenticate(KosyncAuth(username, kosyncKey(password)))) {
            is KosyncResult.Success -> KosyncOutcome.Done(KosyncChecked.SignedInAs(username))
            is KosyncResult.Failure -> KosyncOutcome.Failed(result.error.toProblem())
        }
    }

    override suspend fun signIn(address: String, username: String, password: String): KosyncOutcome<Unit> {
        val url = kosyncAddress(address) ?: return KosyncOutcome.Failed(KosyncProblem.BadAddress)
        val first = keep(url, guess(address) { authenticator.signIn(url, username, password) })
        return if (onlyHttpAnswers(address, url, first)) KosyncOutcome.Failed(KosyncProblem.OnlyHttp) else first
    }

    override suspend fun createAccount(address: String, username: String, password: String): KosyncOutcome<Unit> {
        val url = kosyncAddress(address) ?: return KosyncOutcome.Failed(KosyncProblem.BadAddress)
        val first = keep(url, guess(address) { authenticator.signUp(url, username, password) })
        return if (onlyHttpAnswers(address, url, first)) KosyncOutcome.Failed(KosyncProblem.OnlyHttp) else first
    }

    /** The account is kept only after the server took the login; on, with the place of the book read last queued. */
    private suspend fun keep(url: String, result: KosyncResult<ServerCredentials>): KosyncOutcome<Unit> {
        val credentials = when (result) {
            is KosyncResult.Failure -> return KosyncOutcome.Failed(result.error.toProblem())
            is KosyncResult.Success -> result.value
        }
        return try {
            // What the person typed in Advanced while signing in (see pendingServerAccess) is kept with the account.
            val pending = currentCoroutineContext()[PendingServerAccess]
            val existing = serverRegistry.getAllServers().firstOrNull { it.type == ServerType.Kosync && it.baseUrl == url }
            val server = existing?.withPendingAccess(pending)?.let { if (it.enabled) it else it.copy(enabled = true) }?.also { if (it != existing) serverRegistry.updateServer(it) }
                ?: try {
                    serverRegistry.addServerWithPendingAccess(name = ServerType.Kosync.displayName, type = ServerType.Kosync, baseUrl = url)
                } catch (duplicate: DuplicateServerException) {
                    serverRegistry.getServer(duplicate.existingServerId) ?: throw duplicate
                }
            serverRegistry.saveCredentials(credentials.copy(serverId = server.id))
            mirror.accountAdded(server.id)
            // Places held for a refused login, and the one just queued, go out now and not at the next close.
            background.launch { runCatching { syncRepository.requestSync(SyncRequest(reason = SyncTriggerReason.MANUAL)) } }
            KosyncOutcome.Done(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            KosyncOutcome.Failed(KosyncProblem.Other("could not save the account (${error.message ?: error::class.simpleName})"))
        }
    }

    override suspend fun checkConnection(): KosyncOutcome<Unit> {
        val server = serverRegistry.getAllServers().firstOrNull { it.type == ServerType.Kosync }
            ?: return KosyncOutcome.Failed(KosyncProblem.Other("No KOReader sync account"))
        // Set up on another phone and not signed in here: nothing is asked of the server, the login has to be typed.
        val credentials = serverRegistry.getCredentials(server.id) ?: return KosyncOutcome.Failed(KosyncProblem.SavedLoginRefused)
        val api = apis.create(server.baseUrl)
        (api.healthcheck() as? KosyncResult.Failure)?.let { return KosyncOutcome.Failed(it.error.toProblem()) }
        return when (val result = api.authenticate(KosyncAuth(credentials.username, credentials.accessToken))) {
            is KosyncResult.Success -> KosyncOutcome.Done(Unit)
            is KosyncResult.Failure ->
                KosyncOutcome.Failed(if (result.error == KosyncError.Unauthorized) KosyncProblem.SavedLoginRefused else result.error.toProblem())
        }
    }

    override suspend fun setAutoSync(on: Boolean) {
        serverRegistry.getAuthenticatedServers().filter { it.type == ServerType.Kosync && it.enabled != on }
            .forEach { serverRegistry.updateServer(it.copy(enabled = on)) }
    }

    override suspend fun setAccess(headers: List<ServerHeader>, localAddress: String?) {
        serverRegistry.getAllServers().filter { it.type == ServerType.Kosync }
            .forEach { serverRegistry.updateServer(it.copy(headers = headers, localAddress = localAddress)) }
    }

    override suspend fun remove() {
        serverRegistry.getAllServers().filter { it.type == ServerType.Kosync }.forEach { server ->
            serverRegistry.clearCredentials(server.id)
            serverRegistry.removeServer(server.id)
        }
    }

    override suspend fun syncsBook(bookUuid: String): Boolean = !convertedBooks.isConverted(bookUuid)

    override suspend fun pullNow(bookUuid: String): KosyncPulled {
        if (serverRegistry.getAuthenticatedServers().none { it.type == ServerType.Kosync && it.enabled }) return KosyncPulled.Off
        if (!syncsBook(bookUuid)) return KosyncPulled.NotSynced
        if (locator.locate(bookUuid) == null) return KosyncPulled.NoFile
        syncRepository.requestSync(SyncRequest(reason = SyncTriggerReason.BOOK_OPEN, scope = SyncScope.Books(setOf(bookUuid))))
        val trouble = syncRepository.observeDestinationIssues().first()[KOSYNC_LABEL]
        return when {
            trouble != null -> KosyncPulled.Trouble(troubleOf(trouble))
            // The open waits a few seconds for the server: a slower answer is applied when it arrives, so nothing is known yet.
            issues.openStillWaiting -> KosyncPulled.StillChecking
            else -> KosyncPulled.Checked
        }
    }
}

/** What a failed call is, for the screens: the words are theirs. */
internal fun KosyncError.toProblem(): KosyncProblem = when (this) {
    KosyncError.Unauthorized -> KosyncProblem.WrongLogin
    KosyncError.UserExists -> KosyncProblem.UserTaken
    KosyncError.RegistrationClosed -> KosyncProblem.RegistrationClosed
    is KosyncError.InvalidRequest -> KosyncProblem.Refused
    is KosyncError.Unreachable -> if (isCertificate) KosyncProblem.CertificateNotTrusted else if (status != null) KosyncProblem.NotAnswering(status) else if (isTimeout) KosyncProblem.NotAnswering(null) else KosyncProblem.Unreachable
    is KosyncError.ServerError -> KosyncProblem.ServerError(status)
    is KosyncError.BadServer -> if (reason == KosyncBadServer.Redirected) KosyncProblem.Moved(location) else KosyncProblem.NotKosync
}

/**
 * What the sync run said (the adapter's and the coordinator's English, "KOReader sync: server not reachable, 3 waiting") as a problem.
 * shortcut: matches the texts; the day issues are typed, replace this with the type.
 */
internal fun troubleOf(issue: String): KosyncProblem {
    val text = issue.removePrefix("$KOSYNC_LABEL: ").trim()
    return when {
        text.contains("sign in again") -> KosyncProblem.SavedLoginRefused
        text.startsWith("server not reachable") ->
            Regex("""error (\d+)""").find(text)?.let { KosyncProblem.NotAnswering(it.groupValues[1].toInt()) } ?: KosyncProblem.Unreachable
        text.startsWith("server certificate not trusted") -> KosyncProblem.CertificateNotTrusted
        text.startsWith("server error") -> KosyncProblem.ServerError(Regex("""\d+""").find(text)?.value?.toInt() ?: 500)
        text.contains("is not a KOReader sync server") -> KosyncProblem.NotKosync
        text.startsWith("The server moved") -> KosyncProblem.Moved(Regex("""moved to (\S+?);""").find(text)?.groupValues?.get(1))
        text.startsWith("the server refused the request") -> KosyncProblem.Refused
        else -> KosyncProblem.Other(text)
    }
}
