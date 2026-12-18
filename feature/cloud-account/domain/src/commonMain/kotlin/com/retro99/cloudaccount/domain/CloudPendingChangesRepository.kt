package com.retro99.cloudaccount.domain

interface CloudPendingChangesRepository {
    suspend fun get(cloudUserId: String): CloudPendingChanges
}

data class CloudPendingChanges(
    val uploadableByKind: Map<CloudPendingChangeKind, Int> = emptyMap(),
    val conflictsByKind: Map<CloudPendingChangeKind, Int> = emptyMap(),
    val conflictBookTitles: List<String> = emptyList(),
    /** Uploads that gave up: not waiting (nothing retries them), but not to be silent either; Retry is on the book (QA-BUG-0295). */
    val failedUploadCount: Int = 0,
    /** Pen strokes Parrot Cloud refused for good (too big, or the book is at its limit): they stay only on this phone. */
    val localOnlyInkCount: Int = 0,
    /** Books, reading history and link decisions Parrot Cloud refused for good: kept on this phone, never sent again (QA-BUG-1122). */
    val refusedForGoodCount: Int = 0,
    /** Preserved changes that are not queued to send (parked, refused for good, or awaiting a reopen): sign-out deletes them unsent. */
    val parkedByKind: Map<CloudPendingChangeKind, Int> = emptyMap(),
    /** Queued changes that still wait to send but that sign-out does not lose: the sweep after sign-in queues their local data again (QA-BUG-1174). */
    val queuedAgainByKind: Map<CloudPendingChangeKind, Int> = emptyMap(),
) {
    /** What sign-out deletes without sending: queued changes and parked ones (QA-BUG-1140). */
    val signOutLossByKind: Map<CloudPendingChangeKind, Int>
        get() = (uploadableByKind.keys + parkedByKind.keys).associateWith {
            ((uploadableByKind[it] ?: 0) - (queuedAgainByKind[it] ?: 0)).coerceAtLeast(0) + (parkedByKind[it] ?: 0)
        }
    val parkedCount: Int get() = parkedByKind.values.sum()
    val signOutLossCount: Int get() = signOutLossByKind.values.sum()
    val uploadableCount: Int get() = uploadableByKind.values.sum()
    val conflictCount: Int get() = conflictsByKind.values.sum()
}

/** A new link starts with sync off; with nothing on this device to merge there is no choice to keep, so it starts on. */
fun shouldEnableSyncOnLink(pending: CloudPendingChanges): Boolean = pending.uploadableCount == 0 && pending.conflictCount == 0

enum class CloudPendingChangeKind {
    BOOKS,
    PREPARED_AUDIO,
    READING_HISTORY,
    READING_POSITIONS,
    SAVED_ITEMS,
    SETTINGS,
}
