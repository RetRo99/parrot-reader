package com.retro99.server.api

/**
 * Told after a book's place was saved, so a destination that keeps its own queue (KOReader sync) can queue
 * the stored place for its account. The save has already happened: an implementation must never fail it.
 */
fun interface PositionOutboxMirror {
    suspend fun positionSaved(bookUuid: String)
}

/**
 * Prefix of the source device id on a place pulled from KOReader sync (`kosync:<KOReader's device_id>`). The shared baseline row
 * and the open reader tell a KOReader place by it.
 */
const val KOSYNC_SOURCE_DEVICE_PREFIX = "kosync:"
