package com.retro99.catalogue.ui.settings

import com.retro99.base.ui.compose.StatusText
import com.retro99.translations.StringRes
import resources.translations.*

/** The note Add books shows after a catalogue is removed: its name, and how many downloaded books stay (D10). */
fun catalogueRemovedNote(removal: CatalogueRemoval): StatusText = when (removal.books) {
    0L -> StatusText(StringRes.catalogue_removed_note_none, listOf(removal.name))
    1L -> StatusText(StringRes.catalogue_removed_note_one, listOf(removal.name))
    else -> StatusText(StringRes.catalogue_removed_note_many, listOf(removal.name, removal.books))
}
