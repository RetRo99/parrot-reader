package com.retro99.parrot

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.InstallTraits
import com.retro99.base.AppInitializer
import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.database.api.library.LibrarySummary
import com.retro99.database.api.library.LibrarySummaryDatabase
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.server.api.ServerRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Tells analytics who is using Parrot and what this install looks like, from state Parrot already
 * observes:
 * - the analytics user is the Parrot Cloud account's random ID (the Supabase auth user UUID), set at
 *   start and on sign-in and cleared on sign-out or account deletion (owner, 2026-10-21). A server
 *   account (Storyteller, Audiobookshelf, OPDS) is never an identity, so signing in to a server
 *   leaves it alone;
 * - the install traits ([InstallTraits]): buckets and fixed words only.
 */
@Single(binds = [AppInitializer::class])
class AnalyticsIdentityInitializer(
    @Provided private val analytics: Analytics,
    @Provided private val cloudAccounts: CloudAccountRepository,
    @Provided private val servers: ServerRegistry,
    @Provided private val readerSettings: ReaderSettingsRepository,
    @Provided private val librarySummary: LibrarySummaryDatabase,
) : AppInitializer {
    override fun initialize() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val authStates = cloudAccounts.observeAuthState().retryAfterFailure()
        scope.syncAnalyticsUserId(analytics, authStates)
        scope.syncInstallTraits(
            analytics = analytics,
            traits = installTraits(
                authStates = authStates,
                serverTypes = servers.observeAllServers()
                    .map { list -> list.map { it.type.identifier }.toSet() }
                    .retryAfterFailure(),
                ttsEnabled = readerSettings.getReaderSettings().map { it.ttsEnabled }.retryAfterFailure(),
                library = librarySummary.observeLibrarySummary().retryAfterFailure(),
            ),
        )
    }
}

/** The analytics user for a Parrot Cloud state: the account's random ID while it is signed in. */
internal fun analyticsUserId(state: CloudAuthState): String? = when (state) {
    is CloudAuthState.SignedIn -> state.account.id
    is CloudAuthState.ReauthenticationRequired -> state.account.id
    is CloudAuthState.RefreshUnavailable -> state.account.id
    CloudAuthState.SignedOut, is CloudAuthState.AwaitingEmailVerification, CloudAuthState.RestoringSession -> null
}?.takeIf { it.isNotBlank() }

/** Sets the analytics user on every change; a session still being restored decides nothing yet. */
internal fun CoroutineScope.syncAnalyticsUserId(analytics: Analytics, authStates: Flow<CloudAuthState>): Job =
    launch {
        authStates
            .filterNot { it is CloudAuthState.RestoringSession }
            .map(::analyticsUserId)
            .distinctUntilChanged()
            .collect { analytics.setUserId(it) }
    }

internal fun installTraits(
    authStates: Flow<CloudAuthState>,
    serverTypes: Flow<Set<String>>,
    ttsEnabled: Flow<Boolean>,
    library: Flow<LibrarySummary>,
): Flow<InstallTraits> = combine(
    authStates.filterNot { it is CloudAuthState.RestoringSession },
    serverTypes,
    ttsEnabled,
    library,
) { auth, types, tts, summary ->
    InstallTraits(
        hasCloudAccount = analyticsUserId(auth) != null,
        serverTypes = types,
        libraryBookCount = summary.bookCount,
        hasEbooks = summary.mediaTypes.any { it != AUDIOBOOK },
        hasAudiobooks = summary.mediaTypes.any { it == AUDIOBOOK || it == READALOUD },
        ttsEnabled = tts,
    )
}

/** Sends the traits once they settle (a library sync changes the count many times in a row). */
@OptIn(FlowPreview::class)
internal fun CoroutineScope.syncInstallTraits(
    analytics: Analytics,
    traits: Flow<InstallTraits>,
    settleMs: Long = TRAITS_SETTLE_MS,
): Job = launch {
    traits.debounce(settleMs).distinctUntilChanged().collect { analytics.setInstallTraits(it) }
}

/**
 * A source that fails (no profile open yet, a database that cannot open) is asked again later
 * instead of ending analytics' view of it.
 */
private fun <T> Flow<T>.retryAfterFailure(): Flow<T> = retryWhen { _, _ ->
    delay(RETRY_MS)
    true
}

private const val AUDIOBOOK = "audiobook"
private const val READALOUD = "readaloud"
internal const val TRAITS_SETTLE_MS = 2_000L
private const val RETRY_MS = 30_000L
