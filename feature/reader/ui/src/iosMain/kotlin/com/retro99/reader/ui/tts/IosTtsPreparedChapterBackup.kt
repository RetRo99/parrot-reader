package com.retro99.reader.ui.tts

import com.retro99.analytics.api.Analytics
import com.retro99.base.AppInitializer
import com.retro99.base.IosNetworkPath
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.PreparedAudioBackupHold
import com.retro99.books.domain.PreparedAudioBackupSwitch
import com.retro99.database.api.books.BooksDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.books.domain.toBookFileUploadAttestation
import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.cloudaccount.domain.UploadRightsAttestationRepository
import com.retro99.cloudaccount.domain.model.isActiveFor
import com.retro99.reader.domain.tts.queuedBookOnDevice
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.ui.reader.PreparedChapterDownloadState
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * iPhone's prepared-chapter cloud side: the shared core, on the iPhone store, as Android's
 * `TtsPreparedChapterBackup`: it backs up what this phone prepares (under the shared
 * "Add new books automatically" rule), retries when cloud room appears, and runs the
 * start-up sweep as an app initializer.
 */
@Single(binds = [AppInitializer::class, IosTtsPreparedChapterBackup::class, PreparedAudioBackupHold::class])
class IosTtsPreparedChapterBackup(
    directory: TtsModelDirectory,
    private val prepared: TtsPreparedAudioStore,
    preparation: TtsChapterPreparationJob,
    audioCache: TtsAudioCache,
    audioGenerator: TtsAudioGenerator,
    writes: TtsPreparedChapterWriteCoordinator,
    readAloudEngine: TtsReadAloudEngine,
    @Provided getReaderSettingsUseCase: GetReaderSettingsUseCase,
    @Provided transfers: BookFileTransferManager,
    account: PreparedBackupAccount,
    network: PreparedBackupNetwork,
    @Provided analytics: Analytics,
    @Provided libraryBooks: LibraryBooksDatabase,
    @Provided books: BooksDatabase,
    @Provided backupSwitch: PreparedAudioBackupSwitch,
) : TtsPreparedChapterBackupCore(
    directory = directory,
    preparedStore = { prepared.store },
    audioCache = audioCache,
    audioGenerator = audioGenerator,
    writes = writes,
    readAloudEngine = readAloudEngine,
    getReaderSettingsUseCase = getReaderSettingsUseCase,
    transfers = transfers,
    account = account,
    network = network,
    analytics = analytics,
    bookOnDevice = { id -> queuedBookOnDevice(libraryBooks, books, id.bookId, id.serverId) },
    backupSwitch = backupSwitch,
) {
    init {
        // As on Android: preparation knows nothing about the cloud; backup attaches itself.
        preparation.onPrepared = ::backUpWhenPrepared
    }

    /**
     * Gets the cloud's copy of a chapter (made with any settings) onto this phone before it
     * plays, and waits for it. True when the chapter is here now.
     */
    internal suspend fun fetchBeforePlaying(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        voiceCandidates: List<Pair<PreparedVoiceSettings, String>> = emptyList(),
        timeoutMs: Long = FETCH_TIMEOUT_MS,
    ): Boolean {
        if (prepared.store.playableChapter(id) != null) return true
        val started = download(id, settings, voiceCandidates)
        if (started == PreparedChapterDownloadState.Installed) return true
        if (started != PreparedChapterDownloadState.Downloading && started != PreparedChapterDownloadState.Installing) return false
        return withTimeoutOrNull(timeoutMs) {
            settled.first {
                downloadStateOf(id, settings, voiceCandidates) !in setOf(PreparedChapterDownloadState.Downloading, PreparedChapterDownloadState.Installing)
            }
            prepared.store.playableChapter(id) != null
        } ?: false
    }

    private companion object {
        // The queue itself gives up on a download with no progress for 30 seconds.
        const val FETCH_TIMEOUT_MS = 60_000L
    }
}

@Single(binds = [AppInitializer::class])
class IosNetworkPathStartup : AppInitializer {
    override fun initialize() = IosNetworkPath.start()
}

@Single(binds = [PreparedBackupNetwork::class])
class IosPreparedBackupNetwork : PreparedBackupNetwork {
    override fun onUnmeteredNetwork(): Boolean = IosNetworkPath.unmetered

    override fun onMeteredNetwork(): Boolean = IosNetworkPath.metered
}

/** As Android's `CloudPreparedBackupAccount`: the cloud account facts the download needs. */
@Single(binds = [PreparedBackupAccount::class])
class IosCloudPreparedBackupAccount(
    @Provided private val users: UserRegistry,
    @Provided private val profileLinks: CloudProfileLinkRepository,
    @Provided private val accounts: CloudAccountRepository,
    @Provided private val attestations: UploadRightsAttestationRepository,
) : PreparedBackupAccount {

    override suspend fun snapshot(): PreparedBackupAccountSnapshot? = try {
        val localProfileId = users.getActiveProfileIdOrDefault()
        val link = profileLinks.getForLocalProfile(localProfileId)
        if (!link.isActiveFor(accounts.currentAuthState())) {
            null
        } else {
            PreparedBackupAccountSnapshot(
                localProfileId = localProfileId,
                autoBackupEnabled = link?.autoBackupEnabled == true,
                cloudUserId = link?.cloudUserId.orEmpty(),
                attestation = if (attestations.requiresReattestation(localProfileId)) {
                    null
                } else {
                    attestations.current(localProfileId)?.toBookFileUploadAttestation()
                },
            )
        }
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        // Reading aloud is a local feature: an unreachable cloud identity means "nothing to fetch".
        null
    }
}
