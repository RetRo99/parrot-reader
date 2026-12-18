package com.retro99.server.parrotcloud

import com.retro99.database.api.cloudfiles.CloudContentNoticeEntity
import com.retro99.database.api.cloudfiles.CloudFilesDatabase
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single
class ParrotCloudContentNoticeChangeApplier(
    @Provided private val cloudFilesDatabase: CloudFilesDatabase,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun apply(payload: JsonElement, operation: String, revision: Long? = null) {
        val notice = json.decodeFromJsonElement<ParrotCloudContentNoticePayload>(payload)
        if (operation == "delete") {
            cloudFilesDatabase.deleteContentNotice(notice.id)
        } else {
            cloudFilesDatabase.upsertContentNotice(
                CloudContentNoticeEntity(
                    id = notice.id,
                    libraryBookId = notice.cloudBookId,
                    outcome = notice.outcome,
                    createdAt = notice.createdAt,
                    revision = revision ?: notice.revision ?: 0L,
                ),
            )
        }
    }
}

@Serializable
private data class ParrotCloudContentNoticePayload(
    val id: String,
    @SerialName("cloud_book_id") val cloudBookId: String,
    val outcome: String = "removed",
    @SerialName("created_at") val createdAt: String = "",
    val revision: Long? = null,
)
