package com.thelightphone.toolmanager

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Size
import com.thelightphone.toolmanager.datatree.CachingDataTree
import com.thelightphone.toolmanager.datatree.JobStart
import com.thelightphone.toolmanager.datatree.JobStatus
import com.thelightphone.toolmanager.datatree.WriteCheck
import com.thelightphone.toolmanager.datatree.WriteTarget
import com.thelightphone.toolmanager.datatree.entryTypeForName
import java.io.InputStream
import java.net.URLEncoder
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

// Routes requests to a third-party tool's LightFileProvider. Instantiated by
// DiscoveredToolsBranchProvider, one per leaf declared in that tool's ClientToolManifest.
class ContentResolverDataTree(
    private val contentResolver: ContentResolver,
    private val authority: String,
    // Subpath, relative to the provider's own root
    private val basePath: Path = Paths.get("."),
    readOnly: Boolean = false,
    showHiddenFiles: Boolean = false,
    cacheTtl: Duration = 30.seconds,
    private val thumbnailSizePx: Int = 512,
    timeNow: () -> Instant = { Clock.System.now() }
) : CachingDataTree(readOnly, showHiddenFiles, cacheTtl, timeNow) {

    // Path relative to the whole provider's root (not just this DataTree's own basePath) - the
    // same convention query()/openFile()/etc all address the provider by, and what a tool's own
    // LightFileProviderJobs implementation should expect in the job calls below too.
    private fun resolvedPathString(path: Path): String {
        val pathStr = basePath.resolve(path).normalize().toString()
        return if (pathStr == ".") "" else pathStr
    }

    private fun pathToUri(path: Path): Uri {
        return Uri.Builder()
            .scheme("content")
            .authority(authority)
            .path(resolvedPathString(path))
            .build()
    }

    override fun listEntries(path: Path): Result<List<Entry>> = runCatching {
        val uri = pathToUri(path)
        val dirPathStr = path.normalize().toString().let { if (it == ".") "" else it }

        val entries = mutableListOf<Entry>()
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameCol = cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)
            val sizeCol = cursor.getColumnIndexOrThrow(OpenableColumns.SIZE)
            val isDirCol = cursor.getColumnIndexOrThrow(COLUMN_IS_DIRECTORY)
            val lastModCol = cursor.getColumnIndexOrThrow(COLUMN_LAST_MODIFIED)
            val metaCol = cursor.getColumnIndex(COLUMN_META)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameCol) ?: continue
                val isDirectory = cursor.getInt(isDirCol) == 1
                val size = if (isDirectory || cursor.isNull(sizeCol)) 0L else cursor.getLong(sizeCol)
                val lastModified = if (cursor.isNull(lastModCol)) 0L else cursor.getLong(lastModCol)
                val entryPath = if (dirPathStr.isEmpty()) name else "$dirPathStr/$name"
                val type = if (isDirectory) EntryType.Directory else entryTypeForName(name)
                val meta = if (metaCol >= 0 && !cursor.isNull(metaCol)) {
                    runCatching { decodeStringMap(cursor.getString(metaCol)) }.getOrNull()
                } else {
                    null
                }

                entries.add(
                    Entry(
                        type = type,
                        title = name,
                        path = entryPath,
                        lastModified = lastModified,
                        size = size,
                        meta = meta
                    )
                )
            }
        } ?: throw NoSuchElementException("Path not found: $path")

        entries
    }

    override fun openRead(filePath: Path): Result<InputStream> = runCatching {
        val uri = pathToUri(filePath)
        contentResolver.openInputStream(uri)
            ?: throw NoSuchElementException("Could not open: $filePath")
    }

    override fun openWrite(filePath: Path): Result<WriteTarget> = runCatching {
        val uri = pathToUri(filePath)
        val stream = contentResolver.openOutputStream(uri)
            ?: throw IllegalStateException("Could not open for writing: $filePath")
        WriteTarget(
            outputStream = stream,
            onRollback = { contentResolver.delete(uri, null, null) }
        )
    }

    override suspend fun getThumbnailBytes(filePath: Path, type: EntryType): Result<InputStream> {
        if (type != EntryType.Image && type != EntryType.Video) {
            return Result.failure(UnsupportedOperationException("Thumbnails not supported for $type"))
        }
        val thumbnail = runCatching {
            val uri = pathToUri(filePath)
            val extras = Bundle().apply {
                putSize(ContentResolver.EXTRA_SIZE, Size(thumbnailSizePx, thumbnailSizePx))
            }
            contentResolver.openTypedAssetFileDescriptor(uri, "image/*", extras, null)?.createInputStream()
                ?: throw NoSuchElementException("No thumbnail available: $filePath")
        }

        return if (thumbnail.isSuccess || type == EntryType.Video) thumbnail else getBytes(filePath)
    }

    override fun performCheckWrite(filePath: Path): WriteCheck {
        val uri = pathToUri(filePath)
        val cursor = runCatching {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE, COLUMN_IS_DIRECTORY),
                null, null, null
            )
        }.getOrElse {
            return WriteCheck.InvalidPath
        }

        // path doesn't exist
        if (cursor == null) {
            return if (nearestExistingAncestorIsDirectory(filePath)) WriteCheck.Safe else WriteCheck.InvalidPath
        }

        return cursor.use {
            if (!it.moveToFirst()) {
                // Cursor returned but empty — shouldn't happen with the updated provider,
                // but treat as non-existent. Parent must be valid since query succeeded.
                WriteCheck.Safe
            } else {
                val isDirCol = it.getColumnIndexOrThrow(COLUMN_IS_DIRECTORY)
                val isDirectory = it.getInt(isDirCol) == 1
                if (isDirectory) {
                    WriteCheck.DirectoryExists
                } else {
                    val name = it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                    val sizeCol = it.getColumnIndexOrThrow(OpenableColumns.SIZE)
                    val size = if (it.isNull(sizeCol)) 0L else it.getLong(sizeCol)
                    WriteCheck.FileExists(
                        Entry(
                            type = entryTypeForName(name),
                            title = name,
                            path = filePath.toString(),
                            lastModified = 0L,
                            size = size
                        )
                    )
                }
            }
        }
    }

    // Missing intermediate directories are fine (e.g. a folder upload) since LightFileProvider
    // creates them when a file is opened for writing, but the nearest ancestor that does exist
    // must be a directory.
    private fun nearestExistingAncestorIsDirectory(filePath: Path): Boolean {
        var ancestor: Path? = filePath.parent
        while (true) {
            val current = ancestor ?: Paths.get(".")
            val cursor = try {
                contentResolver.query(pathToUri(current), arrayOf(COLUMN_IS_DIRECTORY), null, null, null)
            } catch (_: Exception) {
                return false
            }
            if (cursor != null) {
                // An empty cursor shouldn't happen, but the path exists, so treat it as before
                return cursor.use { !it.moveToFirst() || it.getInt(0) == 1 }
            }
            if (ancestor == null) return false
            ancestor = ancestor.parent
        }
    }

    override fun performDelete(filePath: Path): Result<Int> = runCatching {
        val uri = pathToUri(filePath)
        contentResolver.delete(uri, null, null)
    }

    override fun performRename(filePath: Path, newName: String): Result<Boolean> = runCatching {
        val uri = pathToUri(filePath)
        val values = ContentValues().apply {
            put(OpenableColumns.DISPLAY_NAME, newName)
        }
        contentResolver.update(uri, values, null, null) > 0
    }

    // Bridges LeafDataTree's job support to a third-party tool's own LightFileProviderJobs (see
    // LightFileProvider.kt in the client module for the other side of this contract). The jobId is
    // minted here, not by the tool, since building the callback URL requires this server's own
    // signing key (mintCallbackState) - the tool only needs to remember whatever id it's handed.
    override suspend fun startJob(
        path: Path,
        params: Map<String, String>,
        selfOrigin: String,
        mintCallbackState: (jobId: String) -> String
    ): Result<JobStart> = runCatching {
        val jobId = UUID.randomUUID().toString()
        val state = mintCallbackState(jobId)
        val callbackUrl = "$selfOrigin$JobCallbackPath?state=${URLEncoder.encode(state, "UTF-8")}"
        val extras = Bundle().apply {
            putString(EXTRA_JOB_ID, jobId)
            putString(EXTRA_PARAMS, encodeStringMap(params))
            putString(EXTRA_CALLBACK_URL, callbackUrl)
        }
        val result = contentResolver.call(pathToUri(path), METHOD_START_JOB, resolvedPathString(path), extras)
        val encoded = result?.getString(RESULT_JOB_START)
            ?: throw UnsupportedOperationException("Jobs are not supported at this path")
        JobStart(jobId, JobStartResponse.decode(encoded).redirectUrl)
    }

    override suspend fun getJobStatus(path: Path, jobId: String): JobStatus {
        val extras = Bundle().apply { putString(EXTRA_JOB_ID, jobId) }
        val result = runCatching {
            contentResolver.call(pathToUri(path), METHOD_JOB_STATUS, resolvedPathString(path), extras)
        }.getOrNull() ?: return JobStatus.NotFound
        val encoded = result.getString(RESULT_JOB_STATUS) ?: return JobStatus.NotFound
        val response = runCatching { JobStatusResponse.decode(encoded) }.getOrNull() ?: return JobStatus.NotFound
        return when (response.status) {
            JobState.PENDING -> JobStatus.Pending
            JobState.RUNNING -> JobStatus.Running
            JobState.SUCCEEDED -> JobStatus.Succeeded(
                resultPath = response.resultPath?.let { Paths.get(it) },
                message = response.message
            )

            JobState.FAILED -> JobStatus.Failed(response.message ?: "Job failed")
        }
    }

    override suspend fun completeJob(path: Path, jobId: String, data: Map<String, String>): Result<Unit> = runCatching {
        val extras = Bundle().apply {
            putString(EXTRA_JOB_ID, jobId)
            putString(EXTRA_DATA, encodeStringMap(data))
        }
        val result = contentResolver.call(pathToUri(path), METHOD_COMPLETE_JOB, resolvedPathString(path), extras)
            ?: throw UnsupportedOperationException("Jobs are not supported at this path")
        val accepted = result.getBoolean(RESULT_COMPLETE_JOB_SUCCESS, false)
        if (!accepted) throw IllegalStateException("Job callback was not accepted: $jobId")
    }
}
