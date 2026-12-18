package com.retro99.books.domain

import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppResult
import com.retro99.preferences.testing.InMemoryPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ReadAnythingImporterTest {
    private class FakeImport : FileImportManager {
        var n = 0
        override suspend fun importEpubFile(platformFile: io.github.vinceglb.filekit.PlatformFile): AppResult<ImportedBookFile> = TODO()
        override suspend fun importEpubBytes(fileName: String, bytes: ByteArray): AppResult<ImportedBookFile> =
            Ok(ImportedBookFile("book${++n}", "application/epub+zip"))
    }

    private class FakeShelves : ShelvesRepository by object : ShelvesRepository {
        override fun observeShelves(): Flow<List<UserShelf>> = TODO()
        override fun observeBookTags(): Flow<Map<String, List<String>>> = TODO()
        override suspend fun createShelf(name: String): String? = TODO()
        override suspend fun renameShelf(id: String, name: String) = TODO()
        override suspend fun deleteShelf(id: String) = TODO()
        override suspend fun addBookToShelf(shelfId: String, bookUuid: String) = TODO()
        override suspend fun removeBookFromShelf(shelfId: String, bookUuid: String) = TODO()
        override suspend fun reorderShelves(shelfIds: List<String>) = TODO()
        override suspend fun reorderShelfBooks(shelfId: String, bookUuids: List<String>) = TODO()
        override suspend fun addTag(bookUuid: String, tag: String) = TODO()
        override suspend fun removeTag(bookUuid: String, tag: String) = TODO()
        override suspend fun addBooksToShelves(bookUuids: Collection<String>, shelfIds: Collection<String>): ShelfBatch = TODO()
        override suspend fun setTags(bookUuids: Collection<String>, add: Collection<String>, remove: Collection<String>): ShelfBatch = TODO()
        override suspend fun removeBooksFromShelf(shelfId: String, bookUuids: Collection<String>): ShelfBatch = TODO()
        override fun observeSmartShelves(): Flow<List<SmartShelf>> = TODO()
        override suspend fun createSmartShelf(name: String, matchAll: Boolean, rules: List<SmartRule>): String? = TODO()
        override suspend fun updateSmartShelf(id: String, name: String, matchAll: Boolean, rules: List<SmartRule>) = TODO()
        override suspend fun deleteSmartShelf(id: String) = TODO()
    } {
        val shelves = MutableStateFlow<List<UserShelf>>(emptyList())
        var created = 0
        override fun observeShelves(): Flow<List<UserShelf>> = shelves
        override suspend fun createShelf(name: String): String? {
            val id = "shelf${++created}"
            shelves.value += UserShelf(id, name, emptyList())
            return id
        }
        override suspend fun addBookToShelf(shelfId: String, bookUuid: String) {
            shelves.value = shelves.value.map { if (it.id == shelfId) it.copy(bookUuids = it.bookUuids + bookUuid) else it }
        }
    }

    @Test
    fun `a language change does not make a second Read later shelf`() = runTest {
        val shelves = FakeShelves()
        val importer = ReadAnythingImporter(FakeImport(), shelves, InMemoryPreferences())
        importer.import("a.txt", ByteArray(1), "Read later")
        importer.import("b.txt", ByteArray(1), "Später lesen")
        importer.import("c.txt", ByteArray(1), "Leer más tarde")
        assertEquals(1, shelves.shelves.value.size)
        assertEquals(listOf("book1", "book2", "book3"), shelves.shelves.value.single().bookUuids)
    }

    @Test
    fun `a renamed shelf is still the Read later shelf and a deleted one is made again`() = runTest {
        val shelves = FakeShelves()
        val importer = ReadAnythingImporter(FakeImport(), shelves, InMemoryPreferences())
        importer.import("a.txt", ByteArray(1), "Read later")
        shelves.shelves.value = shelves.shelves.value.map { it.copy(name = "My queue") }
        importer.import("b.txt", ByteArray(1), "Read later")
        assertEquals(1, shelves.shelves.value.size)
        assertEquals(2, shelves.shelves.value.single().bookUuids.size)
        shelves.shelves.value = emptyList()
        importer.import("c.txt", ByteArray(1), "Read later")
        assertEquals(1, shelves.shelves.value.size)
    }
}
