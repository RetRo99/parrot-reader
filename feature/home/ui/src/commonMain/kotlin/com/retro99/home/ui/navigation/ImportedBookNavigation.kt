package com.retro99.home.ui.navigation

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.analytics.api.ContinueReadingOpenOperation
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookType

/** What the library does when a pick-and-open import finishes (QA-BUG-0321): open the book as the type it was imported as. */
internal fun openImportedBookIntent(bookUuid: String, importedType: BookType) =
    HomeNavigationIntent.RequestOpenReader(serverId = LOCAL_SERVER_ID, bookUuid = bookUuid, bookType = importedType)

/** An audiobook opens the player; every other type opens the reader with that type (a narrated EPUB is a read-along). */
internal fun HomeDestination.Reader.opensAudiobookPlayer(): Boolean = bookType == BookType.AUDIOBOOK

/** The screen a request to open a book leads to; the one place HomeNavigationViewModel builds it, so tests run the same code (QA-BUG-0336). */
internal fun readerDestination(
    serverId: String,
    bookUuid: String,
    bookType: BookType,
    continueReadingOpenOperation: ContinueReadingOpenOperation? = null,
    linkedResumeResolved: Boolean = false,
    listenMode: Boolean = false,
    listenWithDeviceVoice: Boolean = false,
) = HomeDestination.Reader(
    serverId = serverId,
    bookUuid = bookUuid,
    bookType = bookType,
    readerOpenEntryPoint = continueReadingOpenOperation?.entryPoint?.value,
    readerOpenCorrelationId = continueReadingOpenOperation?.correlationId,
    linkedResumeResolved = linkedResumeResolved,
    listenMode = listenMode,
    listenWithDeviceVoice = listenWithDeviceVoice,
)

/**
 * The type to open a library book as, from the files it holds on this device. A list that knows only a book's id
 * (Downloads) cannot say whether it is audio; "ebook" for everything opened an audiobook as an EPUB.
 */
internal fun libraryBookTypeToOpen(book: BookDomainModel?): BookType =
    book?.mediaResources?.firstOrNull { it.localPath != null }?.let { BookType.fromValue(it.mediaType) } ?: BookType.EBOOK

/**
 * The type a request to open a book in this phone's library opens as: what the book holds here. An opened file's request
 * says "ebook" whatever it imported (Android, iPhone and web), so a narrated EPUB, stored as a read-along, was looked for
 * as an ebook and said "Not on this phone" (QA-BUG-NEW-open-type-1). A book not found here, or on a server, keeps [linked].
 */
internal fun deepLinkTypeToOpen(serverId: String, linked: BookType, book: BookDomainModel?): BookType =
    if (serverId == LOCAL_SERVER_ID && book?.mediaResources?.any { it.localPath != null } == true) libraryBookTypeToOpen(book) else linked

