package com.retro99.books.domain.usecase

import com.github.michaelbull.result.Ok
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.AutoBackupCoordinator
import com.retro99.books.domain.AutoBackupImportOutcome
import com.retro99.books.domain.BackupAllResult
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.DeviceLibraryRepository
import com.retro99.books.domain.UploadRightsAttestation
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.implementation.usecase.RemoveUserPreferenceUseCase
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.base.server.ServerType
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class RemoveFromParrotCloudUseCaseTest {

    private val calls = mutableListOf<String>()

    @Test
    fun `device copies become imports before Parrot Cloud files are deleted`() = runTest {
        // Given
        val classUnderTest = RemoveFromParrotCloudUseCase(
            deviceLibraryRepository = RecordingDeviceLibrary(),
            transferManager = RecordingTransferManager(),
            autoBackupCoordinator = RecordingAutoBackupCoordinator(),
        )

        // When
        classUnderTest(libraryBookId = "book", mediaTypes = listOf("ebook", "readaloud"))

        // Then
        assertEquals(
            listOf(
                "keep:book",
                "delete:parrot-cloud:book:ebook",
                "delete:parrot-cloud:book:readaloud",
                "forget:book",
            ),
            calls,
        )
    }

    @Test
    fun `delete from device goes through the device library`() = runTest {
        // Given
        val classUnderTest = DeleteBookFromDeviceUseCase(RecordingDeviceLibrary(), RemoveUserPreferenceUseCase(InMemoryPreferences(), OneUser), Servers(), InMemoryPreferences(), NoListener)

        // When
        classUnderTest("lib-1", bookUuid = "uuid-1")

        // Then
        assertEquals(listOf("deleteFromDevice:lib-1"), calls)
    }

    @Test
    fun `delete from device clears the book's read aloud place under the reader's book id and not the library row's`() = runTest {
        // Given
        val preferences = InMemoryPreferences()
        val key = PreferencesKey.UserScoped(OneUser.getActiveProfileIdOrDefault(), PreferencesKey.ReadAloudSentencePlace("local", "uuid-1").name)
        preferences.putString(key, "{}")
        val classUnderTest = DeleteBookFromDeviceUseCase(RecordingDeviceLibrary(), RemoveUserPreferenceUseCase(preferences, OneUser), Servers(), preferences, NoListener)

        // When
        classUnderTest("lib-1", bookUuid = "uuid-1")

        // Then
        assertEquals(null, preferences.getStringOrNull(key))
    }

    @Test
    fun `round 4 finding 4 - delete from device tells read aloud to stop before the place is forgotten`() = runTest {
        // Given: read aloud listens, and sees the place still there when it is told
        val preferences = InMemoryPreferences()
        val key = PreferencesKey.UserScoped(OneUser.getActiveProfileIdOrDefault(), PreferencesKey.ReadAloudSentencePlace("local", "uuid-1").name)
        preferences.putString(key, "{}")
        val toldWithPlace = mutableListOf<Pair<String, Boolean>>()
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) {
            com.retro99.books.domain.ReadAloudPlaceForgetting.bookUuids.collect { uuid -> toldWithPlace += uuid to (preferences.getStringOrNull(key) != null) }
        }
        val classUnderTest = DeleteBookFromDeviceUseCase(RecordingDeviceLibrary(), RemoveUserPreferenceUseCase(preferences, OneUser), Servers(), preferences, NoListener)

        // When
        classUnderTest("lib-1", bookUuid = "uuid-1")

        // Then
        assertEquals(listOf("uuid-1" to true), toldWithPlace)
    }

    @Test
    fun `delete from device clears the read aloud place whatever server the reader opened it under`() = runTest {
        // Given
        val preferences = InMemoryPreferences()
        val keys = listOf("local", "storyteller-1").map { serverId ->
            PreferencesKey.UserScoped(OneUser.getActiveProfileIdOrDefault(), PreferencesKey.ReadAloudSentencePlace(serverId, "uuid-1").name)
        }
        keys.forEach { key -> preferences.putString(key, "{}") }
        val classUnderTest = DeleteBookFromDeviceUseCase(
            RecordingDeviceLibrary(), RemoveUserPreferenceUseCase(preferences, OneUser), Servers("storyteller-1"), preferences, NoListener,
        )

        // When
        classUnderTest("lib-1", bookUuid = "uuid-1")

        // Then
        assertEquals(listOf(null, null), keys.map { key -> preferences.getStringOrNull(key) })
    }

    @Test
    fun `delete from device forgets the language mode of a book that is only on this device`() = runTest {
        // Given
        val preferences = InMemoryPreferences()
        preferences.putString(PreferencesKey.BookLanguageMode("uuid-1"), "bilingual")
        preferences.putString(PreferencesKey.BookLanguageMode("uuid-2"), "sheet")
        val classUnderTest = DeleteBookFromDeviceUseCase(RecordingDeviceLibrary(), RemoveUserPreferenceUseCase(preferences, OneUser), Servers(), preferences, NoListener)

        // When
        classUnderTest("lib-1", bookUuid = "uuid-1")

        // Then
        assertEquals(null, preferences.getStringOrNull(PreferencesKey.BookLanguageMode("uuid-1")))
        assertEquals("sheet", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("uuid-2")))
    }

    @Test
    fun `delete from device keeps the language mode of a Parrot Cloud book so the account's row is not removed`() = runTest {
        // Given
        val preferences = InMemoryPreferences()
        preferences.putString(PreferencesKey.BookLanguageMode("lib-1"), "bilingual")
        val classUnderTest = DeleteBookFromDeviceUseCase(
            RecordingDeviceLibrary(inParrotCloud = setOf("lib-1")), RemoveUserPreferenceUseCase(preferences, OneUser), Servers(), preferences, NoListener,
        )

        // When
        classUnderTest("lib-1", bookUuid = "lib-1")

        // Then
        assertEquals("bilingual", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("lib-1")))
        assertEquals(listOf("deleteFromDevice:lib-1"), calls)
    }

    @Test
    fun `forgetting a book's place also forgets its language mode`() = runTest {
        // Given: a cloud or server download leaves the device (BookDetailViewModel, AppDropboxDevice)
        val preferences = InMemoryPreferences()
        preferences.putString(PreferencesKey.BookLanguageMode("uuid-1"), "bilingual")
        preferences.putString(PreferencesKey.BookLanguageMode("uuid-2"), "sheet")
        val classUnderTest = ForgetReadAloudPlaceUseCase(RemoveUserPreferenceUseCase(preferences, OneUser), Servers(), preferences)

        // When
        classUnderTest("uuid-1")

        // Then
        assertEquals(null, preferences.getStringOrNull(PreferencesKey.BookLanguageMode("uuid-1")))
        assertEquals("sheet", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("uuid-2")))
    }

    @Test
    fun `forgetting a book's place keeps its language target when the language mode is kept`() = runTest {
        // Given
        val preferences = InMemoryPreferences()
        preferences.putString(PreferencesKey.BookLanguageTarget("uuid-1"), "de")
        val classUnderTest = ForgetReadAloudPlaceUseCase(RemoveUserPreferenceUseCase(preferences, OneUser), Servers(), preferences)

        // When
        classUnderTest("uuid-1", forgetLanguageMode = false)

        // Then
        assertEquals("de", preferences.getStringOrNull(PreferencesKey.BookLanguageTarget("uuid-1")))
    }

    @Test
    fun `forgetting a book's place forgets the language target of every linked copy`() = runTest {
        // Given
        val preferences = InMemoryPreferences()
        listOf("uuid-1", "lib-1", "abs-1", "other").forEach { preferences.putString(PreferencesKey.BookLanguageTarget(it), "de") }
        val classUnderTest = ForgetReadAloudPlaceUseCase(RemoveUserPreferenceUseCase(preferences, OneUser), Servers(), preferences)

        // When
        classUnderTest("uuid-1", copyIds = listOf("lib-1", "abs-1"))

        // Then
        assertEquals(listOf(null, null, null, "de"), listOf("uuid-1", "lib-1", "abs-1", "other").map { preferences.getStringOrNull(PreferencesKey.BookLanguageTarget(it)) })
    }

    @Test
    fun `delete from device forgets the language target kept under the library copy`() = runTest {
        // Given
        val preferences = InMemoryPreferences()
        preferences.putString(PreferencesKey.BookLanguageTarget("lib-1"), "de")
        val classUnderTest = DeleteBookFromDeviceUseCase(RecordingDeviceLibrary(), RemoveUserPreferenceUseCase(preferences, OneUser), Servers(), preferences, NoListener)

        // When
        classUnderTest("lib-1", bookUuid = "uuid-1")

        // Then
        assertEquals(null, preferences.getStringOrNull(PreferencesKey.BookLanguageTarget("lib-1")))
    }

    /** Only the server list is asked for. */
    private class Servers(vararg ids: String) : ServerRegistry {
        private val servers = ids.map { id -> ServerConfig(id, id, ServerType.Local, "", 0L) }
        override fun observeAllServers(): Flow<List<ServerConfig>> = flowOf(servers)
        override suspend fun getAllServers(): List<ServerConfig> = servers
        override suspend fun addServer(name: String, type: ServerType, baseUrl: String, instanceIds: List<String>): ServerConfig = error("not used")
        override suspend fun addServerWithId(id: String, name: String, type: ServerType, baseUrl: String): ServerConfig = error("not used")
        override suspend fun updateServer(config: ServerConfig) = error("not used")
        override suspend fun removeServer(serverId: String) = error("not used")
        override suspend fun getServer(serverId: String): ServerConfig? = servers.firstOrNull { it.id == serverId }
        override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = emptyFlow()
        override fun observeAuthState(serverId: String): Flow<ServerAuthState> = emptyFlow()
        override suspend fun isAuthenticated(serverId: String) = false
        override fun observeAuthenticatedServers(): Flow<List<ServerConfig>> = emptyFlow()
        override suspend fun getAuthenticatedServers(): List<ServerConfig> = emptyList()
        override suspend fun saveCredentials(credentials: ServerCredentials) = error("not used")
        override suspend fun getCredentials(serverId: String): ServerCredentials? = null
        override suspend fun clearCredentials(serverId: String) = error("not used")
        override suspend fun clearAllCredentials() = error("not used")
        override suspend fun deactivateServer(serverId: String) = error("not used")
    }

    @Test
    fun `delete from device tells the listener the book that left the device`() = runTest {
        // Given
        val told = mutableListOf<String>()
        val classUnderTest = DeleteBookFromDeviceUseCase(
            RecordingDeviceLibrary(), RemoveUserPreferenceUseCase(InMemoryPreferences(), OneUser), Servers(), InMemoryPreferences(),
            { uuid -> told += uuid },
        )

        // When
        classUnderTest("lib-1", bookUuid = "uuid-1")

        // Then
        assertEquals(listOf("uuid-1"), told)
    }

    private object NoListener : com.retro99.books.domain.DeletedBookListener {
        override fun onDeletedFromDevice(bookUuid: String) = Unit
    }

    private object OneUser : UserRegistry {
        override fun observeAllProfiles(): Flow<List<UserProfile>> = emptyFlow()
        override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = error("Unused")
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String): UserProfile? = null
        override fun observeActiveProfile(): Flow<UserProfile?> = emptyFlow()
        override suspend fun getActiveProfile(): UserProfile? = null
        override fun getActiveProfileId(): String = "user"
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles(): Boolean = true
        override fun isProfileActive(): Boolean = true
    }

    private inner class RecordingDeviceLibrary(private val inParrotCloud: Set<String> = emptySet()) : DeviceLibraryRepository {
        override suspend fun isInParrotCloud(libraryBookId: String) = libraryBookId in inParrotCloud

        override suspend fun deleteBookFromDevice(libraryBookId: String): CompletableResult {
            calls += "deleteFromDevice:$libraryBookId"
            return Ok(Unit)
        }

        override suspend fun keepDeviceFilesAsImports(libraryBookId: String): CompletableResult {
            calls += "keep:$libraryBookId"
            return Ok(Unit)
        }

        override fun observeLibraryBookIds(): Flow<Set<String>> = emptyFlow()
    }

    private inner class RecordingTransferManager : BookFileTransferManager {
        override fun supportsUpload(serverId: String) = true
        override fun supportsDownload(serverId: String) = true
        override fun supportsDeletion(serverId: String) = true
        override suspend fun enqueueUpload(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
            rightsAttestation: UploadRightsAttestation,
        ): String = error("Unused")
        override suspend fun backupAll(
            serverId: String,
            rightsAttestation: UploadRightsAttestation,
        ): BackupAllResult = error("Unused")
        override suspend fun enqueueDownload(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
        ): String = error("Unused")
        override suspend fun removeDownload(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
        ) = error("Unused")
        override suspend fun deleteRemoteBackup(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
        ) {
            calls += "delete:$serverId:$libraryBookId:$mediaType"
        }
        override suspend fun invalidateCloudFile(cloudBookFileId: String) = error("Unused")
        override suspend fun cancel(serverId: String, libraryBookId: String) = error("Unused")
        override suspend fun cancelTransfer(transferId: String) = error("Unused")
        override suspend fun retry(transferId: String) = error("Unused")
        override fun observeForBook(
            serverId: String,
            libraryBookId: String,
        ): Flow<List<BookFileTransfer>> = emptyFlow()
    }

    private inner class RecordingAutoBackupCoordinator : AutoBackupCoordinator {
        override suspend fun onBookImported(
            libraryBookId: String,
            mediaType: String,
        ): AutoBackupImportOutcome = AutoBackupImportOutcome.NotWanted

        override suspend fun promoteWaiting(): Int = 0

        override suspend fun forget(libraryBookId: String) {
            calls += "forget:$libraryBookId"
        }

        override suspend fun waitingBookIds(): List<String> = emptyList()
    }
}
