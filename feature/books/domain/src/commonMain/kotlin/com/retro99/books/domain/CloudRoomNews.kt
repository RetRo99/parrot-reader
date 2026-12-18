package com.retro99.books.domain

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** Something this device just learned about free room in Parrot Cloud. */
sealed interface CloudRoom {
    /** A storage-usage read answered with this much free room. */
    data class Available(val bytes: Long) : CloudRoom

    /** A delete from Parrot Cloud just succeeded here; how much it freed is not known. */
    data object Freed : CloudRoom
}

/**
 * Where a storage read or a cloud delete says so, and where a backup that failed
 * for want of room listens. Nothing polls: news only comes when the app read or
 * deleted anyway.
 *
 * shortcut: one process-wide object instead of a Koin single, so the engine and the
 * usage repository need no new constructor parameter; make it injected if a test
 * ever needs its own.
 */
object CloudRoomNews {
    private val mutable = MutableSharedFlow<CloudRoom>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<CloudRoom> = mutable

    fun tell(room: CloudRoom) {
        mutable.tryEmit(room)
    }
}
