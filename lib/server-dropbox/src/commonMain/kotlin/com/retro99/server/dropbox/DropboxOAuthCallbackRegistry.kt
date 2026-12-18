package com.retro99.server.dropbox

import io.ktor.http.parseQueryString
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

class DropboxOAuthException(val reason: Reason) : Exception("Dropbox sign-in: $reason") {
    enum class Reason { Cancelled, ProviderFailure, TimedOut }
}

/** Separate from the Parrot Cloud registry: its own address, one pending sign-in, `state` checked. */
class DropboxOAuthCallbackRegistry {
    private class Pending(val state: String, val code: CompletableDeferred<String>)

    private val mutex = Mutex()
    @Volatile private var pending: Pending? = null
    private val lost = MutableStateFlow(false)

    /**
     * True after a callback with a code came in with no sign-in waiting: the OS ended Parrot while the
     * browser was open. The verifier is deliberately not kept, so the person signs in again.
     */
    val lostSignIn: StateFlow<Boolean> = lost

    /** True once per lost sign-in, so the message shows a single time. */
    fun takeLostSignIn(): Boolean = lost.compareAndSet(true, false)

    suspend fun awaitCode(
        state: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        openBrowser: () -> Unit,
    ): String {
        val entry = mutex.withLock {
            check(pending == null) { "A Dropbox sign-in is already in progress" }
            Pending(state, CompletableDeferred()).also { pending = it }
        }
        return try {
            openBrowser()
            withTimeoutOrNull(timeoutMs) { entry.code.await() }
                ?: throw DropboxOAuthException(DropboxOAuthException.Reason.TimedOut)
        } finally {
            mutex.withLock { if (pending === entry) pending = null }
        }
    }

    /**
     * True when [uri] is a Dropbox callback address, whether or not a sign-in waits for it.
     * [replayed]: the platform handed over an old launch again (a recreated screen), so nothing new was lost.
     */
    fun handleRedirect(uri: String, replayed: Boolean = false): Boolean {
        if (!isCallback(uri)) return false
        val parameters = parseQueryString(uri.substringAfter('?', "").substringBefore('#'))
        val entry = pending
        if (entry == null) {
            if (!replayed && !parameters["code"].isNullOrBlank()) lost.value = true
            return true
        }
        val code = parameters["code"]
        val error = parameters["error"]

        when {
            // A replayed or stray callback must not cancel the sign-in that waits.
            parameters["state"] != entry.state -> Unit
            !code.isNullOrBlank() -> entry.code.complete(code)
            error == null || error == "access_denied" ->
                entry.code.completeExceptionally(DropboxOAuthException(DropboxOAuthException.Reason.Cancelled))
            else ->
                entry.code.completeExceptionally(DropboxOAuthException(DropboxOAuthException.Reason.ProviderFailure))
        }
        return true
    }

    /**
     * The web's return page ([redirectUri] with Dropbox's query), relayed by the app tab. Only that exact
     * address counts; it is then read as the phones' callback, so both take the same path.
     */
    fun handleWebRedirect(url: String, redirectUri: String): Boolean {
        if (redirectUri.isBlank() || url.substringBefore('?').substringBefore('#') != redirectUri) return false
        // Every open tab hears the relay; one with no sign-in waiting is a bystander, not a lost sign-in.
        if (pending == null) return true
        return handleRedirect(CALLBACK + "?" + url.substringAfter('?', "").substringBefore('#'))
    }

    fun cancelPending(): Boolean =
        pending?.code?.completeExceptionally(DropboxOAuthException(DropboxOAuthException.Reason.Cancelled)) == true

    private fun isCallback(uri: String): Boolean {
        val base = uri.substringBefore('?').substringBefore('#')
        return base == CALLBACK || (base.startsWith("db-") && base.endsWith("://1/connect"))
    }

    companion object {
        const val CALLBACK = "parrot://dropbox/callback"
        private const val DEFAULT_TIMEOUT_MS = 15 * 60 * 1000L
        val shared = DropboxOAuthCallbackRegistry()
    }
}
