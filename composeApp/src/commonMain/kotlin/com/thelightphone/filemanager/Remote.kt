package com.thelightphone.filemanager

import coil3.PlatformContext
import coil3.request.ImageRequest
import com.thelightphone.toolmanager.BulkDeleteRequest
import com.thelightphone.toolmanager.BulkDeleteResponse
import com.thelightphone.toolmanager.DataViewSpec
import com.thelightphone.toolmanager.DirectoryMeta
import com.thelightphone.toolmanager.DownloadRequest
import com.thelightphone.toolmanager.DownloadTokenResponse
import com.thelightphone.toolmanager.Entry
import com.thelightphone.toolmanager.JobState
import com.thelightphone.toolmanager.JobStartRequest
import com.thelightphone.toolmanager.JobStartResponse
import com.thelightphone.toolmanager.JobStatusResponse
import com.thelightphone.toolmanager.PaginatedResponse
import com.thelightphone.toolmanager.PaginationInfo
import com.thelightphone.toolmanager.SelectAllDownloadRequest
import com.thelightphone.toolmanager.SortBy
import com.thelightphone.toolmanager.SortOrder
import com.thelightphone.toolmanager.SignatureQueryParam
import com.thelightphone.toolmanager.TimestampQueryParam
import com.thelightphone.toolmanager.getBaseUrl
import com.thelightphone.toolmanager.platformUploadOctetStream
import com.thelightphone.toolmanager.signRequest
import com.thelightphone.toolmanager.triggerDownload
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.timeout
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlin.time.Clock

// Like runCatching, but re-throws CancellationException instead of wrapping it into a
// Result.failure. runCatching's plain `catch (Throwable)` treats a coroutine being cancelled (e.g.
// because the screen that called this left composition) the same as a real failure, which not
// only breaks structured concurrency's cancellation propagation but means callers that surface
// Result.failure as a user-facing alert (RootScreen, DownloadScreen, etc.) show a spurious "Failed
// to load" every time a request gets interrupted by ordinary navigation - not just genuine errors.
private suspend fun <T> resultCatching(block: suspend () -> T): Result<T> {
    return try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
}

// server's file list no longer matches the confirmed select-all count
class SelectionChangedException : Exception("Folder contents changed - review the selection and try again")

// Abstraction for fetching data from the server
interface Remote {
    suspend fun ping(): Result<Boolean>
    suspend fun treeAt(path: String): Result<List<DataViewSpec>>
    // server may want to show some kind of default UI for unmapped paths
    suspend fun fallbackView(path: String): Result<DataViewSpec>
    suspend fun filesAt(
        path: String,
        page: Int,
        size: Int,
        sortBy: SortBy,
        sortOrder: SortOrder
    ): Result<PaginatedResponse<Entry>>
    suspend fun metaAt(path: String): Result<DirectoryMeta>
    suspend fun requestDownloadToken(paths: List<String>): Result<DownloadTokenResponse>
    // select-all: every file in directory except excludedPaths
    suspend fun requestSelectAllDownloadToken(
        directory: String, excludedPaths:
        List<String>,
        expectedCount: Int
    ): Result<DownloadTokenResponse>
    suspend fun startJob(path: String, params: Map<String, String> = emptyMap()): Result<JobStartResponse>
    suspend fun jobStatus(path: String, jobId: String): Result<JobStatusResponse>
    suspend fun notifyUpload(path: String): Result<Unit>
    suspend fun deleteFile(path: String): Result<Boolean>
    suspend fun deleteAllExcept(directory: String, excludedPaths: List<String>, expectedCount: Int): Result<BulkDeleteResponse>
    suspend fun uploadBytes(url: String, bytes: ByteArray, timeoutMillis: Long): HttpStatusCode
    suspend fun uploadOctetStream(path: String, fileName: String, bytes: ByteArray, timeoutMillis: Long): HttpStatusCode
    suspend fun downloadFile(token: String)
    fun thumbnailFetcherForEntry(entry: Entry, context: PlatformContext): ImageRequest
}

private const val PingTimeoutMillis = 4000L

class HttpRemote(private val client: HttpClient, private val apiKey: String?) : Remote {
    override suspend fun ping(): Result<Boolean> = resultCatching {
        client.get("${getBaseUrl()}/api/validate") {
            timeout { requestTimeoutMillis = PingTimeoutMillis }
        }.status.isSuccess()
    }

    override suspend fun treeAt(path: String): Result<List<DataViewSpec>> {
        return resultCatching { client.get("${getBaseUrl()}/api/tree/${path.encodePathSegments()}").body<List<DataViewSpec>>() }
    }

    override suspend fun fallbackView(path: String): Result<DataViewSpec> = resultCatching {
        val response = client.get("${getBaseUrl()}/api/fallback/${path.encodePathSegments()}")
        check(response.status.isSuccess()) { "No fallback: ${response.status}" }
        response.body<DataViewSpec>()
    }

    override suspend fun filesAt(
        path: String,
        page: Int,
        size: Int,
        sortBy: SortBy,
        sortOrder: SortOrder
    ): Result<PaginatedResponse<Entry>> = resultCatching {
        client.get("${getBaseUrl()}/api/files/${path.encodePathSegments()}") {
            parameter("page", page)
            parameter("size", size)
            parameter("sortBy", sortBy)
            parameter("sortOrder", sortOrder)
        }.body()
    }

    override suspend fun metaAt(path: String): Result<DirectoryMeta> = resultCatching {
        client.get("${getBaseUrl()}/api/meta/${path.encodePathSegments()}").body()
    }

    override suspend fun requestDownloadToken(paths: List<String>): Result<DownloadTokenResponse> = resultCatching {
        val response = client.post("${getBaseUrl()}/api/download") {
            contentType(ContentType.Application.Json)
            setBody(DownloadRequest(paths = paths))
        }
        check(response.status.isSuccess()) { "Download request failed: ${response.status}" }
        response.body<DownloadTokenResponse>()
    }

    override suspend fun requestSelectAllDownloadToken(
        directory: String,
        excludedPaths: List<String>,
        expectedCount: Int
    ): Result<DownloadTokenResponse> = resultCatching {
        val response = client.post("${getBaseUrl()}/api/download-select-all") {
            contentType(ContentType.Application.Json)
            setBody(SelectAllDownloadRequest(directory, excludedPaths, expectedCount))
        }
        checkSelectAllStatus(response.status, "Download request failed")
        response.body<DownloadTokenResponse>()
    }

    override suspend fun startJob(path: String, params: Map<String, String>): Result<JobStartResponse> = resultCatching {
        val response = client.post("${getBaseUrl()}/api/job/${path.encodePathSegments()}") {
            contentType(ContentType.Application.Json)
            setBody(JobStartRequest(params))
        }
        check(response.status.isSuccess()) { "Job start failed: ${response.status}" }
        response.body<JobStartResponse>()
    }

    override suspend fun jobStatus(path: String, jobId: String): Result<JobStatusResponse> = resultCatching {
        val response = client.get("${getBaseUrl()}/api/job/${path.encodePathSegments()}") {
            parameter("jobId", jobId)
        }
        check(response.status.isSuccess()) { "Job status check failed: ${response.status}" }
        response.body<JobStatusResponse>()
    }

    override suspend fun notifyUpload(path: String): Result<Unit> = resultCatching {
        client.post("${getBaseUrl()}/api/notify/${path.encodePathSegments()}")
    }

    override suspend fun deleteFile(path: String): Result<Boolean> = resultCatching {
        client.delete("${getBaseUrl()}/api/files/${path.encodePathSegments()}").status.isSuccess()
    }

    override suspend fun deleteAllExcept(
        directory: String,
        excludedPaths: List<String>,
        expectedCount: Int
    ): Result<BulkDeleteResponse> = resultCatching {
        val response = client.post("${getBaseUrl()}/api/files/delete-bulk") {
            contentType(ContentType.Application.Json)
            setBody(BulkDeleteRequest(directory = directory, excludedPaths = excludedPaths, expectedCount = expectedCount))
        }
        checkSelectAllStatus(response.status, "Bulk delete failed")
        response.body<BulkDeleteResponse>()
    }

    private fun checkSelectAllStatus(status: HttpStatusCode, prefix: String) {
        if (status == HttpStatusCode.Conflict) throw SelectionChangedException()
        check(status.isSuccess()) { "$prefix: $status" }
    }

    override suspend fun uploadBytes(url: String, bytes: ByteArray, timeoutMillis: Long): HttpStatusCode {
        val response = client.post(url) {
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
            timeout { requestTimeoutMillis = timeoutMillis }
        }
        return response.status
    }

    override suspend fun downloadFile(token: String) {
        val path = "/api/download-zip/$token"
        val query = apiKey?.let { key ->
            val timestampMillis = Clock.System.now().toEpochMilliseconds()
            val signature = signRequest(key, "GET", path, timestampMillis)
            "?$SignatureQueryParam=$signature&$TimestampQueryParam=$timestampMillis"
        }.orEmpty()
        triggerDownload("${getBaseUrl()}$path$query")
    }

    override suspend fun uploadOctetStream(
        path: String,
        fileName: String,
        bytes: ByteArray,
        timeoutMillis: Long
    ): HttpStatusCode = platformUploadOctetStream(
        this,
        // Dot segments are dropped since the URL parser would otherwise resolve them.
        "${getBaseUrl()}/api/upload/${path.encodePathSegments()}/" + fileName.split('/')
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .joinToString("/") { it.encodeURLPathPart() },
        bytes,
        timeoutMillis
    )

    override fun thumbnailFetcherForEntry(entry: Entry, context: PlatformContext): ImageRequest =
        ImageRequest.Builder(context)
            .data("${getBaseUrl()}/api/thumbnail/${entry.path.encodePathSegments()}?type=${entry.type}")
            .build()
}

// No-op Remote for @Preview composables, which have no server to talk to.
object PreviewRemote : Remote {
    override suspend fun ping(): Result<Boolean> = Result.success(true)

    override suspend fun treeAt(path: String): Result<List<DataViewSpec>> = Result.success(emptyList())

    override suspend fun fallbackView(path: String): Result<DataViewSpec> =
        Result.failure(NoSuchElementException())

    override suspend fun filesAt(
        path: String,
        page: Int,
        size: Int,
        sortBy: SortBy,
        sortOrder: SortOrder
    ): Result<PaginatedResponse<Entry>> = Result.success(
        PaginatedResponse(
            data = emptyList(),
            pagination = PaginationInfo(
                currentPage = page,
                totalPages = 1,
                pageSize = size,
                totalItems = 0,
                hasNext = false,
                hasPrevious = false
            )
        )
    )

    override suspend fun metaAt(path: String): Result<DirectoryMeta> = Result.success(DirectoryMeta(readOnly = false))

    override suspend fun requestDownloadToken(paths: List<String>): Result<DownloadTokenResponse> =
        Result.success(DownloadTokenResponse(token = "preview-token", expiresAt = ""))

    override suspend fun requestSelectAllDownloadToken(
        directory: String,
        excludedPaths: List<String>,
        expectedCount: Int
    ): Result<DownloadTokenResponse> =
        Result.success(DownloadTokenResponse(token = "preview-token", expiresAt = ""))

    override suspend fun startJob(path: String, params: Map<String, String>): Result<JobStartResponse> =
        Result.success(JobStartResponse(jobId = "preview-job"))

    override suspend fun jobStatus(path: String, jobId: String): Result<JobStatusResponse> =
        Result.success(JobStatusResponse(jobId = jobId, status = JobState.SUCCEEDED))

    override suspend fun notifyUpload(path: String): Result<Unit> = Result.success(Unit)

    override suspend fun deleteFile(path: String): Result<Boolean> = Result.success(true)

    override suspend fun deleteAllExcept(directory: String, excludedPaths: List<String>, expectedCount: Int): Result<BulkDeleteResponse> =
        Result.success(BulkDeleteResponse(deletedCount = 0))

    override suspend fun uploadBytes(url: String, bytes: ByteArray, timeoutMillis: Long): HttpStatusCode =
        HttpStatusCode.OK

    override suspend fun uploadOctetStream(
        path: String,
        fileName: String,
        bytes: ByteArray,
        timeoutMillis: Long
    ): HttpStatusCode = HttpStatusCode.OK

    override suspend fun downloadFile(token: String) {}

    override fun thumbnailFetcherForEntry(entry: Entry, context: PlatformContext): ImageRequest =
        ImageRequest.Builder(context).build()
}

// Server paths are raw, possibly with spaces!
internal fun String.encodePathSegments(): String = split('/').joinToString("/") { it.encodeURLPathPart() }
