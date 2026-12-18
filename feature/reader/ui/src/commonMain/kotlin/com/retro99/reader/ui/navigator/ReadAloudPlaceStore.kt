package com.retro99.reader.ui.navigator

import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.ReadAloudPlaceForgetting
import com.retro99.books.domain.usecase.GetBookByUuidUseCase
import com.github.michaelbull.result.getError
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.implementation.usecase.GetUserPreferenceUseCase
import com.retro99.preferences.implementation.usecase.RemoveUserPreferenceUseCase
import com.retro99.preferences.implementation.usecase.SaveUserPreferenceUseCase
import com.retro99.reader.domain.usecase.OtherDeviceReadingTimeUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.delay
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/**
 * Where read aloud keeps a book's sentence place (RA-12): the user's preferences, written off
 * the main thread and in order (on Android it is the encrypted file that also holds the
 * sign-in). Also when the book leaves the library and when another device last read it.
 */
@Factory
class ReadAloudPlaceStore(
    @Provided private val getUserPreference: GetUserPreferenceUseCase,
    @Provided private val saveUserPreference: SaveUserPreferenceUseCase,
    @Provided private val removeUserPreference: RemoveUserPreferenceUseCase,
    @Provided private val getBookByUuid: GetBookByUuidUseCase,
    @Provided private val otherDeviceReadingTime: OtherDeviceReadingTimeUseCase,
    @Provided private val cloudAccountRepository: CloudAccountRepository,
) {
    /** The book's [ReadAloudBook] ports for its place. */
    fun book(
        serverId: String,
        bookUuid: String,
        title: suspend () -> String?,
        cover: suspend () -> ByteArray?,
        bookType: BookType,
        language: String?,
    ): ReadAloudBook {
        val key = PreferencesKey.ReadAloudSentencePlace(serverId, bookUuid)
        val booksKey = PreferencesKey.ReadAloudSentencePlaceBooks(serverId)
        var listed = false
        return ReadAloudBook(
            bookUuid = bookUuid,
            serverId = serverId,
            bookType = bookType,
            title = title,
            cover = cover,
            language = language,
            // On the writer, so it is off the main thread and sees every write made before it.
            savedSentencePlace = { withContext(writer) { runCatching { getUserPreference<ReadAloudSentencePlace>(key) }.getOrNull() } },
            saveSentencePlace = { place ->
                writes.launch {
                    saveUserPreference(key, place)
                    // Listed under its server once, so removing the server forgets it (round 4, finding 5).
                    if (!listed) {
                        listed = true
                        val books = runCatching { getUserPreference<List<String>>(booksKey) }.getOrNull().orEmpty()
                        if (bookUuid !in books) saveUserPreference(booksKey, books + bookUuid)
                    }
                }
            },
            clearSentencePlace = { writes.launch { removeUserPreference(key) } },
            otherDeviceReadAtMs = { runCatching { otherDeviceReadingTime(serverId, bookUuid) }.getOrNull() },
            leftLibrary = merge(
                bookLeftLibrary(
                    serverId = serverId,
                    book = getBookByUuid(serverId, bookUuid),
                    lookAgain = { getBookByUuid(serverId, bookUuid).first() },
                    cloudAuth = cloudAccountRepository.observeAuthState(),
                ),
                // Deleted from this device: at once, not after the second look (round 4, finding 4).
                ReadAloudPlaceForgetting.bookUuids.filter { it == bookUuid }.map { },
            ),
        )
    }

    private companion object {
        /** One writer for every book, so writes land in the order they were made. */
        @OptIn(ExperimentalCoroutinesApi::class)
        val writer = Dispatchers.Default.limitedParallelism(1)
        val writes = CoroutineScope(SupervisorJob() + writer)
    }
}

/**
 * When read aloud's book has left this device for good, so reading stops and its place goes:
 * the book not found, and still not found when looked up again 30 s later; or, for a Parrot
 * Cloud book, a real sign-out (signed in, then signed out). An expired sign-in or a network
 * error is neither.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> bookLeftLibrary(
    serverId: String,
    book: Flow<AppResult<T>>,
    lookAgain: suspend () -> AppResult<T>,
    cloudAuth: Flow<CloudAuthState>,
): Flow<Unit> {
    // A not-found can be a moment in a sync's rewrite: the book is gone only if a fresh look,
    // 30 s later (past the next library refresh), agrees. Found again meanwhile cancels it.
    val gone = book.transformLatest { result ->
        if (result.getError() !is AppError.NotFoundError) return@transformLatest
        delay(SECOND_LOOK_DELAY_MS)
        if (lookAgain().getError() is AppError.NotFoundError) emit(Unit)
    }
    // Only Parrot Cloud's books leave with its sign-out; local and other servers' books stay.
    if (serverId != PARROT_CLOUD_SERVER_ID) return gone.take(1)
    val signedOut = cloudAuth
        .runningFold(false to false) { (_, wasSignedIn), auth -> (wasSignedIn && auth is CloudAuthState.SignedOut) to auth.isSignedIn() }
        .filter { (signedOutNow, _) -> signedOutNow }
    return merge(gone, signedOut.map { }).take(1)
}

private const val SECOND_LOOK_DELAY_MS = 30_000L

/** Signed in, an expired sign-in included: expiry is not a sign-out. */
private fun CloudAuthState.isSignedIn(): Boolean =
    this is CloudAuthState.SignedIn || this is CloudAuthState.ReauthenticationRequired || this is CloudAuthState.RefreshUnavailable
