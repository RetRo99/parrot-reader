package com.retro99.books.data.transfer

import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.domain.AutoBackupCoordinator
import com.retro99.books.domain.AutoBackupImportOutcome
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.BookFileTransferRejectedException
import com.retro99.books.domain.usecase.StartBookFileUploadUseCase
import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CloudBookStorage
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.cloudaccount.domain.UploadRightsAttestationRepository
import com.retro99.cloudaccount.domain.model.isActiveFor
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [AutoBackupCoordinator::class])
class AutoBackupCoordinatorImpl(
    @Provided private val preferences: Preferences,
    @Provided private val userRegistry: UserRegistry,
    @Provided private val transferManager: BookFileTransferManager,
    @Provided private val cloudAccountRepository: CloudAccountRepository,
    @Provided private val cloudProfileLinkRepository: CloudProfileLinkRepository,
    @Provided private val uploadRightsAttestationRepository: UploadRightsAttestationRepository,
    @Provided private val startBookFileUploadUseCase: StartBookFileUploadUseCase,
    @Provided private val libraryBooksDatabase: LibraryBooksDatabase,
    @Provided private val cloudBookStorage: CloudBookStorage,
) : AutoBackupCoordinator {

    private val lock = Mutex()

    override suspend fun onBookImported(
        libraryBookId: String,
        mediaType: String,
    ): AutoBackupImportOutcome {
        if (!transferManager.supportsUpload(PARROT_CLOUD_SERVER_ID)) {
            return AutoBackupImportOutcome.NotWanted
        }
        return try {
            val localProfileId = userRegistry.getActiveProfileIdOrDefault()
            if (!wantsAutoBackup(localProfileId)) return AutoBackupImportOutcome.NotWanted
            if (uploadRightsAttestationRepository.requiresReattestation(localProfileId)) {
                return AutoBackupImportOutcome.NeedsAttestation
            }
            queueOrWait(localProfileId, libraryBookId, mediaType)
    } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            // Import is local-first. An unavailable cloud identity must not fail it.
            AutoBackupImportOutcome.NotWanted
        }
    }

    override suspend fun promoteWaiting(): Int = lock.withLock {
        val localProfileId = userRegistry.getActiveProfileIdOrDefault()
        if (read(localProfileId).isEmpty()) return 0
        try {
            // Signed out, unlinked, or the switch turned off: the user opted out of
            // everything not yet queued, so nothing is kept waiting either.
            if (!wantsAutoBackup(localProfileId)) {
                write(localProfileId, emptyList())
                return 0
            }
            // A book is never queued on an attestation the user has not accepted.
            if (uploadRightsAttestationRepository.requiresReattestation(localProfileId)) return 0

            var queued = 0
            val stillWaiting = mutableListOf<PendingAutoBackup>()
            read(localProfileId).forEach { pending ->
                // A book that is gone is nothing to back up.
                if (libraryBooksDatabase.getLibraryBookById(pending.libraryBookId) == null) {
                    return@forEach
                }
                val outcome = queue(localProfileId, pending.libraryBookId, pending.mediaType)
                when (outcome) {
                    AutoBackupImportOutcome.Queued -> queued++
                    AutoBackupImportOutcome.Waiting -> stillWaiting += pending
                    AutoBackupImportOutcome.NotWanted,
                    AutoBackupImportOutcome.NeedsAttestation,
                    -> Unit
                }
            }
            write(localProfileId, stillWaiting)
            queued
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            // Nothing is forgotten on a failure to read the cloud's mind: the next
            // completed sync or the next start tries again.
            0
        }
    }

    override suspend fun forget(libraryBookId: String) {
        lock.withLock {
            val localProfileId = userRegistry.getActiveProfileIdOrDefault()
            val remaining = read(localProfileId).filterNot { pending ->
                pending.libraryBookId == libraryBookId
            }
            write(localProfileId, remaining)
        }
    }

    override suspend fun waitingBookIds(): List<String> {
        val localProfileId = userRegistry.getActiveProfileIdOrDefault()
        return read(localProfileId).map { pending -> pending.libraryBookId }
    }

    /**
     * Queues the book's file, or remembers the book when the engine refuses it
     * because its metadata has not reached the cloud yet.
     */
    private suspend fun queueOrWait(
        localProfileId: String,
        libraryBookId: String,
        mediaType: String,
    ): AutoBackupImportOutcome {
        val outcome = queue(localProfileId, libraryBookId, mediaType)
        if (outcome != AutoBackupImportOutcome.Waiting) return outcome
        lock.withLock {
            val pending = read(localProfileId)
            if (pending.none { entry -> entry.libraryBookId == libraryBookId }) {
                write(localProfileId, pending + PendingAutoBackup(libraryBookId, mediaType))
            }
        }
        return AutoBackupImportOutcome.Waiting
    }

    /**
     * One attempt at the engine. The attestation sent with the upload is the one
     * the user accepted, read through [StartBookFileUploadUseCase]; a book is
     * never queued on any other.
     */
    private suspend fun queue(
        localProfileId: String,
        libraryBookId: String,
        mediaType: String,
    ): AutoBackupImportOutcome = try {
        startBookFileUploadUseCase(
            serverId = PARROT_CLOUD_SERVER_ID,
            libraryBookId = libraryBookId,
            mediaType = mediaType,
            localProfileId = localProfileId,
            byUser = false,
        )
        AutoBackupImportOutcome.Queued
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: BookFileTransferRejectedException) {
        AutoBackupImportOutcome.NotWanted
    } catch (_: Exception) {
        // The book's metadata has not reached the cloud yet, or the cloud is not
        // reachable at all. Either way the file follows later.
        AutoBackupImportOutcome.Waiting
    }

    private suspend fun wantsAutoBackup(localProfileId: String): Boolean {
        // Sync-only mode: Parrot Cloud takes no books, so none is queued or kept waiting.
        if (!cloudBookStorage.enabled.value) return false
        val profileLink = cloudProfileLinkRepository.getForLocalProfile(localProfileId)
            ?: return false
        if (!profileLink.isActiveFor(cloudAccountRepository.currentAuthState())) return false
        return profileLink.autoBackupEnabled
    }

    private fun key(localProfileId: String) =
        PreferencesKey.UserScoped(localProfileId, PENDING_AUTO_BACKUPS_KEY)

    private fun read(localProfileId: String): List<PendingAutoBackup> =
        preferences.getObject<List<PendingAutoBackup>>(key(localProfileId)).orEmpty()

    private fun write(localProfileId: String, pending: List<PendingAutoBackup>) {
        preferences.putObject(key(localProfileId), pending)
    }

    private companion object {
        const val PENDING_AUTO_BACKUPS_KEY = "PendingAutoBackups"
    }
}

/** One book waiting for its metadata to reach the cloud before its file follows. */
@Serializable
internal data class PendingAutoBackup(
    val libraryBookId: String,
    val mediaType: String,
)
