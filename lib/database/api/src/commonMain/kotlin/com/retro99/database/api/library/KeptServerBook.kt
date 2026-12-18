package com.retro99.database.api.library

import com.retro99.database.api.sync.SyncOutboxEntry

/**
 * A server book's downloads kept as a library book when its server is removed (QA-BUG-0187).
 * [files] point where the files will be in the library store; [outboxEntry] syncs the book's
 * details and is written only when the library book is new.
 */
data class KeptServerBook(
    val serverBookUuid: String,
    /** The server copy's key, `storyteller:<uuid>` or `audiobookshelf:<uuid>`. */
    val serverCopyKey: String,
    val book: LibraryBookEntity,
    val files: List<DeviceFileEntity>,
    val tracks: List<LibraryAudioTrackEntity>,
    val outboxEntry: SyncOutboxEntry,
)
