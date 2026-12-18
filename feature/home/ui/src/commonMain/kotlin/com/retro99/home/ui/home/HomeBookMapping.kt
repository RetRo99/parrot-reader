package com.retro99.home.ui.home

import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.BookWithProgressDomainModel
import com.retro99.books.domain.model.ContinueSeriesItem

/** A library entry as Home reads it: the state is [BookFinish.state], as every library view shows it. */
internal fun BookWithProgressDomainModel.toHomeBook(mark: BookFinishMark?): HomeBook {
    val info = progressInfo
    val progression = info?.displayProgression
    val lastRead = listOfNotNull(info?.positionAtMillis, lastOpenedMillis).maxOrNull()
    return HomeBook(
        serverId = book.serverId,
        uuid = book.uuid,
        bookType = book.defaultBookType(),
        title = book.title,
        coverUrl = book.coverUrl,
        author = book.authorLine(),
        progression = progression,
        length = info?.length,
        state = BookFinish.state(
            progression, mark, opened = progression != null || lastOpenedMillis != null,
            positionAtMillis = info?.positionAtMillis, length = info?.length,
        ),
        lastReadMillis = lastRead,
        copies = setOf(HomeCopy(book.serverId, book.uuid)) + book.linkedCopies.map { HomeCopy(it.serverId, it.uuid) },
        copyProgress = copyProgress.entries.associate { (key, copyInfo) ->
            HomeCopy(key.first, key.second) to HomeCopyProgress(copyInfo?.displayProgression, copyInfo?.length)
        },
    )
}

internal fun ContinueSeriesItem.toHomeSeriesNext() =
    HomeSeriesNext(book.serverId, book.uuid, book.title, book.coverUrl, seriesName, finishedAtMillis)

/**
 * The kind Continue opens a book in when it was not the stored current one (that one keeps the type it was
 * read in): text first (ebook, then read-aloud), the audiobook only when it is all the book has.
 */
private fun BookDomainModel.defaultBookType(): BookType {
    val types = mediaResources.mapNotNull { resource -> BookType.entries.firstOrNull { it.value == resource.mediaType } }.toSet()
    return listOf(BookType.EBOOK, BookType.READALOUD, BookType.AUDIOBOOK).firstOrNull { it in types }
        ?: when {
            this is BookDomainModel.StorytellerBook && ebook == null && readaloud == null && audiobook != null -> BookType.AUDIOBOOK
            this is BookDomainModel.StorytellerBook && ebook == null && readaloud != null -> BookType.READALOUD
            else -> BookType.EBOOK
        }
}

private fun BookDomainModel.authorLine(): String? = when (this) {
    is BookDomainModel.StorytellerBook -> authors.joinToString(", ") { it.name }
    is BookDomainModel.LibraryBook -> author
}?.takeIf { it.isNotBlank() }
