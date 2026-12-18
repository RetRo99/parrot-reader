package com.retro99.database.implementation.dao.library

import com.retro99.database.api.library.CopyFingerprintDatabase
import com.retro99.database.api.library.CopyFingerprintEntity
import com.retro99.database.implementation.Copy_fingerprint
import com.retro99.database.implementation.DatabaseManager

internal class CopyFingerprintSqlDelightDao(
    private val databaseManager: DatabaseManager,
) : CopyFingerprintDatabase {
    override suspend fun upsert(fingerprint: CopyFingerprintEntity) {
        databaseManager.write {
            copyFingerprintQueries.upsertFingerprint(
                fingerprint.serverId, fingerprint.copyUuid, fingerprint.fileRole,
                fingerprint.algorithm, fingerprint.hash, fingerprint.size, fingerprint.computedAt,
            )
        }
    }

    override suspend fun forCopy(serverId: String, copyUuid: String): List<CopyFingerprintEntity> = databaseManager.read {
        copyFingerprintQueries.selectForCopy(serverId, copyUuid).executeAsList().map(Copy_fingerprint::toEntity)
    }

    override suspend fun all(): List<CopyFingerprintEntity> = databaseManager.read {
        copyFingerprintQueries.selectAll().executeAsList().map(Copy_fingerprint::toEntity)
    }

    override suspend fun copyExists(serverId: String, copyUuid: String): Boolean = databaseManager.read {
        copyFingerprintQueries.copyExists(serverId, copyUuid).executeAsOne()
    }

    override suspend fun deleteForServer(serverId: String) {
        databaseManager.write { copyFingerprintQueries.deleteForServer(serverId) }
    }
}

private fun Copy_fingerprint.toEntity() = CopyFingerprintEntity(
    serverId = server_id,
    copyUuid = copy_uuid,
    fileRole = file_role,
    algorithm = algorithm,
    hash = hash,
    size = size,
    computedAt = computed_at,
)
