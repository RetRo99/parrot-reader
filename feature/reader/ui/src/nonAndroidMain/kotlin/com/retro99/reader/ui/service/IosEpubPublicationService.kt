package com.retro99.reader.ui.service

import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.map
import com.retro99.analytics.api.Analytics
import com.retro99.base.result.AppResult
import com.retro99.books.domain.model.BookType
import com.retro99.epub.api.EpubContentsFinder
import com.retro99.reader.ui.bridge.EpubReaderBridgeRegistry
import com.retro99.reader.ui.publication.EpubPublication
import org.koin.core.annotation.Single
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

@Single(binds = [EpubPublicationService::class])
class IosEpubPublicationService(
    analytics: Analytics,
    contentsFinder: EpubContentsFinder? = null,
) : BaseEpubPublicationService(analytics, contentsFinder) {

    private var currentBookUuid: String? = null

    /** Bumped by every open: only the latest open's result may claim or clear the open book. */
    private var openToken = 0

    val bridge get() = EpubReaderBridgeRegistry.getBridge()

    override suspend fun openPublication(
        filePath: String,
        serverId: String,
        bookUuid: String,
        bookType: BookType,
    ): AppResult<EpubPublication> {
        val currentBridge = bridge
        if (currentBridge == null) {
            return createError("EPUB reader bridge not registered")
        }

        if (currentBookUuid == bookUuid) {
            return Ok(EpubPublication(currentBridge, serverId, bookUuid, bookType, filePath).withFoundContents(filePath, currentBridge.searchReadingOrder()))
        }

        // Set only once open: a second open of the same book while the first loads (Back, tap
        // again) must wait for its own, not take an Ok the view cannot draw yet.
        currentBookUuid = null
        val token = ++openToken
        currentBridge.closePublication()

        val opened: AppResult<EpubPublication> = suspendCoroutine { continuation ->
            currentBridge.openPublication(
                filePath = filePath,
                onSuccess = {
                    // A slower open of a book left before this one must not claim it.
                    if (token != openToken) return@openPublication continuation.resumeWithException(superseded())
                    currentBookUuid = bookUuid
                    continuation.resume(Ok(EpubPublication(currentBridge, serverId, bookUuid, bookType, filePath)))
                },
                onError = { errorMessage ->
                    // A late failure of an earlier open must not wipe the open book's claim.
                    if (token != openToken) return@openPublication continuation.resumeWithException(superseded())
                    currentBookUuid = null
                    continuation.resume(createError(errorMessage))
                },
            )
        }
        return opened.map { publication -> publication.withFoundContents(filePath, currentBridge.searchReadingOrder()) }
    }
}

// A replaced open ends its caller as cancelled, so a screen already showing the newer book never takes its error.
private fun superseded() = CancellationException("Superseded by a later open")
