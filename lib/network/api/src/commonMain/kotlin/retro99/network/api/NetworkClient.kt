package retro99.network.api

import com.github.michaelbull.result.Err
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import io.ktor.http.HeadersBuilder
import io.ktor.http.HttpMethod
import io.ktor.http.content.PartData
import io.ktor.util.reflect.TypeInfo
import io.ktor.util.reflect.typeInfo

interface NetworkClient {
    suspend fun <T> getWithTypeInfo(
        path: String,
        typeInfo: TypeInfo,
        queryBuilder: QueryParamsScope.() -> Unit = {},
        headers: HeadersBuilder.() -> Unit = {}
    ): AppResult<T>

    suspend fun <T> postWithTypeInfo(
        path: String,
        typeInfo: TypeInfo,
        body: Any? = null,
        queryBuilder: QueryParamsScope.() -> Unit = {},
        headers: HeadersBuilder.() -> Unit = {}
    ): AppResult<T>

    suspend fun <T> patchWithTypeInfo(
        path: String,
        typeInfo: TypeInfo,
        body: Any? = null,
        queryBuilder: QueryParamsScope.() -> Unit = {},
        headers: HeadersBuilder.() -> Unit = {}
    ): AppResult<T>

    suspend fun <T> deleteWithTypeInfo(
        path: String,
        typeInfo: TypeInfo,
        body: Any? = null,
        queryBuilder: QueryParamsScope.() -> Unit = {},
        headers: HeadersBuilder.() -> Unit = {}
    ): AppResult<T>

    suspend fun <T> postFormWithTypeInfo(
        path: String,
        typeInfo: TypeInfo,
        formData: Map<String, String>,
        queryBuilder: QueryParamsScope.() -> Unit = {},
        headers: HeadersBuilder.() -> Unit = {}
    ): AppResult<T>

    suspend fun downloadFile(
        path: String,
        queryBuilder: QueryParamsScope.() -> Unit = {},
        headers: HeadersBuilder.() -> Unit = {},
    ): AppResult<ByteArray>

    /**
     * Downloads a file and streams it directly to the specified destination path.
     * This is memory-efficient for large files as it doesn't load the entire file into memory.
     *
     * @param path The API path to download from
     * @param destinationPath The local file path to write the downloaded content to
     * @param queryBuilder Optional query parameters
     * @param headers Optional headers
     * @param tap Sees every byte as it is written (see [DownloadTap]), e.g. to hash the file without reading it again
     * @return AppResult with the destination path on success, or an error
     */
    suspend fun downloadFileToPath(
        path: String,
        destinationPath: String,
        queryBuilder: QueryParamsScope.() -> Unit = {},
        headers: HeadersBuilder.() -> Unit = {},
        tap: DownloadTap? = null,
    ): AppResult<String>

    /**
     * Downloads a file and streams it directly to the specified destination path,
     * reporting progress during the download.
     *
     * @param path The API path to download from
     * @param destinationPath The local file path to write the downloaded content to
     * @param onProgress Suspend callback invoked with bytes downloaded and total bytes (null if unknown)
     * @param queryBuilder Optional query parameters
     * @param headers Optional headers
     * @return AppResult with the destination path on success, or an error
     */
    suspend fun downloadFileToPathWithProgress(
        path: String,
        destinationPath: String,
        onProgress: suspend (bytesDownloaded: Long, totalBytes: Long?) -> Unit,
        queryBuilder: QueryParamsScope.() -> Unit = {},
        headers: HeadersBuilder.() -> Unit = {},
        tap: DownloadTap? = null,
    ): AppResult<String>

    /**
     * The URL and headers (auth included) this client would send for a GET of [path], for a
     * platform downloader that cannot go through this client, such as the iPhone's background
     * download session. Null when the client cannot say.
     */
    suspend fun downloadRequest(
        path: String,
        queryBuilder: QueryParamsScope.() -> Unit = {},
    ): DownloadRequest? = null

    /** A multipart/form-data request: [method] is PUT, POST or PATCH, [parts] from Ktor's `formData { }`. */
    suspend fun <T> multipartWithTypeInfo(
        method: HttpMethod,
        path: String,
        typeInfo: TypeInfo,
        parts: List<PartData>,
    ): AppResult<T> = Err(AppError.UnknownError(UnsupportedOperationException("Multipart requests are not supported")))

    fun close()
}

/** A GET request spelled out for a platform downloader: see [NetworkClient.downloadRequest]. */
data class DownloadRequest(val url: String, val headers: Map<String, String>)

// Extension functions for reified type support - uses TypeInfo to preserve generic type information
suspend inline fun <reified T> NetworkClient.get(
    path: String,
    noinline queryBuilder: QueryParamsScope.() -> Unit = {},
    noinline headers: HeadersBuilder.() -> Unit = {}
): AppResult<T> = getWithTypeInfo(path, typeInfo<T>(), queryBuilder, headers)

suspend inline fun <reified T> NetworkClient.post(
    path: String,
    body: Any? = null,
    noinline queryBuilder: QueryParamsScope.() -> Unit = {},
    noinline headers: HeadersBuilder.() -> Unit = {}
): AppResult<T> = postWithTypeInfo(path, typeInfo<T>(), body, queryBuilder, headers)

suspend inline fun <reified T> NetworkClient.patch(
    path: String,
    body: Any? = null,
    noinline queryBuilder: QueryParamsScope.() -> Unit = {},
    noinline headers: HeadersBuilder.() -> Unit = {}
): AppResult<T> = patchWithTypeInfo(path, typeInfo<T>(), body, queryBuilder, headers)

suspend inline fun <reified T> NetworkClient.delete(
    path: String,
    body: Any? = null,
    noinline queryBuilder: QueryParamsScope.() -> Unit = {},
    noinline headers: HeadersBuilder.() -> Unit = {}
): AppResult<T> = deleteWithTypeInfo(path, typeInfo<T>(), body, queryBuilder, headers)

suspend inline fun <reified T> NetworkClient.multipart(
    method: HttpMethod,
    path: String,
    parts: List<PartData>,
): AppResult<T> = multipartWithTypeInfo(method, path, typeInfo<T>(), parts)

suspend inline fun <reified T> NetworkClient.postForm(
    path: String,
    formData: Map<String, String>,
    noinline queryBuilder: QueryParamsScope.() -> Unit = {},
    noinline headers: HeadersBuilder.() -> Unit = {}
): AppResult<T> = postFormWithTypeInfo(path, typeInfo<T>(), formData, queryBuilder, headers)