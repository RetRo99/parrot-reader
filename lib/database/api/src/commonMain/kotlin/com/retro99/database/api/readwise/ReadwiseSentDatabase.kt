package com.retro99.database.api.readwise

import kotlinx.coroutines.flow.Flow

/** Highlights already sent to Readwise from the active profile. Local only; not a DataClearable. */
interface ReadwiseSentDatabase {
    /** Highlight id → book key. */
    fun observeSent(): Flow<Map<String, String>>

    /** [sent]: highlight id → book key. */
    suspend fun markSent(sent: Map<String, String>, sentAtMillis: Long)
}
