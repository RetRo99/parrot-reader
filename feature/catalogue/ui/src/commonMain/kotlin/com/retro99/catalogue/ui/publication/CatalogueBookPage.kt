package com.retro99.catalogue.ui.publication

import com.github.michaelbull.result.fold
import com.github.michaelbull.result.get
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Err
import com.retro99.base.result.AppResult
import com.retro99.base.result.AppError
import com.retro99.catalogue.domain.*
import com.retro99.catalogue.ui.browse.*
import com.retro99.catalogue.ui.navigation.CatalogueBookPlace
import com.retro99.server.api.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Screen-owned state, never the owner of a durable download. All callbacks are profile fenced. */
class CatalogueBookPage(
    private val sourceId: String,
    private val place: CatalogueBookPlace?,
    private val gateway: CatalogueBrowseGateway,
    private val library: CatalogueLibraryLookup,
    private val queue: CatalogueAcquisitionManager,
    private val scope: CoroutineScope,
    private val onCancelled: (String) -> Unit = {},
) {
    private val _state = MutableStateFlow(CatalogueBookState())
    val state = _state.asStateFlow()
    private var source: CatalogueBrowseSource? = null
    private var publications = place?.publications.orEmpty()
    private var document: CatalogueDocument? = place?.document
    private var preparing: BookFile? = null
    private var chosen: BookFile? = null
    private val allowedHosts = mutableSetOf<String>()
    private var localPermission: CompletableDeferred<Boolean>? = null
    private var rows = emptyList<CatalogueAcquisition>()
    private var libraryBooks = emptyMap<CatalogueEntryIdentity, CatalogueLibraryBook>()
    private var active = true
    private var started = false
    private val jobs = mutableListOf<Job>()
    private var requestJob: Job? = null
    private var libraryJob: Job? = null
    private var loading = true
    private data class Alternate(val target: CatalogueTarget, val publicationKey: String)
    private var alternate: Alternate? = null
    private val target get() = alternate?.target ?: place?.listing
    private val identities get() = ((publications + place?.publications.orEmpty()).map { CatalogueEntryIdentity(it.publicationKey) } + listOfNotNull(place?.listingIdentity?.let(::CatalogueEntryIdentity))).distinct()
    val announcementKeys get() = identities.map { it.publicationKey }
    private val acquisition get() = rows.lastOrNull { it.sourceId == sourceId && (it.publicationKey in identities.map { id -> id.publicationKey } || it.detailIdentity in identities.map { id -> id.publicationKey }) }

    init {
        if (place == null) _state.value = CatalogueBookState(navigation = BookNavigation.CatalogueRoot)
        else {
            jobs += scope.launch { gateway.observeSource(sourceId).collect { next ->
                if (!active) return@collect
                if (next == null || source?.let { it.profileId != next.profileId || it.address != next.address } == true) {
                    this@CatalogueBookPage.cancel(); _state.value = CatalogueBookState(closed = true); return@collect
                }
                source = next
                publish()
                if (!started) { started = true; load(place.document) }
            } }
            jobs += scope.launch { queue.observeAcquisitions().collect { next ->
                if (!active) return@collect
                rows = next
                if (acquisition?.state?.failureReason == AcquisitionFailureReason.SignIn && _state.value.signIn == null) {
                    _state.value = _state.value.copy(signIn = CatalogueSignInState())
                }
                publish()
                onReturn()
            } }
        }
    }

    private fun load(initial: CatalogueDocument? = null) {
        requestJob?.cancel()
        document = initial
        loading = true
        _state.value = _state.value.copy(loadFailed = false, loadContent = null)
        publish()
        requestJob = scope.launch {
            val answer = try {
                val session = gateway.repository(sourceId)
                if (session == null) Err(AppError.ApiError(400, CatalogueErrorKind.Unreachable.name))
                else loadDocument(session, initial)
            } catch (cancelled: CancellationException) { throw cancelled }
              catch (_: Exception) { Err(AppError.ApiError(400, CatalogueErrorKind.Unreachable.name)) }
            currentCoroutineContext().ensureActive()
            if (!active) return@launch
            loading = false
            answer.fold(success = { accept(it) }, failure = { error ->
                val problem = error.toLoadProblem()
                val content = when (problem) {
                    CatalogueLoadProblem.SignInNeeded -> CatalogueBrowseContent.SignInNeeded
                    CatalogueLoadProblem.Offline -> CatalogueBrowseContent.OfflineNone
                    CatalogueLoadProblem.RateLimited -> CatalogueBrowseContent.RateLimited
                    is CatalogueLoadProblem.Failed -> CatalogueBrowseContent.Failed(problem.reason)
                }
                _state.value = _state.value.copy(loadFailed = true, loadContent = content, signIn = if (problem == CatalogueLoadProblem.SignInNeeded) CatalogueSignInState() else null)
                publish()
            })
            refreshLibrary()
        }
    }

    private suspend fun loadDocument(session: ServerCatalogueRepository, initial: CatalogueDocument?): AppResult<CatalogueDocument> {
        val listing = initial?.let { Ok(it) } ?: session.getDocument(target!!)
        val loaded = listing.get() ?: return listing
        if (initial == null && !mayReadRedirect(loaded, required = true)) return Ok(place!!.document)
        alternate?.let { requested ->
            if (loaded.holdsPublication(requested.publicationKey)) return listing
            // A retry can get a different publication from the same URL.
            currentCoroutineContext().ensureActive()
            alternate = null
            return Ok(place!!.document)
        }
        val partial = matchingPublications(loaded).singleOrNull() ?: return listing
        val full = partial.links.firstOrNull { link ->
            link.target != null && "alternate" in link.relations &&
                (link.mediaType?.subtype == "opds-publication+json" || link.mediaType?.parameters?.get("type") == "entry")
        } ?: return listing
        val fullTarget = full.target ?: return listing
        if (fullTarget == target || full.resolvedHref == loaded.responseUrl) return listing
        val required = !partial.hasOffer()
        if (!mayReadLocal(full.resolvedHref, required)) return listing
        val detail = try { session.getDocument(fullTarget) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { Err(AppError.ApiError(400, CatalogueErrorKind.Unreachable.name)) }
        // Some providers return an author feed or an error for an otherwise usable partial entry.
        val enriched = detail.get()
        if (enriched != null && !mayReadRedirect(enriched, required)) return listing
        if (enriched?.holdsPublication(partial.publicationKey) == true || (detail.isErr && required)) {
            currentCoroutineContext().ensureActive()
            alternate = Alternate(fullTarget, partial.publicationKey)
            return detail
        }
        return listing
    }

    private fun matchingPublications(loaded: CatalogueDocument): List<CataloguePublication> {
        val available = when (loaded) {
            is CataloguePublicationDocument -> listOf(loaded.publication)
            is CatalogueFeedDocument -> loaded.publications + loaded.groups.flatMap { it.publications }
        }
        val original = place!!.publications
        return available.filter { entry -> original.any { it.publicationKey == entry.publicationKey } }
    }

    private fun accept(loaded: CatalogueDocument) {
        document = loaded
        val matched = matchingPublications(loaded)
        if (matched.isEmpty()) {
            _state.value = _state.value.copy(loadFailed = true, loadContent = CatalogueBrowseContent.Failed(CataloguePageFailure.NotFound))
            publish()
            return
        }
        publications = matched
        _state.value = _state.value.copy(loadFailed = false, loadContent = null)
        publish()
    }

    /** Called on every return to this route; lookups are not kept across reader/library visits. */
    fun onReturn() {
        if (active && place != null) {
            libraryJob?.cancel()
            libraryJob = scope.launch { refreshLibrary() }
        }
    }

    private suspend fun mayReadRedirect(document: CatalogueDocument, required: Boolean): Boolean =
        !document.fetchStatus.crossOriginPrivateNetwork || mayReadLocal(document.responseUrl, required)

    private suspend fun mayReadLocal(address: String?, required: Boolean): Boolean {
        val origin = source?.address ?: return false
        val host = localNetworkHostLeaving(origin, address.orEmpty()) ?: return true
        if (host in allowedHosts || host == localNetworkHostLeaving(origin, place!!.document.responseUrl)) return true
        if (!required) return false
        val answer = CompletableDeferred<Boolean>()
        localPermission = answer
        _state.value = _state.value.copy(localNetworkHost = host)
        try {
            return answer.await().also { if (it) allowedHosts += host }
        } finally {
            if (localPermission === answer) {
                localPermission = null
                _state.value = _state.value.copy(localNetworkHost = null)
            }
        }
    }

    fun confirmLocalNetwork() { localPermission?.complete(true) }
    fun dismissLocalNetwork() { localPermission?.complete(false) }

    fun retryLoad() { if (active && place != null) load() }

    private suspend fun refreshLibrary() {
        val found = try { library.libraryDetailsFor(sourceId, identities) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { emptyMap() }
        currentCoroutineContext().ensureActive()
        if (!active) return
        libraryBooks = found
        publish()
    }

    fun openFiles() { if (active && _state.value.files.size > 1) _state.value = _state.value.copy(chooseFile = true) }
    fun closeFiles() { _state.value = _state.value.copy(chooseFile = false) }
    fun chooseFile(ordinal: Int) {
        if (!active || preparing != null) return
        chosen = _state.value.files.firstOrNull { it.ordinal == ordinal && it.openable } ?: return
        publish()
    }

    fun download() {
        val file = (_state.value.action as? BookMainAction.Download)?.file ?: return
        val origin = source ?: return
        val listing = document ?: return
        if (!active || preparing != null) return
        preparing = file
        _state.value = _state.value.copy(chooseFile = false)
        publish()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                // Commit an accepted tap even if Back clears the page. Only the queue owns the transfer.
                val result = withContext(NonCancellable) {
                    val session = gateway.repository(sourceId) as? CatalogueAcquisitionRepository
                    val locator = session?.locate(listing, file.publication, file.choice) ?: return@withContext null
                    val listingKey = place?.listingIdentity ?: place?.publications?.singleOrNull()?.publicationKey
                    queue.request(CatalogueAcquisitionRequest(
                        sourceId, locator.publicationKey, locator.representationKey,
                        listingKey?.takeIf { it != locator.publicationKey }, locator.documentUrl,
                        file.publication.displayTitle(), file.publication.displayAuthor(), file.publication.images.firstOrNull()?.href,
                        origin.name, file.size, file.publication.rights.display(), file.publication.updated,
                        expectedProfileId = origin.profileId,
                    ))
                }
                if (!active) return@launch
                when (result) {
                    is CatalogueRequestOutcome.Queued -> if (acquisition == null) rows = rows + result.acquisition
                    is CatalogueRequestOutcome.InLibrary -> libraryBooks = libraryBooks + (
                        CatalogueEntryIdentity(file.publication.publicationKey) to
                            CatalogueLibraryBook(result.libraryBookId, null, file.mediaType?.startsWith("audio/"))
                    )
                    null -> addFailed()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (active) addFailed()
            } finally {
                preparing = null
                publish()
            }
        }
    }

    private fun addFailed() {
        requestJob?.cancel()
        _state.value = _state.value.copy(loadFailed = true, loadContent = CatalogueBrowseContent.Failed(CataloguePageFailure.CatalogueError))
    }

    fun cancelDownload() {
        val row = acquisition ?: return
        if (!active || row.state !in listOf(AcquisitionState.Waiting, AcquisitionState.Downloading)) return
        jobs += scope.launch { if (queue.cancel(row.requestId)) onCancelled(row.title) }
    }
    fun failureAction() {
        val row = acquisition ?: return
        if (!active) return
        if (row.state.failureReason == AcquisitionFailureReason.SignIn) {
            _state.value = _state.value.copy(signIn = CatalogueSignInState()); return
        }
        jobs += scope.launch {
            when {
                row.state == AcquisitionState.Interrupted -> queue.startAgain(row.requestId)
                row.state.failureReason in listOf(AcquisitionFailureReason.TooLarge, AcquisitionFailureReason.Invalid, AcquisitionFailureReason.Protected) -> queue.dismiss(row.requestId)
                row.state is AcquisitionState.Failed -> queue.retry(row.requestId)
            }
        }
    }

    fun signIn(username: String, password: String) {
        if (!active || _state.value.signIn == null || _state.value.signIn?.working == true || username.trim().isEmpty()) return
        if (plainHttp.mustAsk(source?.address, username, password)) {
            _state.value = _state.value.copy(signIn = CatalogueSignInState.askPlainHttp(source?.address))
            return
        }
        _state.value = _state.value.copy(signIn = CatalogueSignInState(working = true))
        requestJob = scope.launch {
            val account = OpdsAccountDetails(username.trim(), password)
            val result = try { gateway.checkAccount(sourceId, target, account) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { Err(AppError.ApiError(400, CatalogueErrorKind.Unreachable.name)) }
            currentCoroutineContext().ensureActive()
            if (!active) return@launch
            result.fold(success = {
                try {
                    gateway.saveAccount(sourceId, account)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    if (active) _state.value = _state.value.copy(loadFailed = true, loadContent = CatalogueBrowseContent.Failed(saveAccountProblem(failure).reason), signIn = null)
                    return@fold
                }
                if (!active) return@fold
                _state.value = _state.value.copy(signIn = null)
                queue.signedIn(sourceId)
                // The verified page belonged to an ephemeral session. Fetch it in the saved
                // session before locating a new file; the verifier's places cannot locate it.
                load()
            }, failure = { _state.value = _state.value.copy(signIn = CatalogueSignInState(wrongDetails = it.toLoadProblem() == CatalogueLoadProblem.SignInNeeded)) })
        }
    }
    private val plainHttp = PlainHttpPassword()
    fun confirmPlainHttp() {
        if (_state.value.signIn?.askPlainHttp != true) return
        plainHttp.agree()?.let { (name, password) -> signIn(name, password) }
    }
    fun declinePlainHttp() {
        if (_state.value.signIn?.askPlainHttp != true) return
        plainHttp.decline()
        _state.value = _state.value.copy(signIn = CatalogueSignInState())
    }
    fun dismissSignIn() { plainHttp.reset(); requestJob?.cancel(); _state.value = _state.value.copy(signIn = null) }
    fun navigationHandled() { _state.value = _state.value.copy(navigation = null) }
    fun readNow() {
        val state = _state.value
        val done = state.action as? BookMainAction.Done ?: return
        _state.value = state.copy(navigation = BookNavigation.Read(done.libraryBookId, audiobook = done.audiobook))
    }
    fun cancel() { active = false; requestJob?.cancel(); libraryJob?.cancel(); jobs.forEach { it.cancel() } }

    private fun publish() {
        if (!active || source == null) return
        val groups = bookFileGroups(publications)
        val files = groups.flatMap { it.files }
        val selected = chosen?.let { previous ->
            val key = previous.publication.representationKeyOf(previous.choice)
            files.firstOrNull { it.openable && it.publication.publicationKey == previous.publication.publicationKey &&
                it.publication.representationKeyOf(it.choice) == key }
        } ?: files.firstOrNull { it.best }
        val row = acquisition
        val local = libraryBooks.values.firstOrNull()
        val action = when {
            local != null -> BookMainAction.Done(local.libraryBookId, local.audiobook ?: row?.representationKey?.startsWith("audio/") ?: (selected?.mediaType?.startsWith("audio/") == true))
            row?.state == AcquisitionState.Done && row.libraryBookId != null -> BookMainAction.Done(row.libraryBookId!!, row.representationKey.startsWith("audio/"))
            row?.state == AcquisitionState.Waiting -> BookMainAction.Waiting(rows.count { it.requestId != row.requestId && it.state == AcquisitionState.Downloading })
            row?.state == AcquisitionState.Downloading -> BookMainAction.Downloading(row.bytesSoFar, row.expectedSizeBytes?.takeIf { it > 0 })
            row?.state == AcquisitionState.Checking || row?.state == AcquisitionState.Adding -> BookMainAction.Adding
            row?.state is AcquisitionState.Failed || row?.state == AcquisitionState.Interrupted -> BookMainAction.Failed(row)
            preparing != null -> BookMainAction.Preparing(preparing!!)
            _state.value.loadFailed -> null
            selected != null && document != null -> BookMainAction.Download(selected)
            selected == null && publications.any { it.hasOffer() } -> BookMainAction.Blocked(bookBlocked(publications)!!)
            loading -> BookMainAction.CheckingFiles
            else -> BookMainAction.NoDownload
        }
        _state.value = _state.value.copy(canOpenSettings = source?.isPublicPreview == false && sourceId != com.retro99.server.api.PublicCatalogueSources.BUNDLED_ID,
            catalogueName = source?.name.orEmpty(), book = publications.firstOrNull(), groups = groups, selectedOrdinal = selected?.ordinal, action = action)
    }
}

// OPDS also reports UnsupportedFormat for an empty acquisition list.
private fun CataloguePublication.hasOffer(): Boolean =
    acquisitionChoices.isNotEmpty() || unsupportedMediaType != null || when (val offer = acquisitionAction) {
        is CatalogueAcquisitionAction.OpenProviderPage -> true
        is CatalogueAcquisitionAction.NotAvailable -> offer.reason != CatalogueUnavailableReason.UnsupportedFormat
        is CatalogueAcquisitionAction.Download -> false
    }

/** A full entry answers with the book itself, or with a feed that lists it. */
internal fun CatalogueDocument.holdsPublication(key: String): Boolean = when (this) {
    is CataloguePublicationDocument -> publication.publicationKey == key
    is CatalogueFeedDocument -> (publications + groups.flatMap { it.publications }).any { it.publicationKey == key }
}
