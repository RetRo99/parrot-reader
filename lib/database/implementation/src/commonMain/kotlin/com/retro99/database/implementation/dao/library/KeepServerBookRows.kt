package com.retro99.database.implementation.dao.library

import com.retro99.database.api.library.KeptServerBook
import com.retro99.database.api.links.BookLinkEntity
import com.retro99.database.api.links.BookLinkWrite
import com.retro99.database.api.links.toOutbox
import com.retro99.database.implementation.AppDatabase
import com.retro99.database.implementation.dao.links.readBookLink
import com.retro99.database.implementation.dao.links.writeBookLinks
import com.retro99.database.implementation.dao.sync.enqueue
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * A removed server's downloads as a library book, in one transaction (QA-BUG-0187). Every step
 * only adds what is missing or moves by key, so a retry after a crash changes nothing done.
 */
internal fun AppDatabase.keepServerBookRows(kept: KeptServerBook) {
    val id = kept.book.libraryBookId
    val from = kept.serverBookUuid
    val libraryKey = "library:$id"
    transaction {
        if (libraryBookQueries.getLibraryBookById(id).executeAsOneOrNull() == null) {
            upsertLibraryBookRow(kept.book)
            syncOutboxQueries.enqueue(kept.outboxEntry)
        }
        kept.files.forEach { file ->
            if (deviceFileQueries.getDeviceFile(id, file.mediaType).executeAsOneOrNull() == null) {
                upsertDeviceFileRow(file)
                if (file.mediaType == AUDIOBOOK) insertTrackRows(id, kept.tracks)
            }
        }
        // A server uuid that already names another library book (another server's other file of the
        // same uuid, kept under its own id): that book's reading data stays its own.
        val fromIsAnotherBook = from != id && libraryBookQueries.getLibraryBookById(from).executeAsOneOrNull() != null
        if (!fromIsAnotherBook) {
            // A server id that is no UUID: its uuid-keyed rows (place, stats, shelves...) move to the book.
            mergeLibraryBookRows(fromId = from, intoId = id)
            positionQueries.moveBookPosition(id, id, from)
            // The server's own place is not the library book's other-device place.
            positionQueries.deleteRemotePosition(from)
            savedItemQueries.moveSavedItems(intoUuid = id, intoKey = libraryKey, fromUuid = from, fromKey = "library:$from")
        }
        bookOverrideQueries.moveOverride(intoKey = libraryKey, fromKey = kept.serverCopyKey)
        linkKeptCopy(kept.serverCopyKey, libraryKey)
    }
}

/**
 * The server copy and the library book become one linked book, so a re-added server shows it
 * once. A server copy already linked to a library book keeps that link: one source per link.
 */
@OptIn(ExperimentalUuidApi::class)
private fun AppDatabase.linkKeptCopy(serverKey: String, libraryKey: String) {
    val links = bookLinkQueries.selectLiveBookLinkMembers().executeAsList()
        .map { row -> row.link_id }.distinct().mapNotNull { linkId -> readBookLink(linkId) }
    if (links.any { link -> libraryKey in link.members }) return
    val serverLink = links.firstOrNull { link -> serverKey in link.members }
    if (serverLink != null && serverLink.members.any { member -> member.startsWith("library:") }) return
    val now = Clock.System.now().toString()
    val link = serverLink?.copy(members = (serverLink.members + libraryKey).sorted(), updatedAt = now)
        ?: BookLinkEntity(
            linkId = Uuid.random().toString(),
            members = listOf(serverKey, libraryKey).sorted(),
            createdAt = now,
            updatedAt = now,
        )
    writeBookLinks(BookLinkWrite(links = listOf(link), outboxEntries = listOf(link.toOutbox())))
}

private const val AUDIOBOOK = "audiobook"
