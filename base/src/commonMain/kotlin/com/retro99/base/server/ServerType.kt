package com.retro99.base.server

/**
 * Constant for the local server ID.
 * Used to identify the local/imported books server.
 */
const val LOCAL_SERVER_ID = "local"
const val PARROT_CLOUD_SERVER_ID = "parrot-cloud"

/**
 * Represents the type of media server.
 * Each type has different API endpoints, authentication methods, and capabilities.
 */
enum class ServerType(
    val identifier: String,
    val displayName: String,
) {
    Storyteller(
        identifier = "storyteller",
        displayName = "Storyteller",
    ),
    Audiobookshelf(
        identifier = "audiobookshelf",
        displayName = "Audiobookshelf",
    ),
    ParrotCloud(
        identifier = PARROT_CLOUD_SERVER_ID,
        displayName = "Parrot Cloud",
    ),
    Opds(
        identifier = "opds",
        displayName = "OPDS",
    ),

    /** A WebDAV server (Nextcloud, ownCloud, any other): a catalogue source whose pages are folders. */
    Webdav(
        identifier = "webdav",
        displayName = "WebDAV",
    ),
    Dropbox(
        identifier = "dropbox",
        displayName = "Dropbox",
    ),
    Local(
        identifier = LOCAL_SERVER_ID,
        displayName = "Local",
    ),

    /** KOReader's progress sync (kosync): holds reading places only, no books, so it is in no library list. */
    Kosync(
        identifier = "kosync",
        displayName = "KOReader sync",
    );

    companion object {
        fun fromIdentifier(identifier: String): ServerType? {
            return entries.find { it.identifier == identifier }
        }
    }
}

/** A source of books to browse and download from, kept in the catalogue-source list with its account in the catalogue credential store (OPDS and WebDAV). */
val ServerType.isCatalogue: Boolean get() = this == ServerType.Opds || this == ServerType.Webdav
