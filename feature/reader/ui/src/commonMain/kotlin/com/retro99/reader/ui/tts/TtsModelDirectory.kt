package com.retro99.reader.ui.tts

import okio.Path

/**
 * Where voice packs live and the two platform calls the pack store needs. Packs go under
 * `<path>/tts-models/<pack>/<version>/`: Android `filesDir` (unchanged since packs first
 * shipped, so installed packs stay valid), iPhone `Application Support`.
 */
expect class TtsModelDirectory {
    val path: Path

    /** Free bytes on the volume that holds [path]. */
    fun availableBytes(): Long

    /** Links [source] to [destination]; false when the filesystem refuses (the store then copies). */
    fun hardLink(source: Path, destination: Path): Boolean
}
