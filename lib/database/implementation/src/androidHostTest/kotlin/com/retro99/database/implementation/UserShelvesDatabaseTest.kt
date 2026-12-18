package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.shelves.ShelfSyncRow
import com.retro99.database.api.shelves.ShelfEdit
import com.retro99.database.api.shelves.UserShelfEntity
import com.retro99.database.implementation.dao.library.mergeLibraryBookRows
import com.retro99.database.implementation.dao.shelves.UserShelvesSqlDelightDao
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UserShelvesDatabaseTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var databaseManager: DatabaseManager
    private lateinit var shelves: UserShelvesSqlDelightDao

    @BeforeTest
    fun setup() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        databaseManager = DatabaseManager(
            userRegistry = NoProfiles,
            driverFactory = object : SqlDriverFactory {
                override fun createDriver(userId: String): SqlDriver = driver
                override fun deleteUserDatabase(userId: String): Boolean = true
            },
        )
        shelves = UserShelvesSqlDelightDao(databaseManager)
    }

    @AfterTest
    fun tearDown() {
        runBlocking { databaseManager.close() }
    }

    private fun <T> inProfile(block: suspend () -> T): T = runBlocking {
        databaseManager.withProfile(UserRegistry.DEFAULT_USER_ID) { block() }
    }

    @Test
    fun shelvesAreCreatedRenamedAndDeletedInCreationOrder() = inProfile {
        val first = shelves.createShelf("To read")
        val second = shelves.createShelf("Classics")
        shelves.renameShelf(first, "Next up")

        assertEquals(
            listOf(UserShelfEntity(first, "Next up"), UserShelfEntity(second, "Classics")),
            shelves.observeShelves().first(),
        )

        shelves.addBookToShelf(first, "book-a")
        shelves.deleteShelf(first)
        assertEquals(listOf(UserShelfEntity(second, "Classics")), shelves.observeShelves().first())
        assertEquals(emptyMap(), shelves.observeShelfBooks().first())
    }

    @Test
    fun aBookCanBeOnManyShelvesInTheOrderAddedAndOnlyOnce() = inProfile {
        val a = shelves.createShelf("A")
        val b = shelves.createShelf("B")
        shelves.addBookToShelf(a, "book-2")
        shelves.addBookToShelf(a, "book-1")
        shelves.addBookToShelf(a, "book-2")
        shelves.addBookToShelf(b, "book-2")

        assertEquals(mapOf(a to listOf("book-2", "book-1"), b to listOf("book-2")), shelves.observeShelfBooks().first())

        shelves.removeBookFromShelf(a, "book-2")
        assertEquals(mapOf(a to listOf("book-1"), b to listOf("book-2")), shelves.observeShelfBooks().first())
    }

    @Test
    fun tagsAreFreeTextAndIgnoreCaseForDuplicates() = inProfile {
        shelves.addTag("book-1", "Sci-fi")
        shelves.addTag("book-1", "sci-fi")
        shelves.addTag("book-1", "Comfort read")
        shelves.addTag("book-2", "Sci-fi")

        assertEquals(
            mapOf("book-1" to listOf("Comfort read", "Sci-fi"), "book-2" to listOf("Sci-fi")),
            shelves.observeTags().first(),
        )

        shelves.removeTag("book-1", "SCI-FI")
        assertEquals(mapOf("book-1" to listOf("Comfort read"), "book-2" to listOf("Sci-fi")), shelves.observeTags().first())
    }

    @Test
    fun editsApplyTogetherAsTheSingleCallsWould() = inProfile {
        val a = shelves.createShelf("A")
        shelves.addBookToShelf(a, "book-1")
        shelves.addTag("book-1", "Old")
        shelves.applyEdits(
            listOf(
                ShelfEdit.AddToShelf(a, "book-2"),
                ShelfEdit.AddToShelf(a, "book-1"),
                ShelfEdit.RemoveFromShelf(a, "book-1"),
                ShelfEdit.AddTag("book-2", "New"),
                ShelfEdit.RemoveTag("book-1", "old"),
            ),
        )
        assertEquals(mapOf(a to listOf("book-2")), shelves.observeShelfBooks().first())
        assertEquals(mapOf("book-2" to listOf("New")), shelves.observeTags().first())
        assertEquals(listOf("delete", "delete"), outbox().map { it.operation })
    }

    @Test
    fun undoRestoresOnlyTheShelfMembershipActuallyRemoved() = inProfile {
        val shelf = shelves.createShelf("To read")
        listOf("a", "b", "c", "d").forEach { shelves.addBookToShelf(shelf, it) }
        val changedElsewhere = shelves.getUnsynced().filterIsInstance<ShelfSyncRow.ShelfBook>().single { it.bookUuid == "a" }
        assertTrue(shelves.applyRemote(changedElsewhere, deleted = true, revision = 1L))

        val removed = shelves.removeShelfBooks(shelf, listOf("a", "b", "b", "outside"))
        assertEquals(setOf("b"), removed.keys)
        assertEquals(listOf("c", "d"), shelves.observeShelfBooks().first()[shelf])
        assertEquals(listOf("$shelf:b"), outbox().map { it.entity_id })

        shelves.reorderShelfBooks(shelf, listOf("d", "c"))
        shelves.addBookToShelf(shelf, "e")
        shelves.restoreShelfBooks(shelf, removed.values)
        assertEquals(listOf("d", "b", "c", "e"), shelves.observeShelfBooks().first()[shelf])

        shelves.reorderShelfBooks(shelf, listOf("d", "c", "e", "b"))
        shelves.restoreShelfBooks(shelf, removed.values)
        assertEquals(listOf("d", "c", "e", "b"), shelves.observeShelfBooks().first()[shelf])
    }

    @Test
    fun aMergedBookKeepsItsShelvesAndTags() = inProfile {
        val a = shelves.createShelf("A")
        val b = shelves.createShelf("B")
        shelves.addBookToShelf(a, "from")
        shelves.addBookToShelf(a, "into")
        shelves.addBookToShelf(b, "from")
        shelves.addTag("from", "x")
        shelves.addTag("into", "x")
        shelves.addTag("from", "y")

        databaseManager.write { mergeLibraryBookRows(fromId = "from", intoId = "into") }

        assertEquals(mapOf(a to listOf("into"), b to listOf("into")), shelves.observeShelfBooks().first())
        assertEquals(mapOf("into" to listOf("x", "y")), shelves.observeTags().first())
    }

    @Test
    fun reorderingSetsShelfOrderAndKeepsUnlistedBooksBehind() = inProfile {
        val shelf = shelves.createShelf("To read")
        val other = shelves.createShelf("Other")
        listOf("a", "b", "c", "d").forEach { shelves.addBookToShelf(shelf, it) }
        shelves.addBookToShelf(other, "a")

        shelves.reorderShelfBooks(shelf, listOf("c", "a"))

        assertEquals(listOf("c", "a", "b", "d"), shelves.observeShelfBooks().first()[shelf])
        assertEquals(listOf("a"), shelves.observeShelfBooks().first()[other])

        shelves.addBookToShelf(shelf, "e")
        assertEquals(listOf("c", "a", "b", "d", "e"), shelves.observeShelfBooks().first()[shelf])
    }

    @Test
    fun reorderingShelvesKeepsUnlistedOnesBehindAndMarksMovedOnesUnsynced() = inProfile {
        val a = shelves.createShelf("A")
        val b = shelves.createShelf("B")
        val c = shelves.createShelf("C")
        shelves.getUnsynced().forEach { shelves.markSynced(it, 1L) }

        shelves.reorderShelves(listOf(a, c))

        assertEquals(listOf("A", "C", "B"), shelves.observeShelves().first().map { it.name })
        assertEquals(setOf(c, b), shelves.getUnsynced().map { it.entityId }.toSet())
        shelves.getUnsynced().forEach { shelves.markSynced(it, 2L) }
        shelves.reorderShelves(listOf(a, c, b))
        assertEquals(emptyList(), shelves.getUnsynced(), "an unchanged order sends nothing")
    }

    @Test
    fun clearingRemovesEverything() = inProfile {
        val a = shelves.createShelf("A")
        shelves.addBookToShelf(a, "book")
        shelves.addTag("book", "t")

        shelves.clearAllData()

        assertEquals(emptyList(), shelves.observeShelves().first())
        assertEquals(emptyMap(), shelves.observeShelfBooks().first())
        assertEquals(emptyMap(), shelves.observeTags().first())
    }

    @Test
    fun smartShelvesAreSavedEditedAndDeletedWithATombstone() = inProfile {
        val id = shelves.createSmartShelf("Unread Austen", true, """{"v":1,"rules":[]}""")
        shelves.updateSmartShelf(id, "Austen", false, """{"v":1,"rules":[{"field":"author","values":["Jane Austen"]}]}""")
        val stored = shelves.observeSmartShelves().first().single()
        assertEquals("Austen", stored.name)
        assertFalse(stored.matchAll)
        assertEquals(listOf("user_smart_shelf"), shelves.getUnsynced().map { it.entityType })
        shelves.deleteSmartShelf(id)
        assertEquals(emptyList(), shelves.observeSmartShelves().first())
        assertEquals(listOf("user_smart_shelf" to "$id delete"), outbox().map { it.entity_type to it.entity_id + " " + it.operation })
    }

    @Test
    fun highlightTagsKeepTheirOrderIgnoreCaseAndLeaveWithTheirItem() = inProfile {
        shelves.addSavedItemTag("item-1", "wit")
        shelves.addSavedItemTag("item-1", "First lines")
        shelves.addSavedItemTag("item-1", "WIT")
        shelves.addTag("book-1", "wit")
        assertEquals(mapOf("item-1" to listOf("wit", "First lines")), shelves.observeSavedItemTags().first())
        assertEquals(listOf("wit"), shelves.observeTags().first()["book-1"], "book tags are their own list")

        shelves.removeAllSavedItemTags("item-1")
        assertEquals(emptyMap(), shelves.observeSavedItemTags().first())
        assertEquals(
            setOf("user_saved_item_tag" to "item-1:wit delete", "user_saved_item_tag" to "item-1:first lines delete"),
            outbox().map { it.entity_type to it.entity_id + " " + it.operation }.toSet(),
        )
    }

    @Test
    fun editsWaitForParrotCloudAndDeletesQueueATombstone() = inProfile {
        val shelf = shelves.createShelf("To read")
        shelves.addBookToShelf(shelf, "book-1")
        shelves.addTag("book-1", "Cozy")
        assertEquals(setOf("user_shelf", "user_shelf_book", "user_book_tag"), shelves.getUnsynced().map { it.entityType }.toSet())

        shelves.getUnsynced().forEach { shelves.markSynced(it, 1L) }
        assertEquals(emptyList(), shelves.getUnsynced())
        shelves.renameShelf(shelf, "Next up")
        assertEquals(listOf(shelf), shelves.getUnsynced().map { it.entityId })

        shelves.removeTag("book-1", "cozy")
        shelves.removeTag("book-1", "never there")
        shelves.deleteShelf(shelf)
        val queued = outbox().map { it.entity_type to it.entity_id + " " + it.operation }
        assertEquals(listOf("user_book_tag" to "book-1:cozy delete", "user_shelf" to "$shelf delete"), queued)
        assertTrue(outbox().first().payload.contains("\"tag\":\"Cozy\""))
    }

    @Test
    fun reorderingMarksOnlyTheBooksThatMoved() = inProfile {
        val shelf = shelves.createShelf("A")
        listOf("b1", "b2", "b3").forEach { shelves.addBookToShelf(shelf, it) }
        shelves.getUnsynced().forEach { shelves.markSynced(it, 1L) }

        shelves.reorderShelfBooks(shelf, listOf("b2", "b1", "b3"))

        assertEquals(setOf("$shelf:b1", "$shelf:b2"), shelves.getUnsynced().map { it.entityId }.toSet())
    }

    @Test
    fun aRemoteRowWinsUnlessThisDevicesIsLater() = inProfile {
        val remote = ShelfSyncRow.Shelf("s-1", "Remote", 3L, 10L, 100L)
        assertTrue(shelves.applyRemote(remote, deleted = false, revision = 4L))
        assertEquals(listOf(UserShelfEntity("s-1", "Remote")), shelves.observeShelves().first())
        assertEquals(emptyList(), shelves.getUnsynced(), "a pulled row is synced")

        assertFalse(shelves.applyRemote(remote.copy(name = "Older", updatedAt = 50L), deleted = false, revision = 5L))
        assertTrue(shelves.applyRemote(remote.copy(name = "Same time"), deleted = false, revision = 5L))

        shelves.applyRemote(ShelfSyncRow.ShelfBook("s-1", "book-1", 0L, 1L, 1L), deleted = false, revision = 1L)
        shelves.applyRemote(ShelfSyncRow.Tag("book-1", "Cozy", 1L, 1L), deleted = false, revision = 1L)
        assertTrue(shelves.applyRemote(ShelfSyncRow.Tag("book-1", "cozy", 0L, 2L), deleted = true, revision = 2L))
        assertTrue(shelves.applyRemote(remote.copy(updatedAt = 200L), deleted = true, revision = 6L))

        assertEquals(emptyList(), shelves.observeShelves().first())
        assertEquals(emptyMap(), shelves.observeShelfBooks().first(), "a deleted shelf takes its books")
        assertEquals(emptyMap(), shelves.observeTags().first())
        assertEquals(emptyList(), outbox(), "applying Parrot Cloud's rows queues nothing")
    }

    @Test
    fun aSyncedMarkSkipsARowChangedMeanwhile() = inProfile {
        val shelf = shelves.createShelf("A")
        val sent = shelves.getUnsynced().single()
        Thread.sleep(5)
        shelves.renameShelf(shelf, "C")
        shelves.markSynced(sent, 3L)
        assertEquals(listOf(shelf), shelves.getUnsynced().map { it.entityId })
    }

    private suspend fun outbox() = databaseManager.read { syncOutboxQueries.getAllMutations().executeAsList() }

    private object NoProfiles : UserRegistry {
        override fun observeAllProfiles(): Flow<List<UserProfile>> = emptyFlow()
        override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = error("Not used")
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String): UserProfile? = null
        override fun observeActiveProfile(): Flow<UserProfile?> = emptyFlow()
        override suspend fun getActiveProfile(): UserProfile? = null
        override fun getActiveProfileId(): String? = null
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles(): Boolean = false
        override fun isProfileActive(): Boolean = false
    }
}
