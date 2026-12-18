package com.retro99.home.ui.navigation

import com.retro99.base.ui.compose.PageAddress

/**
 * The web address of a catalogue's first page and of its settings (D11). A page deeper in a catalogue and a book's page have none:
 * their route reference only means something in this process, and an address that came back after a reload could open another page.
 */
fun HomeDestination.catalogueAddress(): String? = when (this) {
    is HomeDestination.CatalogueBrowse -> if (targetRef == null) "/catalogues/" + PageAddress.encodePart(sourceId) else null
    is HomeDestination.CatalogueSettings -> "/catalogues/" + PageAddress.encodePart(sourceId) + "/settings"
    is HomeDestination.FreeBooksPreset -> "/free-books/" + PageAddress.encodePart(presetId)
    else -> null
}

/** The catalogue page at [parts] (a decoded path split at "/"), or null: an id no route accepts is not a page. */
fun catalogueDestinationAt(parts: List<String>): HomeDestination? = when {
    // "downloads" is Free books' own sub-page, never a preset.
    parts.firstOrNull() == "free-books" && parts.size == 2 && parts[1] != "downloads" -> runCatching { HomeDestination.FreeBooksPreset(parts[1]) }.getOrNull()
    parts.firstOrNull() != "catalogues" -> null
    parts.size == 2 -> runCatching { HomeDestination.CatalogueBrowse(parts[1]) }.getOrNull()
    parts.size == 3 && parts[2] == "settings" -> runCatching { HomeDestination.CatalogueSettings(parts[1]) }.getOrNull()
    else -> null
}
