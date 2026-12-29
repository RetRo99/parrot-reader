package com.retro99.cloud.implementation

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

private const val CALLBACK_PREFIX = "parrot://auth/callback"
private const val CALLBACK_TIMEOUT_MS = 5 * 60 * 1000L

internal expect fun String.decodeCloudOAuthUrlComponent(): String

/**
 * GoTrue answers a first Google sign-in whose new account the database refused with a server_error whose
 * description is "Database error saving new user". Only that is a refused new account; the text is read here and
 * never kept. (web/app cloud-config.js reads the same fact from the address.)
 */
internal fun isNewAccountRefusal(error: String?, description: String?): Boolean =
    // GoTrue encodes spaces as "+", which not every platform's decoder turns back into a space.
    error?.lowercase() == "server_error" && description?.lowercase()?.replace('+', ' ')?.contains("saving new user") == true

object CloudOAuthCallbackRegistry {
    val shared = this

    private val mutex = Mutex()
    private var pendingCode: CompletableDeferred<String>? = null
    private val log = Logger.withTag("CloudOAuth")
    private var pausedWhilePending = false

    // QA-BUG-3901: a code whose sign-in died with its process; the next process exchanges it.
    private val orphanCode = MutableStateFlow<String?>(null)
    val orphanCodeArrivals: Flow<String> = orphanCode.filterNotNull()

    fun takeOrphanCode(): String? {
        var taken: String? = null
        orphanCode.update { taken = it; null }
        return taken
    }

    /** The activity paused (the browser took the screen); counts only while a sign-in waits. */
    fun onAppPaused() {
        if (pendingCode != null) pausedWhilePending = true
    }

    /**
     * True once when the activity is back after a pause during a pending sign-in. Kept here, not in the
     * activity, so a recreated activity still knows the user left (QA-BUG-3900).
     */
    fun consumeReturnFromBrowser(): Boolean {
        val returned = pausedWhilePending && pendingCode != null
        pausedWhilePending = false
        log.d { "consumeReturnFromBrowser: returned=$returned" }
        return returned
    }

    suspend fun awaitCode(openBrowser: () -> Unit): String {
        val deferred = mutex.withLock {
            check(pendingCode == null) { "A Google sign-in is already in progress" }
            CompletableDeferred<String>().also { pendingCode = it }
        }
        pausedWhilePending = false
        orphanCode.value = null
        log.d { "awaitCode: waiting, opening browser" }

        return try {
            openBrowser()
            withTimeoutOrNull(CALLBACK_TIMEOUT_MS) {
                deferred.await()
            } ?: run {
                log.d { "awaitCode: timed out after ${CALLBACK_TIMEOUT_MS}ms" }
                throw CloudOAuthException(CloudOAuthException.Reason.TimedOut)
            }
        } finally {
            mutex.withLock {
                if (pendingCode === deferred) {
                    pendingCode = null
                }
            }
        }
    }

    fun handleRedirect(uri: String): Boolean {
        if (uri != CALLBACK_PREFIX && !uri.startsWith("$CALLBACK_PREFIX?")) return false

        val parameters = uri.substringAfter('?', missingDelimiterValue = "")
            .substringBefore('#')
            .split('&')
            .mapNotNull { parameter ->
                val parts = parameter.split('=', limit = 2)
                if (parts.size == 2) {
                    parts[0] to parts[1].decodeCloudOAuthUrlComponent()
                } else {
                    null
                }
            }
            .toMap()
        val code = parameters["code"]
        val error = parameters["error"]
        val refusedNewAccount = isNewAccountRefusal(error, parameters["error_description"])
        val deferred = pendingCode
        log.d { "handleRedirect: code=${!code.isNullOrBlank()} error=$error pending=${deferred != null}" }
        if (deferred == null) {
            if (!code.isNullOrBlank()) orphanCode.value = code
            return true
        }

        if (code.isNullOrBlank()) {
            val reason = when {
                refusedNewAccount -> CloudOAuthException.Reason.NewAccountRefused
                error?.lowercase() in setOf(null, "access_denied", "user_cancelled", "user_canceled", "cancelled") ->
                    CloudOAuthException.Reason.Cancelled
                else -> CloudOAuthException.Reason.ProviderFailure
            }
            deferred.completeExceptionally(CloudOAuthException(reason))
        } else {
            deferred.complete(code)
        }
        return true
    }

    /** `message` is intentionally ignored so caller/provider text cannot escape into diagnostics. */
    @Suppress("UNUSED_PARAMETER")
    fun cancelPending(message: String): Boolean {
        log.d { "cancelPending: pending=${pendingCode != null}" }
        return pendingCode?.completeExceptionally(
            CloudOAuthException(CloudOAuthException.Reason.Cancelled),
        ) == true
    }
}
