package com.retro99.server.dropbox

import io.ktor.client.HttpClient
import kotlin.coroutines.cancellation.CancellationException

/** How a sign-in ended; one per state of the design's "What Parrot asks". */
sealed interface DropboxSignInResult {
    class Connected(val serverId: String) : DropboxSignInResult
    class Reconnected(val serverId: String) : DropboxSignInResult
    data object OtherAccount : DropboxSignInResult
    data object Refused : DropboxSignInResult
    data object TimedOut : DropboxSignInResult
    data object Offline : DropboxSignInResult
    data object Failed : DropboxSignInResult
    data object Cancelled : DropboxSignInResult
    /** No app key: Dropbox is off and nothing was contacted. */
    data object Unavailable : DropboxSignInResult
}

/**
 * The whole sign-in: open Dropbox's page, wait for the callback, trade the code, hand the grant to
 * [connect]. [openUrl] is the platform's way to show a page in the browser.
 */
class DropboxSignIn(
    private val config: DropboxConfiguration,
    private val http: () -> HttpClient,
    private val callbacks: DropboxOAuthCallbackRegistry,
    private val connect: suspend (DropboxTokenGrant, String?) -> DropboxConnectOutcome,
    private val waitMs: Long = WAIT_MS,
    private val disconnect: suspend (String) -> Unit = {},
) {
    @kotlin.concurrent.Volatile private var cancelled = false

    /**
     * [replaceAccount]: [reconnectServerId] is the server to give up, whichever account signs in now; the
     * new account becomes a server of its own and the old one is disconnected (its books leave this device).
     */
    suspend fun signIn(reconnectServerId: String?, replaceAccount: Boolean = false, openUrl: (String) -> Unit): DropboxSignInResult {
        if (!config.isConfigured) return DropboxSignInResult.Unavailable
        cancelled = false
        return try {
            val oauth = DropboxOAuth(config, http())
            val auth = oauth.beginAuthorization()
            val code = callbacks.awaitCode(auth.state, waitMs) { openUrl(auth.url) }
            when (val outcome = connect(oauth.exchangeCode(code, auth.verifier), reconnectServerId.takeUnless { replaceAccount })) {
                is DropboxConnectOutcome.Connected -> {
                    replaced(reconnectServerId, outcome.serverId, replaceAccount)
                    DropboxSignInResult.Connected(outcome.serverId)
                }
                is DropboxConnectOutcome.Reconnected -> {
                    replaced(reconnectServerId, outcome.serverId, replaceAccount)
                    DropboxSignInResult.Reconnected(outcome.serverId)
                }
                DropboxConnectOutcome.OtherAccount -> DropboxSignInResult.OtherAccount
                DropboxConnectOutcome.NoAccount -> DropboxSignInResult.Failed
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: DropboxOAuthException) {
            when (e.reason) {
                DropboxOAuthException.Reason.Cancelled ->
                    if (cancelled) DropboxSignInResult.Cancelled else DropboxSignInResult.Refused
                DropboxOAuthException.Reason.TimedOut -> DropboxSignInResult.TimedOut
                DropboxOAuthException.Reason.ProviderFailure -> DropboxSignInResult.Failed
            }
        } catch (_: DropboxException.NotConfigured) {
            DropboxSignInResult.Unavailable
        } catch (_: DropboxException.Network) {
            DropboxSignInResult.Offline
        } catch (_: DropboxException) {
            DropboxSignInResult.Failed
        } catch (_: IllegalStateException) {
            DropboxSignInResult.Failed // a sign-in is already waiting
        }
    }

    private suspend fun replaced(old: String?, new: String, replaceAccount: Boolean) {
        if (replaceAccount && old != null && old != new) disconnect(old)
    }

    /** Needs-write state: sign the same server in again; the sign-in now asks for write access. */
    suspend fun reconsentForWrite(serverId: String, openUrl: (String) -> Unit): DropboxSignInResult =
        signIn(serverId, openUrl = openUrl)

    /** The user pressed Cancel while the browser is open. */
    fun cancel() {
        cancelled = true
        callbacks.cancelPending()
    }

    companion object {
        /** A first sign-in took over five minutes on a real account. */
        const val WAIT_MS = 15 * 60 * 1000L
    }
}
