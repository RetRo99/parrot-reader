package com.retro99.reader.ui.tts

import com.retro99.books.domain.toBookFileUploadAttestation
import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.cloudaccount.domain.UploadRightsAttestationRepository
import com.retro99.cloudaccount.domain.model.isActiveFor
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CancellationException
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [PreparedBackupAccount::class])
class CloudPreparedBackupAccount(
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
        // Reading aloud is a local feature. An unreachable cloud identity means
        // "no backup for now", never a failure the reader has to report.
        null
    }
}
