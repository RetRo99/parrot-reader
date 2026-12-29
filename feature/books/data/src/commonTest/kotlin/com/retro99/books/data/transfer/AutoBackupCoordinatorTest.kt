package com.retro99.books.data.transfer

import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.domain.AutoBackupImportOutcome
import com.retro99.books.domain.BackupAllResult
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.BookFileTransferRejectedException
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.UploadRightsAttestation
import com.retro99.books.domain.usecase.StartBookFileUploadUseCase
import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CloudBookStorage
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.cloudaccount.domain.UploadRightsAttestationRepository
import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.model.CloudProfileLink
import com.retro99.cloudaccount.domain.model.CloudProfileLinkResult
import com.retro99.cloudaccount.domain.model.CloudRegistrationResult
import com.retro99.cloudaccount.domain.model.UploadAttestationRecord
import com.retro99.cloudaccount.domain.usecase.GetCurrentUploadRightsAttestationUseCase
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

class AutoBackupCoordinatorTest {

    @Test
    fun importedBookBeforeItsMetadataSyncedWaitsAndDoesNotFail() = runTest {
        // Given a book just imported with the file picker, with automatic backup on
        val world = World()

        // When its backup is queued at once, which the engine refuses
        val outcome = world.coordinator().onBookImported(BOOK_ID, MEDIA_TYPE)

        // Then the book is waiting, nothing was queued, and nothing failed
        assertEquals(AutoBackupImportOutcome.Waiting, outcome)
        assertEquals(emptyList(), world.transfers.uploaded)
        assertEquals(listOf(BOOK_ID), world.coordinator().waitingBookIds())
    }

    @Test
    fun nothingIsQueuedWhileBookStorageIsOff() = runTest {
        val world = World()
        world.bookStorage.enabled.value = false

        val outcome = world.coordinator().onBookImported(BOOK_ID, MEDIA_TYPE)

        assertEquals(AutoBackupImportOutcome.NotWanted, outcome)
        assertEquals(0, world.transfers.enqueueCalls)
        assertTrue(world.coordinator().waitingBookIds().isEmpty())
    }

    @Test
    fun waitingBooksAreForgottenWhenBookStorageTurnsOff() = runTest {
        val world = World()
        val coordinator = world.coordinator()
        coordinator.onBookImported(BOOK_ID, MEDIA_TYPE)
        assertEquals(listOf(BOOK_ID), coordinator.waitingBookIds())

        world.bookStorage.enabled.value = false
        world.books.synced(BOOK_ID)

        assertEquals(0, coordinator.promoteWaiting())
        assertTrue(coordinator.waitingBookIds().isEmpty())
        assertEquals(emptyList(), world.transfers.uploaded)
    }

    @Test
    fun narratedEpubIsNotWantedAndNotKeptWaiting() = runTest {
        val world = World()
        world.transfers.rejection = BookFileTransferRejectedException("narrated_edition")
        val coordinator = world.coordinator()

        assertEquals(AutoBackupImportOutcome.NotWanted, coordinator.onBookImported(BOOK_ID, "readaloud"))
        assertTrue(coordinator.waitingBookIds().isEmpty())
        assertEquals(0, coordinator.promoteWaiting())
    }

    @Test
    fun protectedBookIsNotKeptInAutomaticBackupRetryQueue() = runTest {
        val world = World()
        world.transfers.rejection = BookFileTransferRejectedException("drm_protected")
        val coordinator = world.coordinator()

        assertEquals(AutoBackupImportOutcome.NotWanted, coordinator.onBookImported(BOOK_ID, MEDIA_TYPE))
        assertTrue(coordinator.waitingBookIds().isEmpty())
        assertEquals(0, coordinator.promoteWaiting())
        assertEquals(1, world.transfers.enqueueCalls)
    }

    @Test
    fun suspendedUploadIsNotKeptInAutomaticBackupRetryQueue() = runTest {
        val world = World()
        world.transfers.rejection = BookFileTransferRejectedException("backups_suspended")
        val coordinator = world.coordinator()

        assertEquals(AutoBackupImportOutcome.NotWanted, coordinator.onBookImported(BOOK_ID, MEDIA_TYPE))
        assertTrue(coordinator.waitingBookIds().isEmpty())
        assertEquals(0, coordinator.promoteWaiting())
        assertEquals(1, world.transfers.enqueueCalls)
    }

    @Test
    fun aWaitingBookIsQueuedExactlyOnceAfterItsMetadataSynced() = runTest {
        // Given
        val world = World()
        val coordinator = world.coordinator()
        coordinator.onBookImported(BOOK_ID, MEDIA_TYPE)

        // When its metadata reaches the cloud and every promotion since runs
        world.books.synced(BOOK_ID)
        val first = coordinator.promoteWaiting()
        val second = coordinator.promoteWaiting()

        // Then
        assertEquals(1, first)
        assertEquals(0, second)
        assertEquals(listOf(BOOK_ID), world.transfers.uploaded)
        assertEquals(emptyList(), coordinator.waitingBookIds())
    }

    @Test
    fun aWaitingBookSurvivesAnAppRestart() = runTest {
        // Given a waiting book and a new process: same preferences, new coordinator
        val world = World()
        world.coordinator().onBookImported(BOOK_ID, MEDIA_TYPE)

        // When
        val afterRestart = world.coordinator(fresh = true)
        world.books.synced(BOOK_ID)

        // Then
        assertEquals(listOf(BOOK_ID), afterRestart.waitingBookIds())
        assertEquals(1, afterRestart.promoteWaiting())
        assertEquals(listOf(BOOK_ID), world.transfers.uploaded)
    }

    @Test
    fun switchingAutoBackupOffClearsWhatWasWaiting() = runTest {
        // Given
        val world = World()
        val coordinator = world.coordinator()
        coordinator.onBookImported(BOOK_ID, MEDIA_TYPE)

        // When the user switches automatic backup off and the book's metadata syncs
        world.links.autoBackupEnabled = false
        world.books.synced(BOOK_ID)
        val queued = coordinator.promoteWaiting()

        // Then nothing is uploaded and nothing is left waiting
        assertEquals(0, queued)
        assertEquals(emptyList(), world.transfers.uploaded)
        assertEquals(emptyList(), coordinator.waitingBookIds())
    }

    @Test
    fun signingOutClearsWhatWasWaiting() = runTest {
        // Given
        val world = World()
        val coordinator = world.coordinator()
        coordinator.onBookImported(BOOK_ID, MEDIA_TYPE)

        // When
        world.account.authState = CloudAuthState.SignedOut
        world.books.synced(BOOK_ID)
        val queued = coordinator.promoteWaiting()

        // Then
        assertEquals(0, queued)
        assertEquals(emptyList(), world.transfers.uploaded)
        assertEquals(emptyList(), coordinator.waitingBookIds())
    }

    @Test
    fun deletingTheBookClearsWhatWasWaiting() = runTest {
        // Given
        val world = World()
        val coordinator = world.coordinator()
        coordinator.onBookImported(BOOK_ID, MEDIA_TYPE)

        // When the book is deleted before its metadata ever synced
        world.books.deleted(BOOK_ID)
        val queued = coordinator.promoteWaiting()

        // Then
        assertEquals(0, queued)
        assertEquals(emptyList(), world.transfers.uploaded)
        assertEquals(emptyList(), coordinator.waitingBookIds())
    }

    @Test
    fun aBookImportedWithAutoBackupOffIsNeverQueued() = runTest {
        // Given
        val world = World()
        world.links.autoBackupEnabled = false

        // When
        val outcome = world.coordinator().onBookImported(BOOK_ID, MEDIA_TYPE)
        world.books.synced(BOOK_ID)
        val queued = world.coordinator().promoteWaiting()

        // Then
        assertEquals(AutoBackupImportOutcome.NotWanted, outcome)
        assertEquals(0, queued)
        assertEquals(emptyList(), world.transfers.uploaded)
        assertEquals(emptyList(), world.coordinator().waitingBookIds())
    }

    @Test
    fun aBackupTheUserRemovedByHandIsNotQueuedAgain() = runTest {
        // Given a waiting book whose backup the user removed in the app
        val world = World()
        val coordinator = world.coordinator()
        coordinator.onBookImported(BOOK_ID, MEDIA_TYPE)

        // When
        coordinator.forget(BOOK_ID)
        world.books.synced(BOOK_ID)
        val queued = coordinator.promoteWaiting()

        // Then
        assertEquals(0, queued)
        assertEquals(emptyList(), world.transfers.uploaded)
        assertEquals(emptyList(), coordinator.waitingBookIds())
    }

    @Test
    fun aBookWhoseMetadataHasSyncedIsQueuedStraightAway() = runTest {
        // Given
        val world = World()
        world.books.synced(BOOK_ID)

        // When
        val outcome = world.coordinator().onBookImported(BOOK_ID, MEDIA_TYPE)

        // Then
        assertEquals(AutoBackupImportOutcome.Queued, outcome)
        assertEquals(listOf(BOOK_ID), world.transfers.uploaded)
        assertEquals(emptyList(), world.coordinator().waitingBookIds())
    }

    @Test
    fun theAcceptedAttestationIsTheOneSentWithALaterUpload() = runTest {
        // Given the attestation the user accepted when turning the switch on
        val world = World()
        val coordinator = world.coordinator()
        coordinator.onBookImported(BOOK_ID, MEDIA_TYPE)

        // When the book is queued later
        world.books.synced(BOOK_ID)
        coordinator.promoteWaiting()

        // Then that record is what travels with the upload
        assertEquals(
            listOf(ACCEPTED_ATTESTATION.attestedAt),
            world.transfers.attestations.map { attestation -> attestation.attestedAt },
        )
    }

    @Test
    fun anAttestationDueAgainAsksRatherThanQueuing() = runTest {
        // Given
        val world = World()
        world.attestations.requiresReattestation = true

        // When
        val outcome = world.coordinator().onBookImported(BOOK_ID, MEDIA_TYPE)

        // Then
        assertEquals(AutoBackupImportOutcome.NeedsAttestation, outcome)
        assertTrue(world.transfers.uploaded.isEmpty())
        assertEquals(emptyList(), world.coordinator().waitingBookIds())
    }

    @Test
    fun aWaitingBookIsNotQueuedWhileTheAttestationIsDueAgain() = runTest {
        // Given
        val world = World()
        val coordinator = world.coordinator()
        coordinator.onBookImported(BOOK_ID, MEDIA_TYPE)

        // When the rights text changes before the book's metadata syncs
        world.attestations.requiresReattestation = true
        world.books.synced(BOOK_ID)
        val queued = coordinator.promoteWaiting()

        // Then nothing is uploaded on an attestation the user never accepted,
        // and the book keeps waiting
        assertEquals(0, queued)
        assertEquals(emptyList(), world.transfers.uploaded)
        assertEquals(listOf(BOOK_ID), coordinator.waitingBookIds())
    }

    // -----------------------------------------------------------------------

    private class World {
        val preferences = InMemoryPreferences()
        val transfers = FakeTransferManager()
        val books = FakeLibraryBooks()
        val links = FakeProfileLinks()
        val account = FakeCloudAccountRepository()
        val attestations = FakeAttestations()
        val bookStorage = FakeBookStorage()
        private var cached: AutoBackupCoordinatorImpl? = null

        init {
            books.transfers = transfers
        }

        fun coordinator(fresh: Boolean = false): AutoBackupCoordinatorImpl {
            if (fresh) cached = null
            return cached ?: AutoBackupCoordinatorImpl(
                preferences = preferences,
                userRegistry = FakeUserRegistry(),
                transferManager = transfers,
                cloudAccountRepository = account,
                cloudProfileLinkRepository = links,
                uploadRightsAttestationRepository = attestations,
                startBookFileUploadUseCase = StartBookFileUploadUseCase(
                    transferManager = transfers,
                    getCurrentUploadRightsAttestationUseCase =
                        GetCurrentUploadRightsAttestationUseCase(attestations),
                ),
                libraryBooksDatabase = books,
                cloudBookStorage = bookStorage,
            ).also { coordinator -> cached = coordinator }
        }
    }

    private class FakeBookStorage : CloudBookStorage {
        override val enabled = MutableStateFlow(true)
        override suspend fun refresh() = Unit
    }

    /** Refuses a book whose metadata has not reached the cloud, as the engine does. */
    private class FakeTransferManager : BookFileTransferManager {
        val uploaded = mutableListOf<String>()
        val attestations = mutableListOf<UploadRightsAttestation>()
        var metadataSynced = mutableSetOf<String>()
        var rejection: Exception? = null
        var enqueueCalls = 0

        override fun supportsUpload(serverId: String): Boolean = serverId == PARROT_CLOUD_SERVER_ID
        override fun supportsDownload(serverId: String): Boolean = true
        override fun supportsDeletion(serverId: String): Boolean = true

        override suspend fun enqueueUpload(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
            rightsAttestation: UploadRightsAttestation,
        ): String {
            enqueueCalls++
            rejection?.let { throw it }
            check(libraryBookId in metadataSynced) {
                "Book metadata must sync before its file can be backed up"
            }
            uploaded += libraryBookId
            attestations += rightsAttestation
            return "transfer-$libraryBookId"
        }

        override suspend fun backupAll(
            serverId: String,
            rightsAttestation: UploadRightsAttestation,
        ): BackupAllResult = BackupAllResult(0, 0)

        override suspend fun enqueueDownload(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
        ): String = "download"

        override suspend fun removeDownload(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
        ) = Unit

        override suspend fun deleteRemoteBackup(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
        ) = Unit

        override suspend fun invalidateCloudFile(cloudBookFileId: String) = Unit
        override suspend fun cancel(serverId: String, libraryBookId: String) = Unit
        override suspend fun cancelTransfer(transferId: String) = Unit
        override suspend fun retry(transferId: String) = Unit
        override fun observeForBook(
            serverId: String,
            libraryBookId: String,
        ): Flow<List<BookFileTransfer>> = flowOf(emptyList())
    }

    private class FakeLibraryBooks : LibraryBooksDatabase {
        private val books = mutableMapOf(
            BOOK_ID to LibraryBookEntity(
                libraryBookId = BOOK_ID,
                title = "A book",
                addedAt = "2026-10-11T09:00:00Z",
            ),
        )
        lateinit var transfers: FakeTransferManager

        fun synced(libraryBookId: String) {
            books[libraryBookId] = books.getValue(libraryBookId).copy(remoteRevision = 7)
            transfers.metadataSynced += libraryBookId
        }

        fun deleted(libraryBookId: String) {
            books.remove(libraryBookId)
            transfers.metadataSynced -= libraryBookId
        }

        override suspend fun upsertLibraryBook(book: LibraryBookEntity) {
            books[book.libraryBookId] = book
        }

        override fun observeLibraryBooks(): Flow<List<LibraryBookEntity>> =
            flowOf(books.values.toList())

        override suspend fun getLibraryBookById(libraryBookId: String): LibraryBookEntity? =
            books[libraryBookId]

        override suspend fun findLibraryBookBySourceHash(
            algorithm: String,
            hash: String,
        ): LibraryBookEntity? = null

        override suspend fun countLibraryBooksWithDeviceFiles(): Int = books.size

        override suspend fun updateLastOpenedAt(libraryBookId: String, lastOpenedAt: String) = Unit

        override suspend fun deleteBookFromDevice(libraryBookId: String) {
            deleted(libraryBookId)
        }

        override suspend fun insertImportedBook(
            book: LibraryBookEntity,
            file: DeviceFileEntity,
            outboxEntry: SyncOutboxEntry,
        ) {
            books[book.libraryBookId] = book
        }
    }

    private class FakeProfileLinks : CloudProfileLinkRepository {
        var autoBackupEnabled = true
        var link: CloudProfileLink? = null

        override suspend fun getForLocalProfile(localProfileId: String): CloudProfileLink? =
            (link ?: DEFAULT_LINK).copy(autoBackupEnabled = autoBackupEnabled)

        override suspend fun getForCloudAccount(cloudUserId: String): CloudProfileLink? = null

        override fun observeForLocalProfile(localProfileId: String): Flow<CloudProfileLink?> =
            MutableStateFlow(DEFAULT_LINK)

        override suspend fun link(
            localProfileId: String,
            cloudUserId: String,
        ): CloudProfileLinkResult = CloudProfileLinkResult.Linked(DEFAULT_LINK)

        override suspend fun setSyncEnabled(localProfileId: String, enabled: Boolean) = Unit

        override suspend fun setAutoBackupEnabled(localProfileId: String, enabled: Boolean) {
            autoBackupEnabled = enabled
        }

        override suspend fun setUploadAttestation(
            localProfileId: String,
            cloudUserId: String,
            attestation: UploadAttestationRecord,
        ) = Unit

        override suspend fun deactivate(localProfileId: String) = Unit
        override suspend fun unlink(localProfileId: String) = Unit
    }

    private class FakeCloudAccountRepository : CloudAccountRepository {
        var authState: CloudAuthState = CloudAuthState.SignedIn(CloudAccount(CLOUD_USER_ID, "a@b.c"))
        override fun observeAuthState(): Flow<CloudAuthState> = flowOf(authState)
        override suspend fun currentAuthState(): CloudAuthState = authState
        override suspend fun <T> withProfileSession(
            localProfileId: String,
            operation: suspend () -> T,
        ): T = operation()

        override suspend fun register(
            localProfileId: String,
            email: String,
            password: String,
        ): CloudRegistrationResult =
            CloudRegistrationResult.SignedIn(CloudAccount(CLOUD_USER_ID, email))

        override suspend fun signIn(
            localProfileId: String,
            email: String,
            password: String,
        ): CloudAccount = CloudAccount(CLOUD_USER_ID, email)

        override suspend fun signInWithGoogle(localProfileId: String): CloudAccount =
            CloudAccount(CLOUD_USER_ID, null)

        override suspend fun restoreSession(localProfileId: String): CloudAuthState = authState
        override suspend fun signOut(localProfileId: String) {
            authState = CloudAuthState.SignedOut
        }

        override suspend fun deleteAccount(localProfileId: String) = Unit
    }

    private class FakeAttestations : UploadRightsAttestationRepository {
        var requiresReattestation = false
        override suspend fun current(localProfileId: String): UploadAttestationRecord =
            ACCEPTED_ATTESTATION

        override suspend fun record(localProfileId: String): UploadAttestationRecord =
            ACCEPTED_ATTESTATION

        override suspend fun requiresReattestation(localProfileId: String): Boolean =
            requiresReattestation
    }

    private class FakeUserRegistry : UserRegistry {
        override fun observeAllProfiles(): Flow<List<UserProfile>> = flowOf(emptyList())
        override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile =
            UserProfile(id = PROFILE_ID, name = name, createdAt = 0L)

        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String): UserProfile? = null
        override fun observeActiveProfile(): Flow<UserProfile?> = flowOf(null)
        override suspend fun getActiveProfile(): UserProfile? = null
        override fun getActiveProfileId(): String = PROFILE_ID
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles(): Boolean = true
        override fun isProfileActive(): Boolean = true
    }

    private companion object {
        const val BOOK_ID = "book-1"
        const val MEDIA_TYPE = "ebook"
        const val PROFILE_ID = "profile-1"
        const val CLOUD_USER_ID = "cloud-user-1"
        val ACCEPTED_ATTESTATION = UploadAttestationRecord(
            attestedAt = "2026-10-01T10:00:00Z",
            tosVersion = "parrot-cloud-backup-tos-2026-01-01.1",
            attestationVersion = "attest-rights-v1",
        )
        val DEFAULT_LINK = CloudProfileLink(
            localProfileId = PROFILE_ID,
            cloudUserId = CLOUD_USER_ID,
            syncEnabled = true,
            autoBackupEnabled = true,
            uploadAttestation = ACCEPTED_ATTESTATION,
        )
    }
}
