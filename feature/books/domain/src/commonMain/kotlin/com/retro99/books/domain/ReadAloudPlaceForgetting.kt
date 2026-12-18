package com.retro99.books.domain

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Books whose read aloud place is being forgotten because their files leave this device
 * (round 4, finding 4). Read aloud of such a book, with its reader open or closed, stops and
 * writes no place after it.
 *
 * shortcut: one process-wide object, as [CloudRoomNews], so the reader needs no new
 * constructor parameter; make it injected if a test ever needs its own.
 */
object ReadAloudPlaceForgetting {
    private val mutable = MutableSharedFlow<String>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** The reader's book ids. */
    val bookUuids: SharedFlow<String> = mutable

    fun tell(bookUuid: String) {
        mutable.tryEmit(bookUuid)
    }
}
