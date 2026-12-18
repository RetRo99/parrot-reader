package com.retro99.server.dropbox

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.mapError
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.server.ServerType
import com.retro99.network.implementation.ServerNetworkClientBuilder
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerNetworkClient
import com.retro99.server.api.ServerNetworkClientFactory
import com.retro99.server.api.SourceDefinition
import io.ktor.http.HeadersBuilder
import io.ktor.http.HttpMethod
import io.ktor.http.content.PartData
import io.ktor.util.reflect.TypeInfo
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Factory
import retro99.network.api.QueryParamsScope

/** The bearer token of a Dropbox server; null when it cannot be had (the server then needs a reconnect). */
fun interface DropboxAccessTokens {
    suspend fun accessToken(serverId: String): String?
}

/** Network clients for downloads from content.dropboxapi.com; they can read and download, never write. */
@Factory
class DropboxNetworkClientFactory(
    @Provided private val builder: ServerNetworkClientBuilder,
    @Provided private val tokens: DropboxAccessTokens,
    @Provided private val inspector: DropboxFileInspector,
) : ServerNetworkClientFactory {
    override val serverType: ServerType = ServerType.Dropbox

    override fun create(serverConfig: ServerConfig): ServerNetworkClient {
        require(serverConfig.type == ServerType.Dropbox) { "This factory only creates clients for Dropbox servers" }
        val client = builder.build(serverConfig.id, SourceDefinition.DROPBOX_URL) { tokens.accessToken(serverConfig.id) }
        return ReadOnlyDropboxClient(client, inspector)
    }
}

/**
 * Refuses every write and every JSON route (Parrot only reads files from Dropbox) and keeps download
 * errors free of what the engine or the server said, which can hold a file name or id.
 */
internal class ReadOnlyDropboxClient(
    private val inner: ServerNetworkClient,
    private val inspector: DropboxFileInspector,
) : ServerNetworkClient by inner {
    /** A file that is protected or damaged fails the download, before the downloader keeps it. */
    private suspend fun AppResult<String>.inspected(destinationPath: String): AppResult<String> {
        if (isErr) return this
        val problem = inspector.problem(destinationPath) ?: return this
        return Err(AppError.UnknownError(problem))
    }

    private fun <T> refused(): AppResult<T> = Err(AppError.UnknownError(UnsupportedOperationException("Dropbox is read-only")))

    private fun <T> AppResult<T>.plain(): AppResult<T> = mapError { error ->
        when (error) {
            is AppError.ApiError -> AppError.ApiError(error.code)
            is AppError.NetworkError ->
                AppError.NetworkError(DropboxException.Network(), error.isConnectivity, error.isTimeout)
            else -> AppError.NetworkError(DropboxException.Network())
        }
    }

    override suspend fun <T> getWithTypeInfo(
        path: String, typeInfo: TypeInfo, queryBuilder: QueryParamsScope.() -> Unit, headers: HeadersBuilder.() -> Unit,
    ): AppResult<T> = refused()

    override suspend fun <T> postWithTypeInfo(
        path: String, typeInfo: TypeInfo, body: Any?, queryBuilder: QueryParamsScope.() -> Unit, headers: HeadersBuilder.() -> Unit,
    ): AppResult<T> = refused()

    override suspend fun <T> patchWithTypeInfo(
        path: String, typeInfo: TypeInfo, body: Any?, queryBuilder: QueryParamsScope.() -> Unit, headers: HeadersBuilder.() -> Unit,
    ): AppResult<T> = refused()

    override suspend fun <T> deleteWithTypeInfo(
        path: String, typeInfo: TypeInfo, body: Any?, queryBuilder: QueryParamsScope.() -> Unit, headers: HeadersBuilder.() -> Unit,
    ): AppResult<T> = refused()

    override suspend fun <T> postFormWithTypeInfo(
        path: String, typeInfo: TypeInfo, formData: Map<String, String>, queryBuilder: QueryParamsScope.() -> Unit, headers: HeadersBuilder.() -> Unit,
    ): AppResult<T> = refused()

    override suspend fun <T> multipartWithTypeInfo(
        method: HttpMethod, path: String, typeInfo: TypeInfo, parts: List<PartData>,
    ): AppResult<T> = refused()

    override suspend fun downloadFile(
        path: String, queryBuilder: QueryParamsScope.() -> Unit, headers: HeadersBuilder.() -> Unit,
    ) = inner.downloadFile(path, queryBuilder, headers).plain()

    override suspend fun downloadFileToPath(
        path: String, destinationPath: String, queryBuilder: QueryParamsScope.() -> Unit, headers: HeadersBuilder.() -> Unit, tap: retro99.network.api.DownloadTap?,
    ) = inner.downloadFileToPath(path, destinationPath, queryBuilder, headers, tap).plain().inspected(destinationPath)

    override suspend fun downloadFileToPathWithProgress(
        path: String, destinationPath: String, onProgress: suspend (Long, Long?) -> Unit,
        queryBuilder: QueryParamsScope.() -> Unit, headers: HeadersBuilder.() -> Unit, tap: retro99.network.api.DownloadTap?,
    ) = inner.downloadFileToPathWithProgress(path, destinationPath, onProgress, queryBuilder, headers, tap).plain().inspected(destinationPath)
}
