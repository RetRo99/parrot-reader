package com.retro99.books.data

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.BookDetailsFields
import com.retro99.books.domain.CoverEdit
import com.retro99.books.domain.ServerSaveFailure
import com.retro99.database.api.overrides.BookOverrideEntity
import com.retro99.database.api.overrides.BookOverrideSyncRow
import com.retro99.database.api.overrides.BookOverridesDatabase
import com.retro99.database.api.overrides.CoverChange
import com.retro99.database.api.overrides.OverrideCover
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBookDetailsEdit
import com.retro99.server.api.ServerBookSeries
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerReaderRepository
import com.retro99.server.api.ServerSeriesRepository
import com.retro99.server.api.ServerType
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerBookDetailsDataRepositoryTest {

    private val server = FakeServer()
    private val database = FakeOverrides()
    private val repository = ServerBookDetailsDataRepository(
        FakeProvider(server), database, InMemoryPreferences(), FixedUser, FakeServerRegistry("st" to ServerType.Storyteller),
    )

    private val original = BookDetailsFields("Old", "Ann Lee", "Saga", "1", "About")

    @Test
    fun `save sends only what changed drops the device edit and refreshes the book`() = runTest {
        database.rows.value = listOf(BookOverrideEntity("storyteller:b", title = "Device title"))

        val failure = repository.save("st", "b", original, original.copy(title = "New", seriesNumber = "2"), CoverEdit.Keep)

        assertNull(failure)
        assertEquals(
            ServerBookDetailsEdit(title = "New", series = listOf(ServerBookSeries(null, "Saga", 2f))),
            server.saved.single(),
        )
        assertTrue(database.rows.value.isEmpty())
        assertEquals(1, server.refreshes)
    }

    @Test
    fun `offline keeps everything and says so and the same save works on Retry`() = runTest {
        database.rows.value = listOf(BookOverrideEntity("storyteller:b", title = "Device title"))
        server.result = Err(AppError.NetworkError(IllegalStateException("offline")))

        assertEquals(ServerSaveFailure.Offline, repository.save("st", "b", original, original.copy(title = "New"), CoverEdit.Keep))
        assertEquals(1, database.rows.value.size, "nothing is dropped when the server didn't take it")
        assertEquals(0, server.refreshes)

        server.result = Ok(Unit)
        assertNull(repository.save("st", "b", original, original.copy(title = "New"), CoverEdit.Keep))
        assertTrue(database.rows.value.isEmpty())
    }

    @Test
    fun `a refusal is not mistaken for offline`() = runTest {
        server.result = Err(AppError.ApiError(403, "forbidden"))
        assertEquals(ServerSaveFailure.Refused, repository.save("st", "b", original, original.copy(title = "New"), CoverEdit.Keep))
    }

    @Test
    fun `old device edits are sent as they are with their cover then removed`() = runTest {
        database.rows.value = listOf(
            BookOverrideEntity("storyteller:b", title = "T", authors = "Ann Lee, Bo Ray", seriesName = "", description = "", hasCover = true),
        )
        database.cover = OverrideCover(byteArrayOf(7), "image/png")

        assertNull(repository.sendDeviceEdits("st", "b"))

        val sent = server.saved.single()
        assertEquals("T", sent.title)
        assertEquals(listOf("Ann Lee", "Bo Ray"), sent.authors)
        assertEquals(emptyList(), sent.series)
        assertEquals("", sent.description)
        assertContentEquals(byteArrayOf(7), sent.cover?.bytes)
        assertTrue(database.rows.value.isEmpty())
    }

    @Test
    fun `Not now is final for that book only`() {
        assertFalse(repository.isSendOfferDeclined("st", "b"))
        repository.declineSendOffer("st", "b")
        assertTrue(repository.isSendOfferDeclined("st", "b"))
        assertFalse(repository.isSendOfferDeclined("st", "other"))
    }

    @Test
    fun `permission comes from the server unknown without one`() = runTest {
        server.permission = DetailsEditPermission.Missing
        assertEquals(DetailsEditPermission.Missing, repository.permission("st"))
        assertEquals(DetailsEditPermission.Unknown, repository.permission("gone"))
    }

    private class FakeServer : ServerBooksRepository {
        override val serverId = "st"
        val saved = mutableListOf<ServerBookDetailsEdit>()
        var result: CompletableResult = Ok(Unit)
        var refreshes = 0
        var permission = DetailsEditPermission.Allowed
        override fun getBooks(): Flow<AppResult<List<ServerBook>>> = emptyFlow()
        override fun getBook(uuid: String): Flow<AppResult<ServerBook>> = flow { refreshes++ }
        override suspend fun saveBook(book: ServerBook): CompletableResult = Ok(Unit)
        override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> = Ok(emptyList())
        override suspend fun detailsEditPermission() = permission
        override suspend fun saveDetails(uuid: String, edit: ServerBookDetailsEdit): CompletableResult {
            saved += edit
            return result
        }
    }

    private class FakeProvider(private val server: ServerBooksRepository) : AuthenticatedRepositoryProvider {
        override fun observeBooksRepositories(): Flow<List<ServerBooksRepository>> = flowOf(listOf(server))
        override suspend fun getBooksRepositories(): List<ServerBooksRepository> = listOf(server)
        override suspend fun getBooksRepository(serverId: String) = server.takeIf { serverId == it.serverId }
        override suspend fun getReaderRepository(serverId: String): ServerReaderRepository? = null
        override fun observeSeriesRepositories(): Flow<List<ServerSeriesRepository>> = flowOf(emptyList())
        override suspend fun getSeriesRepositories(): List<ServerSeriesRepository> = emptyList()
    }

    private class FakeOverrides : BookOverridesDatabase {
        val rows = MutableStateFlow<List<BookOverrideEntity>>(emptyList())
        var cover: OverrideCover? = null
        override fun observeOverrides(): Flow<List<BookOverrideEntity>> = rows
        override suspend fun getCover(key: String): OverrideCover? = cover
        override suspend fun saveOverride(override: BookOverrideEntity, cover: CoverChange) = error("not used")
        override suspend fun deleteOverride(key: String) {
            rows.value = rows.value.filterNot { it.key == key }
        }
        override suspend fun getUnsynced() = error("not used")
        override suspend fun getCurrent(key: String) = error("not used")
        override suspend fun markSynced(sent: BookOverrideSyncRow, revision: Long) = error("not used")
        override suspend fun applyRemote(row: BookOverrideSyncRow, deleted: Boolean, revision: Long) = error("not used")
        override suspend fun clearAllData() = Unit
    }

    private object FixedUser : UserRegistry {
        override fun observeAllProfiles(): Flow<List<UserProfile>> = emptyFlow()
        override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?) = error("Unused")
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String): UserProfile? = null
        override fun observeActiveProfile(): Flow<UserProfile?> = emptyFlow()
        override suspend fun getActiveProfile(): UserProfile? = null
        override fun getActiveProfileId(): String = "p1"
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles() = true
        override fun isProfileActive() = true
    }
}
