package com.retro99.books.ui.list

import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.model.BookUiModel

/**
 * The book's audiobook can be started from the Up next queue with no screen: it has one, and it
 * is on this device or comes from a server (which the queue downloads). A Parrot Cloud library
 * book whose audio is not on this device has no download the queue could start, so queueing it
 * would only be dropped when its turn comes.
 */
fun BookUiModel.queueable(): Boolean =
    hasAudiobook && (this !is BookUiModel.LibraryBook || mediaResource(BookType.AUDIOBOOK)?.localPath != null)

/** What to do with a pick: the books to queue and how many were left out for not being on this device. */
data class QueuePick(val books: List<BookUiModel>, val notOnDevice: Int)

fun List<BookUiModel>.queuePick(): QueuePick {
    val withAudio = filter { it.hasAudiobook }
    return QueuePick(withAudio.filter { it.queueable() }, notOnDevice = withAudio.count { !it.queueable() })
}
