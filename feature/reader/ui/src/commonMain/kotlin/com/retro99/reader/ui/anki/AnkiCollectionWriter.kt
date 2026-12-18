package com.retro99.reader.ui.anki

import okio.Path

/** Writes [AnkiCollection] as the SQLite file `collection.anki2`. Android uses the system's SQLite. */
internal fun interface AnkiCollectionWriter {
    fun write(file: Path, collection: AnkiCollection)
}
