package com.retro99.server.storyteller

import com.retro99.base.file.AudioFormat
import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import com.retro99.cloud.implementation.transfer.TUS_CHUNK_SIZE_BYTES
import com.retro99.cloud.implementation.transfer.TusLocalFileSource
import com.retro99.cloud.implementation.transfer.TusUploadClient
import com.retro99.cloud.implementation.transfer.TusUploadException
import com.retro99.cloud.implementation.transfer.TusUploadMetadata
import com.retro99.cloud.implementation.transfer.TusUploadProfile
import com.retro99.cloud.implementation.transfer.TusUploadVerificationException
import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.ServerBookDetailsEdit
import com.retro99.server.api.ServerNetworkClientProvider
import com.retro99.server.api.ServerTokenProvider
import com.retro99.server.api.StorytellerBookUploader
import com.retro99.server.api.StorytellerUploadFailure
import com.retro99.server.api.StorytellerUploadFile
import kotlinx.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** [StorytellerBookUploader] on the shared [TusUploadClient] (6 MiB chunks) with Storyteller's policies. */
@Single(binds = [StorytellerBookUploader::class])
class StorytellerTusBookUploader(
    private val tus: TusUploadClient,
    @Provided private val files: TusLocalFileSource,
    @Provided private val networkClients: ServerNetworkClientProvider,
    @Provided private val tokens: ServerTokenProvider,
) : StorytellerBookUploader {

    override suspend fun upload(
        serverId: String,
        bookUuid: String,
        file: StorytellerUploadFile,
        resumeUrl: String?,
        onSession: suspend (uploadUrl: String) -> Unit,
        onProgress: suspend (uploadedBytes: Long) -> Unit,
    ): StorytellerUploadFailure? = failureOf {
        val size = files.size(file.path)
        if (size <= 0) return StorytellerUploadFailure.FileMissing
        val profile = profile(serverId) ?: return StorytellerUploadFailure.Offline
        val name = if (file.mediaType == AUDIOBOOK) file.name.withAudioExtension(files.read(file.path, 0, 12)) else file.name
        tus.upload(
            profile = profile,
            uploadEndpoint = UPLOAD_PATH,
            metadata = TusUploadMetadata(
                targetPath = "",
                bookUuid = bookUuid,
                fileName = name,
                mediaType = file.mediaType,
                sizeBytes = size,
                contentHash = "",
                totalFiles = file.totalAudioFiles,
            ),
            localPath = file.path,
            sizeBytes = size,
            resumeUrl = resumeUrl,
            resumeOffset = 0,
            onSession = { url, _ -> onSession(url) },
            onHashReset = {},
            onChunkHashed = {},
            onProgress = onProgress,
        )
    }

    override suspend fun sentEveryByte(file: StorytellerUploadFile, uploadedBytes: Long?): Boolean {
        val size = files.size(file.path)
        return uploadedBytes != null && size > 0 && size - uploadedBytes <= TUS_CHUNK_SIZE_BYTES
    }

    override suspend fun cancel(serverId: String, uploadUrl: String) {
        failureOf { profile(serverId)?.let { profile -> tus.cancel(profile, uploadUrl) } }
    }

    override suspend fun addPermission(serverId: String): DetailsEditPermission = try {
        networkClients.createForServerId(serverId)?.storytellerPermission("bookCreate") ?: DetailsEditPermission.Unknown
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        DetailsEditPermission.Unknown
    }

    override suspend fun saveDetails(
        serverId: String,
        bookUuid: String,
        title: String,
        authors: List<String>,
    ): StorytellerUploadFailure? {
        val client = networkClients.createForServerId(serverId) ?: return StorytellerUploadFailure.Offline
        val edit = ServerBookDetailsEdit(title = title, authors = authors.ifEmpty { null })
        return when (val error = client.saveStorytellerDetails(bookUuid, edit, cached = null).getError()) {
            null -> null
            is AppError.NetworkError -> StorytellerUploadFailure.Offline
            is AppError.AuthError -> StorytellerUploadFailure.NoPermission
            is AppError.ApiError -> if (error.code == 401 || error.code == 403) StorytellerUploadFailure.NoPermission else StorytellerUploadFailure.Failed
            else -> StorytellerUploadFailure.Failed
        }
    }

    private suspend fun profile(serverId: String): TusUploadProfile? {
        val client = networkClients.createForServerId(serverId) ?: return null
        val token = tokens.getToken(serverId)
        return TusUploadProfile(client.baseUrl, StorytellerTusMetadataEncoder(), StorytellerTusRequestHeaderPolicy { token })
    }

    private inline fun failureOf(block: () -> Unit): StorytellerUploadFailure? = try {
        block()
        null
    } catch (exception: CancellationException) {
        throw exception
    } catch (exception: TusUploadException) {
        if (exception.statusCode == 401 || exception.statusCode == 403) StorytellerUploadFailure.NoPermission else StorytellerUploadFailure.Failed
    } catch (_: TusUploadVerificationException) {
        StorytellerUploadFailure.FileMissing
    } catch (_: IOException) {
        StorytellerUploadFailure.Offline
    } catch (_: Exception) {
        StorytellerUploadFailure.Failed
    }

    private companion object {
        const val UPLOAD_PATH = "/api/v2/books/upload"
        const val AUDIOBOOK = "audiobook"
    }
}

/**
 * The name with the extension the first bytes show: Audiobookshelf's file paths carry none, and
 * Storyteller tells audio by the name. Unknown bytes keep the name's own extension.
 */
internal fun String.withAudioExtension(head: ByteArray): String =
    AudioFormat.detect(head)?.let { format -> substringBeforeLast('.') + ".${format.extension}" } ?: this
