package com.retro99.server.webdav

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.opds.api.model.OpdsBudgets
import com.retro99.opds.api.*
import com.retro99.opds.implementation.ParserFactory
import com.retro99.server.api.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.Job
import kotlin.time.Clock

/**
 * One profile/source/access session on a WebDAV server. A folder is a catalogue page (PROPFIND, Depth 1);
 * a book file is a download (GET). It uses the OPDS transport, so redirects, origins, TLS errors,
 * timeouts, response limits and the rule that an account's password goes only to the server's own
 * address all apply unchanged.
 */
class WebdavCatalogueRepository(
    private val profileId: String,
    internal val config: ServerConfig,
    private val transport: OpdsTransport,
    private val credentials: OpdsCredentialStore,
    private val access: CatalogueAccessStore,
    private val isCurrent: () -> Boolean,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val accountOverride: (() -> OpdsAccountDetails?)? = null,
    private val recordAccessUpdates: Boolean = true,
) : ServerCatalogueRepository, CatalogueAcquisitionRepository, CatalogueAccountVerifier {
    override val serverId = config.id

    private data class Owner(val profileId: String, val sourceId: String, val address: String)
    private val owner = Owner(profileId, config.id, config.baseUrl)
    private val session = Any()

    private class Target(val owner: Any, val session: Any, val url: String) : CatalogueTarget {
        override fun toString() = "CatalogueTarget(redacted)"
    }

    private val mapper = WebdavListingMapper(ParserFactory.urlResolver()) { Target(owner, session, it) }
    private val stopped = MutableStateFlow(false)
    internal val isStopped: Boolean get() = stopped.value
    private val requests = MutableStateFlow<Set<Job>>(emptySet())

    private fun currentAccount(): OpdsAccountDetails? =
        if (accountOverride == null) credentials.get(profileId, serverId) else accountOverride.invoke()

    private fun checkCurrent() {
        if (stopped.value || !isCurrent()) throw CancellationException("Catalogue session invalidated")
    }

    private suspend fun <T> request(block: suspend () -> AppResult<T>): AppResult<T> = coroutineScope {
        val job = currentCoroutineContext().job
        requests.update { it + job }
        try {
            checkCurrent()
            val result = block()
            currentCoroutineContext().ensureActive()
            checkCurrent()
            result
        } finally { requests.update { it - job } }
    }

    private fun networkRequest(url: String, root: Boolean, method: String = "GET", body: String? = null, depth: Boolean = false): OpdsRequest {
        val details = currentAccount()
        return OpdsRequest(
            url = url,
            acceptMediaTypes = if (method == "GET") listOf("*/*") else listOf("application/xml", "text/xml"),
            credentials = details?.let { OpdsCredentials.Basic(it.username, it.password) } ?: OpdsCredentials.Anonymous,
            allowCleartext = config.baseUrl.startsWith("http://", ignoreCase = true),
            isCatalogueRoot = root,
            method = method,
            body = body,
            extraHeaders = if (depth) mapOf("Depth" to "1") else emptyMap(),
            passwordOverLocalHttp = true,
            // A folder listing is one big answer; a GET here is a file the download path streams.
            maxResponseBytes = if (method == "PROPFIND") OpdsBudgets.MAX_WEBDAV_RESPONSE_BYTES else OpdsBudgets.MAX_RESPONSE_BYTES,
            // Nothing here asks the person about an address: a public server may not send the phone to a device on their network.
            refuseLocalNetworkFromPublic = true,
        )
    }

    override suspend fun getRoot() = request { load(config.baseUrl, true) }

    override suspend fun getDocument(target: CatalogueTarget) = request {
        val owned = target as? Target
        if (owned == null || owned.owner != owner) Err(AppError.ApiError(400, "ForeignCatalogueTarget")) else load(owned.url, false)
    }

    override suspend fun discoverSearch(document: CatalogueDocument): AppResult<CatalogueSearch?> = Ok(null)

    override suspend fun search(search: CatalogueSearch, query: CatalogueQuery): AppResult<CatalogueDocument> =
        Err(AppError.ApiError(400, "UnsupportedSearch"))

    override suspend fun checkAccount(target: CatalogueTarget?, account: OpdsAccountDetails): AppResult<CatalogueDocument> = request {
        val checking = WebdavCatalogueRepository(profileId, config, transport, credentials, access, isCurrent, now, accountOverride = { account }, recordAccessUpdates = false)
        if (target == null) checking.getRoot() else checking.getDocument(target)
    }

    override suspend fun checkSearchAccount(document: CatalogueDocument, query: CatalogueQuery, account: OpdsAccountDetails): AppResult<CatalogueDocument> =
        Err(AppError.ApiError(400, "UnsupportedSearch"))

    private suspend fun load(url: String, root: Boolean): AppResult<CatalogueDocument> {
        val fetched = transport.fetch(networkRequest(url, root, "PROPFIND", PROPFIND_BODY, depth = true))
        checkCurrent()
        val response = when (fetched) {
            is OpdsFetchResult.Failure -> return failure(fetched.error)
            is OpdsFetchResult.Response -> fetched
        }
        // A listing another host answered (after a redirect) is not this server's: it is not shown under its name.
        if (response.effectiveUrl.isNotEmpty() && !sameOrigin(response.effectiveUrl, config.baseUrl)) return invalid(CatalogueErrorKind.SecurityPolicy)
        val isWebPage = response.contentType?.substringBefore(';')?.trim()?.equals("text/html", ignoreCase = true) == true
        if (response.status != 207) return notAServer(isWebPage)
        // Up to 16 MiB of XML: read it off the caller's thread. Files Parrot would hide anyway do not count towards the page limit.
        val parsed = withContext(Dispatchers.Default) { parseMultistatus(response.body.decodeToString(), ::isListed) }
        val entries = when (parsed) {
            is WebdavParse.Parsed -> parsed.entries
            WebdavParse.TooManyEntries -> return invalid(CatalogueErrorKind.TooLarge)
            WebdavParse.NotMultistatus -> return notAServer(isWebPage)
            WebdavParse.Malformed, WebdavParse.DoctypeRejected -> return invalid(CatalogueErrorKind.InvalidDocument)
        }
        if (recordAccessUpdates) access.recordSuccess(profileId, serverId, currentAccount()?.username, now(), root)
        val status = CatalogueFetchStatus(now(), fromCache = false, crossOriginPrivateNetwork = false)
        return Ok(mapper.map(response.effectiveUrl.ifEmpty { url }, config.name, root, entries, status))
    }

    override fun locate(document: CatalogueDocument, publication: CataloguePublication, choice: CatalogueFileChoice): CatalogueAcquisitionLocator? {
        val context = document.context as? Target ?: return null
        if (context.session !== session) return null
        val download = choice.action as? CatalogueAcquisitionAction.Download ?: return null
        if (download.link.resolvedHref == null || publications(document).none { it === publication || it == publication }) return null
        val representation = publication.representationKeyOf(choice) ?: return null
        return CatalogueAcquisitionLocator(context.url, publication.publicationKey, representation)
    }

    /** The file is fetched by its own address, which is the publication's key; it must be on this server's own origin. */
    override suspend fun download(locator: CatalogueAcquisitionLocator, sink: CatalogueFileSink): CatalogueDownloadOutcome = coroutineScope {
        val job = currentCoroutineContext().job
        requests.update { it + job }
        try {
            checkCurrent()
            val url = locator.publicationKey
            if (!sameOrigin(url, config.baseUrl)) return@coroutineScope CatalogueDownloadOutcome.Failed(CatalogueDownloadFailure.Refused)
            val result = transport.download(networkRequest(url, false), object : OpdsDownloadSink {
                override suspend fun start(declaredLength: Long?) { checkCurrent(); sink.start(declaredLength) }
                override suspend fun write(buffer: ByteArray, length: Int) = sink.write(buffer, length)
            }, OpdsBudgets.downloadLimit(locator.representationKey.startsWith("audio/")))
            currentCoroutineContext().ensureActive()
            checkCurrent()
            when (result) {
                is OpdsDownloadResult.Complete -> CatalogueDownloadOutcome.Complete(result.bytes, result.declaredLength)
                is OpdsDownloadResult.Failure -> {
                    if (recordAccessUpdates) recordTransportFailure(result.error)
                    CatalogueDownloadOutcome.Failed(downloadFailure(result.error), result.error.declaredLength)
                }
                is OpdsDownloadResult.SinkFailure -> CatalogueDownloadOutcome.SinkFailed(result.cause)
            }
        } finally { requests.update { it - job } }
    }

    /**
     * A locator whose key ends in a slash names a folder of audio tracks (one audiobook): the folder is listed again
     * and its audio files come back in play order, each with a locator [download] takes. Any other locator is one file.
     */
    override suspend fun tracksOf(locator: CatalogueAcquisitionLocator): CatalogueTracksOutcome = coroutineScope {
        val url = locator.publicationKey
        if (!url.endsWith("/")) return@coroutineScope CatalogueTracksOutcome.SingleFile
        val job = currentCoroutineContext().job
        requests.update { it + job }
        try {
            checkCurrent()
            if (!sameOrigin(url, config.baseUrl)) return@coroutineScope CatalogueTracksOutcome.Failed(CatalogueDownloadFailure.Refused)
            val fetched = transport.fetch(networkRequest(url, false, "PROPFIND", PROPFIND_BODY, depth = true))
            currentCoroutineContext().ensureActive()
            checkCurrent()
            val response = when (fetched) {
                is OpdsFetchResult.Failure -> {
                    if (recordAccessUpdates) recordTransportFailure(fetched.error)
                    return@coroutineScope CatalogueTracksOutcome.Failed(downloadFailure(fetched.error))
                }
                is OpdsFetchResult.Response -> fetched
            }
            val refused = CatalogueTracksOutcome.Failed(CatalogueDownloadFailure.Refused)
            if (response.status != 207 || (response.effectiveUrl.isNotEmpty() && !sameOrigin(response.effectiveUrl, config.baseUrl))) return@coroutineScope refused
            val parsed = withContext(Dispatchers.Default) { parseMultistatus(response.body.decodeToString(), ::isListed) }
            val entries = (parsed as? WebdavParse.Parsed)?.entries ?: return@coroutineScope refused
            val tracks = mapper.tracks(response.effectiveUrl.ifEmpty { url }, entries)
            if (tracks.isEmpty()) refused
            else CatalogueTracksOutcome.Tracks(
                tracks.map { track -> CatalogueTrack(CatalogueAcquisitionLocator(url, track.url, "${track.mediaType.type}/${track.mediaType.subtype}#1"), track.size) },
            )
        } finally { requests.update { it - job } }
    }

    private fun publications(document: CatalogueDocument): List<CataloguePublication> = when (document) {
        is CataloguePublicationDocument -> listOf(document.publication)
        is CatalogueFeedDocument -> document.publications + document.groups.flatMap { it.publications }
    }

    private fun downloadFailure(error: OpdsTransportError): CatalogueDownloadFailure = when (error.code) {
        OpdsTransportError.Code.SIGN_IN_NEEDED -> CatalogueDownloadFailure.SignInNeeded
        OpdsTransportError.Code.RESPONSE_TOO_LARGE -> CatalogueDownloadFailure.TooLarge
        OpdsTransportError.Code.UNREACHABLE, OpdsTransportError.Code.TIMEOUT, OpdsTransportError.Code.TLS_UNTRUSTED,
        OpdsTransportError.Code.LENGTH_MISMATCH, OpdsTransportError.Code.RATE_LIMITED, OpdsTransportError.Code.SERVER_ERROR,
        OpdsTransportError.Code.SERVICE_UNAVAILABLE, OpdsTransportError.Code.REDIRECT_LIMIT, OpdsTransportError.Code.REDIRECT_LOOP,
        OpdsTransportError.Code.REDIRECT_MISSING_LOCATION -> CatalogueDownloadFailure.Connection
        else -> CatalogueDownloadFailure.Refused
    }

    private suspend fun <T> notAServer(isWebPage: Boolean): AppResult<T> {
        if (recordAccessUpdates) access.recordFailure(profileId, serverId, CatalogueErrorKind.InvalidDocument, now(), false)
        return Err(AppError.ApiError(400, if (isWebPage) WEB_PAGE_VALIDATION_ERROR else NOT_CATALOGUE_VALIDATION_ERROR))
    }

    private suspend fun <T> invalid(kind: CatalogueErrorKind): AppResult<T> {
        if (recordAccessUpdates) access.recordFailure(profileId, serverId, kind, now(), false)
        return Err(AppError.ApiError(400, kind.name))
    }

    private fun kindOf(error: OpdsTransportError): CatalogueErrorKind = when (error.code) {
        OpdsTransportError.Code.SIGN_IN_NEEDED -> CatalogueErrorKind.SignInNeeded
        OpdsTransportError.Code.SIGN_IN_METHOD_UNSUPPORTED -> CatalogueErrorKind.SignInUnsupported
        OpdsTransportError.Code.UNREACHABLE -> CatalogueErrorKind.Unreachable
        OpdsTransportError.Code.TIMEOUT -> CatalogueErrorKind.Timeout
        OpdsTransportError.Code.TLS_UNTRUSTED -> CatalogueErrorKind.Tls
        OpdsTransportError.Code.FORBIDDEN -> CatalogueErrorKind.Forbidden
        OpdsTransportError.Code.NOT_FOUND -> CatalogueErrorKind.NotFound
        OpdsTransportError.Code.RATE_LIMITED -> CatalogueErrorKind.RateLimited
        OpdsTransportError.Code.SERVER_ERROR, OpdsTransportError.Code.SERVICE_UNAVAILABLE -> CatalogueErrorKind.ServerError
        OpdsTransportError.Code.RESPONSE_TOO_LARGE -> CatalogueErrorKind.TooLarge
        else -> CatalogueErrorKind.SecurityPolicy
    }

    private suspend fun recordTransportFailure(error: OpdsTransportError) =
        access.recordFailure(profileId, serverId, kindOf(error), now(), error.status == 401 && error.isCatalogueRoot)

    private suspend fun <T> failure(error: OpdsTransportError): AppResult<T> {
        val kind = kindOf(error)
        if (recordAccessUpdates) recordTransportFailure(error)
        // A server that does not speak WebDAV answers PROPFIND with 405 or 501 (or 400): that is "not a WebDAV server", not a sign-in or a server error.
        val message = when {
            error.status == 405 || error.status == 501 || (error.code == OpdsTransportError.Code.CLIENT_ERROR && error.isCatalogueRoot) -> NOT_CATALOGUE_VALIDATION_ERROR
            !recordAccessUpdates && error.code == OpdsTransportError.Code.SIGN_IN_METHOD_UNSUPPORTED && error.isCatalogueRoot -> UNSUPPORTED_ROOT_VALIDATION_ERROR
            error.blockedByBrowser -> CatalogueErrorKind.BlockedByBrowser.name
            else -> kind.name
        }
        return Err(AppError.ApiError(error.status ?: 400, message))
    }

    internal fun stop() {
        stopped.value = true
        requests.value.forEach { it.cancel(CancellationException("Catalogue session invalidated")) }
        transport.close()
    }

    suspend fun dispose() = stop()
}

private const val WEB_PAGE_VALIDATION_ERROR = "WebPage"
private const val NOT_CATALOGUE_VALIDATION_ERROR = "NotCatalogue"
private const val UNSUPPORTED_ROOT_VALIDATION_ERROR = "SignInUnsupportedRoot"

/** A folder's name, kind and size: nothing else is asked for, so the answer stays small. */
internal const val PROPFIND_BODY =
    "<?xml version=\"1.0\" encoding=\"utf-8\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:displayname/><d:resourcetype/>" +
        "<d:getcontentlength/><d:getcontenttype/><d:getlastmodified/></d:prop></d:propfind>"

/** Two addresses on the same origin; an address whose origin cannot be read (user info, another scheme, no host) is on none. */
internal fun sameOrigin(a: String, b: String): Boolean = originOf(a).let { it != null && it == originOf(b) }

private fun originOf(url: String): String? {
    val scheme = url.substringBefore("://", "").lowercase()
    if (scheme != "https" && scheme != "http") return null
    val authority = url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').lowercase()
    if (authority.isEmpty() || '@' in authority) return null
    val hasPort = ':' in authority.substringAfterLast(']') && !authority.endsWith("]")
    return if (hasPort) "$scheme://$authority" else "$scheme://$authority:${if (scheme == "https") 443 else 80}"
}
