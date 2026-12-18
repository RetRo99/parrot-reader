package com.retro99.server.api

/**
 * Before a library server is removed: the books downloaded from it become library books, with
 * their files and reading data, as the removal dialog promises (QA-BUG-0187). Keeps what can be
 * kept and returns the titles of the downloaded books it could not keep (an unreadable or
 * unfinished download, a full disk), so the person can cancel or remove the server anyway.
 */
fun interface KeepServerDownloads {
    suspend fun keep(serverId: String): List<String>

    /** As [keep], telling [onProgress] how many books are done of how many, before the first and after each (QA-BUG-0245). */
    suspend fun keep(serverId: String, onProgress: (done: Int, total: Int) -> Unit): List<String> = keep(serverId)

    /** Files a killed removal left in the reader cache after their library rows were written: moved now. */
    suspend fun finishPendingMoves() {}

    /**
     * "Remove anyway": the downloads [keep] could not keep are deleted from this device with their
     * prepared audio, as the dialog says. A download whose library rows wait for it, or that another
     * registered server still lists, is never deleted. False when some file could not be deleted.
     */
    suspend fun deleteNotKept(serverId: String): Boolean = true
}
