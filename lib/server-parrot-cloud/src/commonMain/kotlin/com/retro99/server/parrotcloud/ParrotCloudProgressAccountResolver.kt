package com.retro99.server.parrotcloud

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.base.server.ServerType
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.server.api.ServerRegistry
import com.retro99.sync.domain.ProgressAccountResolver
import com.retro99.user.api.UserRegistry
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

// Does not implement ProgressAccountResolver on purpose: Koin would bind it to the interface too, and
// only DropboxAwareProgressAccountResolver may answer that.
@Single
class ParrotCloudProgressAccountResolver(
    @Provided private val profileLinkRepository: CloudProfileLinkRepository,
    @Provided private val userRegistry: UserRegistry,
) {
    suspend fun accountId(serverId: String): String? =
        if (serverId == LOCAL_SERVER_ID || serverId == PARROT_CLOUD_SERVER_ID) {
            profileLinkRepository.getForLocalProfile(userRegistry.getActiveProfileIdOrDefault())?.cloudUserId
        } else {
            serverId
        }
}

/**
 * The resolver the app uses: [ParrotCloudProgressAccountResolver]'s answers, plus a Dropbox server
 * (one per device, with an id of its own) answers the cloud user like the library does, since the
 * places of its books wait in the same Parrot Cloud queue.
 */
@Single(binds = [ProgressAccountResolver::class])
class DropboxAwareProgressAccountResolver(
    private val cloud: ParrotCloudProgressAccountResolver,
    @Provided private val serverRegistry: ServerRegistry,
) : ProgressAccountResolver {
    override suspend fun accountId(serverId: String): String? =
        if (serverRegistry.getServer(serverId)?.type == ServerType.Dropbox) {
            cloud.accountId(LOCAL_SERVER_ID)
        } else {
            cloud.accountId(serverId)
        }
}
