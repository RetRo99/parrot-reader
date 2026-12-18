package com.retro99.reader.domain.usecase

import com.github.michaelbull.result.Err
import com.retro99.base.nowMillis
import com.retro99.base.result.AppError
import com.retro99.base.result.CompletableResult
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.model.toServerPosition
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.ServerPosition
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided
import kotlin.time.Clock

/**
 * Use case for saving reading progress.
 * Saves the local position and durable remote-delivery intent. Network delivery
 * is handled by the shared synchronization coordinator.
 *
 * Follows the Books pattern: uses AuthenticatedRepositoryProvider directly
 * to get ServerReaderRepository, which owns both local and remote position data.
 */
@Factory
class SaveReadingProgressUseCase(
    @Provided private val repositoryProvider: AuthenticatedRepositoryProvider,
    @Provided private val installationDeviceIdentity: InstallationDeviceIdentity,
) {
    suspend operator fun invoke(progress: PositionDomainModel): CompletableResult {
        val serverRepository = repositoryProvider.getReaderRepository(progress.serverId)
            ?: return Err(AppError.NotFoundError("Server not found: ${progress.serverId}"))

        return serverRepository.saveLocalPositionWithSync(
            bookUuid = progress.bookUuid,
            position = progress.toServerPosition().copy(
                // A fresh delivery timestamp so the server accepts the position.
                timestamp = nowMillis(),
                observedAt = progress.observedAt ?: Clock.System.now().toString(),
                localGeneration = 0L,
                remoteRevision = null,
            ).withOriginatingDevice(),
        )
    }

    private fun ServerPosition.withOriginatingDevice(): ServerPosition {
        val identity = installationDeviceIdentity.getOrCreate()
        return copy(
            deviceName = identity.name,
            sourceDeviceId = identity.id,
        )
    }
}
