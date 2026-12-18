package com.retro99.books.domain.usecase

import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.toBookFileUploadAttestation
import com.retro99.cloudaccount.domain.usecase.GetCurrentUploadRightsAttestationUseCase
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single
class StartBookFileUploadUseCase(
    @Provided private val transferManager: BookFileTransferManager,
    @Provided private val getCurrentUploadRightsAttestationUseCase: GetCurrentUploadRightsAttestationUseCase,
) {
    suspend operator fun invoke(
        serverId: String,
        libraryBookId: String,
        mediaType: String,
        localProfileId: String,
        /** False for a start the user did not ask for (auto-backup): a stopped audiobook stays stopped. */
        byUser: Boolean = true,
    ): String {
        val attestation = getCurrentUploadRightsAttestationUseCase(localProfileId).toBookFileUploadAttestation()
        return if (byUser) {
            transferManager.enqueueUpload(serverId, libraryBookId, mediaType, attestation)
        } else {
            transferManager.enqueueAutoUpload(serverId, libraryBookId, mediaType, attestation)
        }
    }
}
