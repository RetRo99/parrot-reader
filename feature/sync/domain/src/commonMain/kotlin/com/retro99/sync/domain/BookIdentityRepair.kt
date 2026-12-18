package com.retro99.sync.domain

/**
 * What Parrot Cloud's id check (`docs/release-1.0/BOOK-FINGERPRINT-DESIGN.md`, 4.1) asks of a phone whose
 * book upsert it rejected. The server derives every book's id from the file's fingerprint and the account.
 */
fun interface BookIdentityRepair {
    /**
     * Puts right the book behind a rejected upsert and queues it again under its right id.
     * [reason] is [REASON_ID_MISMATCH] (the id is not the one the fingerprint names) or
     * [REASON_IDENTITY_REQUIRED] (no fingerprint was sent: hash the file first).
     * True when a fresh upsert is queued, false when nothing could be done now (the caller keeps the entry).
     */
    suspend fun repair(libraryBookId: String, reason: String): Boolean

    companion object {
        const val REASON_ID_MISMATCH = "library_book_id_mismatch"
        const val REASON_IDENTITY_REQUIRED = "book_identity_required"
    }
}
