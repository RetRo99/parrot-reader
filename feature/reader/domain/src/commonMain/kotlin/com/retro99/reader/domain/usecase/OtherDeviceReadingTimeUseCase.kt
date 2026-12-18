package com.retro99.reader.domain.usecase

import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.books.PositionEntity
import com.retro99.reader.domain.linked.observedAtMillis
import com.retro99.reader.domain.model.toPositionDomainModel
import com.retro99.server.api.InstallationDeviceIdentity
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/**
 * When the book was last read on another device, as far as this device has synced it: the
 * stored cloud copy and a local row that came from the cloud, leaving out this device's own
 * uploads. Null when no such reading is known. Read aloud's kept place gives way to newer
 * reading elsewhere (RA-12).
 */
@Factory
class OtherDeviceReadingTimeUseCase(
    @Provided private val positionDatabase: PositionDatabase,
    @Provided private val installationDeviceIdentity: InstallationDeviceIdentity,
) {
    suspend operator fun invoke(serverId: String, bookUuid: String): Long? {
        val thisDevice = installationDeviceIdentity.getOrCreate().id
        return listOfNotNull(
            positionDatabase.getRemotePositionByBookUuid(bookUuid),
            positionDatabase.getPositionByBookUuid(bookUuid)?.takeIf { it.origin == PositionEntity.ORIGIN_REMOTE },
        )
            .map { it.toPositionDomainModel(serverId) }
            .filter { it.sourceDeviceId == null || it.sourceDeviceId != thisDevice }
            .mapNotNull { it.observedAtMillis ?: it.timestamp }
            .maxOrNull()
    }
}
