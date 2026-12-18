package com.retro99.reader.ui.reader.saved

import com.retro99.reader.domain.usecase.SavedBookIdentity

/** The copies of a book whose language mode is kept together, in the order a read falls back through: the library copy, then the others by id. */
internal fun languageModeIds(identity: SavedBookIdentity): List<String> {
    val library = identity.keys.firstNotNullOfOrNull { key -> key.removePrefix("library:").takeIf { it != key } }
    return ((identity.uuids + identity.selfUuid).sorted()).let { all -> if (library in all) listOf(library!!) + (all - library) else all }
}
