package com.retro99.server.parrotcloud

import com.retro99.books.domain.CloudBookFileRecord
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class ParrotCloudBookFileRpcResponse(
    val status: String,
    val reason: String? = null,
    @SerialName("upload_id")
    val uploadId: String? = null,
    @SerialName("cloud_book_file_id")
    val cloudBookFileId: String? = null,
    @SerialName("storage_path")
    val storagePath: String? = null,
    @SerialName("upload_url")
    val uploadUrl: String? = null,
    @SerialName("size_bytes")
    val sizeBytes: Long? = null,
    @SerialName("content_hash")
    val contentHash: String? = null,
    @SerialName("content_hash_algorithm")
    val contentHashAlgorithm: String? = null,
    val revision: Long? = null,
    @SerialName("used_bytes")
    val usedBytes: Long? = null,
    @SerialName("quota_bytes")
    val quotaBytes: Long? = null,
    @SerialName("retry_after_ms")
    val retryAfterMillis: Long? = null,
    @SerialName("media_type")
    val mediaType: String? = null,
    @SerialName("relative_path")
    val relativePath: String? = null,
    @SerialName("file_name")
    val fileName: String? = null,
    val existing: ParrotCloudExistingFile? = null,
)

@Serializable
internal data class ParrotCloudExistingFile(
    @SerialName("cloud_book_file_id")
    val cloudBookFileId: String,
    val status: String,
    @SerialName("media_type")
    val mediaType: String,
    @SerialName("relative_path")
    val relativePath: String = "",
    @SerialName("file_name")
    val fileName: String? = null,
    @SerialName("size_bytes")
    val sizeBytes: Long,
    @SerialName("content_hash")
    val contentHash: String,
    @SerialName("content_hash_algorithm")
    val contentHashAlgorithm: String,
    val revision: Long = 0,
)

@Serializable
internal data class ParrotCloudBookFileRow(
    val id: String,
    @SerialName("media_type")
    val mediaType: String,
    @SerialName("relative_path")
    val relativePath: String,
    @SerialName("file_name")
    val fileName: String,
    val status: String,
    @SerialName("size_bytes")
    val sizeBytes: Long,
    @SerialName("content_hash")
    val contentHash: String,
    @SerialName("content_hash_algorithm")
    val contentHashAlgorithm: String,
    val revision: Long,
)

internal fun ParrotCloudBookFileRow.toRecord() = CloudBookFileRecord(
    cloudBookFileId = id,
    mediaType = mediaType,
    relativePath = relativePath,
    fileName = fileName,
    status = status,
    sizeBytes = sizeBytes,
    contentHash = contentHash,
    contentHashAlgorithm = contentHashAlgorithm,
    remoteRevision = revision,
)
