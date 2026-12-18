package com.retro99.books.domain.usecase

import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.BookFileTransferManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.timeout
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Downloads a library book's Parrot Cloud copy of one media type to this device, as book
 * details' Download does, and returns once that download has ended: true unless it failed,
 * was cancelled, or could not start. A reader opened on a book only in Parrot Cloud (Resume)
 * uses it, so it opens the book instead of saying the book is not here. It also returns false
 * when the transfer makes no progress for [NO_PROGRESS_LIMIT] (offline, a retry backoff, a
 * stalled server); the download itself stays queued, only the caller stops waiting.
 */
fun interface ParrotCloudCopyFetcher {
    suspend fun fetch(libraryBookId: String, mediaType: String): Boolean
}

@Factory(binds = [ParrotCloudCopyFetcher::class])
class FetchParrotCloudCopyUseCase(
    @Provided private val transferManager: BookFileTransferManager,
) : ParrotCloudCopyFetcher {
    override suspend fun fetch(libraryBookId: String, mediaType: String): Boolean =
        transferManager.downloadFromParrotCloud(libraryBookId, mediaType, NO_PROGRESS_LIMIT)

    companion object {
        /** How long the reader waits for a transfer that neither moves nor ends. */
        val NO_PROGRESS_LIMIT = 30.seconds
    }
}

/**
 * Downloads a library book's Parrot Cloud copy and waits until that download ends: true unless
 * it failed, was cancelled or could not start. A transfer that leaves the list has ended too; the
 * caller then looks for the device copy. With a [noProgressLimit], false once nothing moved for
 * that long (the download stays queued); without one it waits as long as the download runs.
 */
@OptIn(FlowPreview::class)
internal suspend fun BookFileTransferManager.downloadFromParrotCloud(
    libraryBookId: String,
    mediaType: String,
    noProgressLimit: Duration?,
): Boolean {
    if (!supportsDownload(PARROT_CLOUD_SERVER_ID)) return false
    val transferId = try {
        enqueueDownload(PARROT_CLOUD_SERVER_ID, libraryBookId, mediaType)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        return false
    }
    // shortcut: no connectivity signal in this module, so "offline" is "no change for the
    // limit"; watch a network monitor here if one is added.
    val last = try {
        observeForBook(PARROT_CLOUD_SERVER_ID, libraryBookId)
            .map { transfers -> transfers.firstOrNull { transfer -> transfer.transferId == transferId } }
            // Only bytes moving or an end restart the limit: a retry loop changes state and attempt without either.
            .distinctUntilChangedBy { transfer -> transfer?.let { it.bytesTransferred to it.hasEnded } }
            .let { transfers -> noProgressLimit?.let(transfers::timeout) ?: transfers }
            .first { transfer -> transfer == null || transfer.hasEnded }
    } catch (_: TimeoutCancellationException) {
        // A caller's own withTimeout cancelled this coroutine: pass it on. Only the limit above means false.
        currentCoroutineContext().ensureActive()
        return false
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        return false
    }
    return last == null || last.state == BookFileTransfer.COMPLETED
}
