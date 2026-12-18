package com.retro99.catalogue.ui.downloads

import com.github.michaelbull.result.fold
import com.retro99.base.nowMillis
import com.retro99.catalogue.domain.*
import com.retro99.catalogue.ui.browse.*
import com.retro99.server.api.OpdsAccountDetails
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class DownloadsState(
    val rows: List<DownloadRow> = emptyList(),
    val signInSourceId: String? = null,
    val signInCatalogue: String = "",
    val signIn: CatalogueSignInState? = null,
    val openBookId: String? = null,
    val closed: Boolean = false,
)

/** Screen-owned queue projection. Leaving never cancels an unfinished request. */
class DownloadsPage(
    private val queue: CatalogueAcquisitionManager,
    private val gateway: CatalogueBrowseGateway,
    profiles: Flow<String?>,
    private val scope: CoroutineScope,
    private val now: () -> Long = ::nowMillis,
    private val onCancelled: (String) -> Unit = {},
    private val isProfileCurrent: (String) -> Boolean = { true },
) {
    private val mutable = MutableStateFlow(DownloadsState())
    val state = mutable.asStateFlow()
    private var profile: String? = null
    private var active = true
    private val open get() = active && profile?.let(isProfileCurrent) == true
    private var expiry: Job? = null
    private var accountJob: Job? = null
    private var sourceJob: Job? = null
    private val jobs = mutableListOf<Job>()

    init {
        jobs += scope.launch { profiles.collect { next ->
            if (!active) return@collect
            if (next == null || (profile != null && next != profile)) {
                active = false; accountJob?.cancel(); sourceJob?.cancel(); expiry?.cancel()
                mutable.value = DownloadsState(closed = true)
            } else profile = next
        } }
        jobs += scope.launch {
            if (open) queue.purgeExpired()
            queue.observeAcquisitions().collect { rows ->
                if (!open) return@collect
                mutable.value = mutable.value.copy(rows = downloadsRows(rows))
                expiry?.cancel()
                val deadline = rows.filter { it.state == AcquisitionState.Done }.mapNotNull { it.completedAt }
                    .minOrNull()?.plus(CatalogueAcquisitionLimits.FINISHED_RETENTION_MILLIS)
                // The queue deletes rows strictly older than the cutoff, not equal to it.
                if (deadline != null) expiry = scope.launch { delay((deadline - now()).coerceAtLeast(0) + 1); if (open) queue.purgeExpired() }
            }
        }
    }

    fun action(requestId: String) {
        if (!open) return
        val row = state.value.rows.firstOrNull { it.acquisition.requestId == requestId } ?: return
        when (row.action) {
            DownloadAction.Open -> {
                val book = row.acquisition.libraryBookId ?: return
                mutable.value = mutable.value.copy(openBookId = book)
            }
            DownloadAction.SignIn -> {
                dismissSignIn()
                mutable.value = mutable.value.copy(signInSourceId = row.acquisition.sourceId, signInCatalogue = row.acquisition.catalogueName, signIn = CatalogueSignInState())
                sourceJob = scope.launch {
                    gateway.observeSource(row.acquisition.sourceId).collect { source ->
                        signInAddress = source?.address
                        if (source == null || source.profileId != profile) dismissSignIn()
                    }
                }
            }
            null -> Unit
            else -> jobs += scope.launch {
                when (row.action) {
                    DownloadAction.Cancel -> if (queue.cancel(requestId)) onCancelled(row.acquisition.title)
                    DownloadAction.Retry -> queue.retry(requestId)
                    DownloadAction.Dismiss -> queue.dismiss(requestId)
                    DownloadAction.StartAgain -> queue.startAgain(requestId)
                    else -> Unit
                }
            }
        }
    }

    /** Removes a failed row that offers another action; cancel removes any unfinished row and its staging file. */
    fun dismiss(requestId: String) {
        if (!open) return
        if (state.value.rows.none { it.acquisition.requestId == requestId && it.canDismiss }) return
        jobs += scope.launch { queue.cancel(requestId) }
    }

    fun signIn(username: String, password: String) {
        val sourceId = state.value.signInSourceId ?: return
        if (!open || state.value.signIn?.working == true || username.trim().isEmpty()) return
        if (plainHttp.mustAsk(signInAddress, username, password)) {
            mutable.value = mutable.value.copy(signIn = CatalogueSignInState.askPlainHttp(signInAddress))
            return
        }
        mutable.value = mutable.value.copy(signIn = CatalogueSignInState(working = true))
        accountJob = scope.launch {
            val account = OpdsAccountDetails(username.trim(), password)
            try {
                val result = gateway.checkAccount(sourceId, null, account)
                currentCoroutineContext().ensureActive()
                if (!open || state.value.signInSourceId != sourceId) return@launch
                result.fold(success = {
                    gateway.saveAccount(sourceId, account)
                    currentCoroutineContext().ensureActive()
                    if (!open) return@fold
                    queue.signedIn(sourceId)
                    dismissSignIn()
                }, failure = { mutable.value = mutable.value.copy(signIn = CatalogueSignInState(wrongDetails = it.toLoadProblem() == CatalogueLoadProblem.SignInNeeded)) })
            } catch (cancelled: CancellationException) { throw cancelled }
              catch (_: Exception) { if (active) mutable.value = mutable.value.copy(signIn = CatalogueSignInState()) }
        }
    }

    private val plainHttp = PlainHttpPassword()
    private var signInAddress: String? = null

    fun confirmPlainHttp() {
        if (state.value.signIn?.askPlainHttp != true) return
        plainHttp.agree()?.let { (name, password) -> signIn(name, password) }
    }

    fun declinePlainHttp() {
        if (state.value.signIn?.askPlainHttp != true) return
        plainHttp.decline()
        mutable.value = mutable.value.copy(signIn = CatalogueSignInState())
    }

    fun dismissSignIn() {
        accountJob?.cancel(); sourceJob?.cancel(); plainHttp.reset(); signInAddress = null
        mutable.value = mutable.value.copy(signInSourceId = null, signIn = null)
    }
    fun navigationHandled() { mutable.value = mutable.value.copy(openBookId = null) }
    fun cancel() { active = false; expiry?.cancel(); accountJob?.cancel(); sourceJob?.cancel(); jobs.forEach { it.cancel() } }
}
