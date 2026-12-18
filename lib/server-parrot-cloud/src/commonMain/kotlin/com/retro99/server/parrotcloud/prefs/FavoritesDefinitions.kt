package com.retro99.server.parrotcloud.prefs

import com.retro99.database.api.favorites.FavoritesDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.server.api.SyncedDefinitions
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Favorites in Parrot Cloud (audit item 15): one row `book:<book id>:Favorite` per favorite book, value "1"; a removed favorite is the
 * row removed. Per row the last write wins (the reader-settings rule), so a favorite added on one phone and removed on another ends as
 * whichever was written last. Only Parrot Cloud books count: their id is the same on every phone, a server book's is not.
 */
@Single(binds = [SyncedDefinitions::class])
class FavoritesDefinitions(
    @Provided private val favorites: FavoritesDatabase,
    @Provided private val library: LibraryBooksDatabase,
) : SyncedDefinitions {
    override val waitsForBook = true

    override fun owns(name: String) = name.startsWith("book:") && name.endsWith(SUFFIX)

    override fun accepts(name: String, value: String) = value == ON && isBookId(bookId(name))

    override suspend fun holds(name: String) = bookId(name) in favorites.getAllFavoriteBookUuids()

    override suspend fun current(): Map<String, String> = buildMap {
        for (id in favorites.getAllFavoriteBookUuids()) {
            val book = library.getLibraryBookById(id) ?: continue
            if (book.remoteRevision != null && book.deletedAt == null) put("book:$id$SUFFIX", ON)
        }
    }

    override suspend fun apply(name: String, value: String?) {
        val id = bookId(name).takeIf(::isBookId) ?: return
        if (value == null) favorites.removeFavorite(id)
        // A favorite of a book this library does not have (yet) is ignored: it must not create anything.
        else if (library.getLibraryBookById(id)?.takeIf { it.deletedAt == null } != null) favorites.addFavorite(id)
    }

    override suspend fun applyIfHeld(name: String, value: String?, held: String?): Boolean {
        val id = bookId(name).takeIf(::isBookId) ?: return true
        val on = value != null
        // A favorite of a book this library does not have (yet) is ignored: it must not create anything.
        if (on && library.getLibraryBookById(id)?.takeIf { it.deletedAt == null } == null) return true
        return favorites.setFavoriteIf(id, expected = held != null, favorite = on)
    }

    /** A Parrot Cloud book id is a canonical lower-case UUID (`BookFingerprintId.uuidV5`); anything else in a row's name is not one. */
    private fun isBookId(id: String) = BOOK_ID.matches(id)

    private fun bookId(name: String) = name.removePrefix("book:").removeSuffix(SUFFIX)

    private companion object {
        const val SUFFIX = ":Favorite"
        const val ON = "1"
        val BOOK_ID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    }
}
