package com.retro99.database.api.sync

/**
 * Whether a pulled or conflicting row replaces the local one: the later updated time wins, and
 * [tieToRemote] settles an equal time. No local row (or one with no readable time) means remote.
 *
 * Ties as each caller settles them today: book overrides, shelves and a saved item's conflict
 * answer take the remote row (the server keeps its row on an equal time, so every device takes
 * it); a pulled saved item and prepare activity keep the local one.
 */
fun <T : Comparable<T>> remoteWins(local: T?, remote: T, tieToRemote: Boolean): Boolean {
    if (local == null) return true
    val order = remote.compareTo(local)
    return order > 0 || (order == 0 && tieToRemote)
}
