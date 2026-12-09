package com.thelightphone.toolmanager.datatree

import com.thelightphone.toolmanager.BranchView
import com.thelightphone.toolmanager.DataView
import com.thelightphone.toolmanager.DataViewSpec
import com.thelightphone.toolmanager.DirectoryMeta
import com.thelightphone.toolmanager.Entry
import com.thelightphone.toolmanager.EntryType
import com.thelightphone.toolmanager.LeafView
import com.thelightphone.toolmanager.PageRequest
import com.thelightphone.toolmanager.PaginatedResponse
import com.thelightphone.toolmanager.RootViewSpec
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.name
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class RootDataTree(
    private val childrenCacheTtl: Duration = 5.minutes,
    private val timeNow: () -> Instant = { Clock.System.now() },
    // used when browser is directed to a path that is not defined, allows server to provide dynamic UI
    private val deepLinkFallback: (suspend (path: String) -> DataViewSpec?)? = null,
    val getRootView: suspend () -> BranchView,
) : LeafDataTree {
    private val refreshMutex = Mutex()

    @Volatile
    private var cachedRootView: BranchView =
        BranchView(
            RootViewSpec("root", ""),
            StaticBranchProvider(emptyList())
        )

    private data class CachedChildren(val children: List<DataView<*>>, val cachedAt: Instant)

    private val CachedChildren.isExpired: Boolean get() = timeNow() - cachedAt > childrenCacheTtl

    // Keyed by the joined path of the branch node whose children these are.
    private val childrenCache = ConcurrentHashMap<String, CachedChildren>()

    // Leaf providers `walk` has actually reached, so invalidateCache() can reach them without
    // forcing resolution of branches nobody has navigated into yet.
    private val resolvedLeafProviders: MutableSet<LeafDataTree> = ConcurrentHashMap.newKeySet()

    suspend fun refreshProviders() {
        refreshMutex.withLock {
            cachedRootView = getRootView()
            childrenCache.clear()
            resolvedLeafProviders.clear()
        }
    }

    private suspend fun awaitRefresh() {
        // If refresh is running, this will suspend until it completes.
        // If not, acquires and immediately releases.
        refreshMutex.withLock {}
    }

    private suspend fun childrenOf(provider: BranchDataTree, keyPath: String): List<DataView<*>> {
        val cached = childrenCache[keyPath]?.takeUnless { it.isExpired }
        if (cached != null) return cached.children
        val fresh = provider.getChildren()
        childrenCache[keyPath] = CachedChildren(fresh, timeNow())
        return fresh
    }

    // Consumes path segments through branch nodes, calling getChildren() (TTL-cached) at each
    // level, stopping at the first leaf or when segments run out. Returns the node reached plus
    // whatever path segments remain unconsumed (the subPath for file ops). Unless showHidden is
    // true, a segment matching an isHidden node is treated the same as a segment that matches
    // nothing.
    private suspend fun walk(path: Path, showHidden: Boolean = true): Result<Triple<DataView<*>, Path, Path>> {
        awaitRefresh()
        val normalized = path.normalize()
        // Path.of(".").normalize() collapses to empty path
        val segments = if (normalized.toString().isEmpty()) {
            emptyList()
        } else {
            (0 until normalized.nameCount).map { normalized.getName(it).name }
        }

        var node: DataView<*> = cachedRootView
        var i = 0
        while (i < segments.size) {
            val branchNode = node as? BranchView ?: break
            val keyPath = segments.subList(0, i).joinToString("/")
            val next = childrenOf(branchNode.provider, keyPath)
                .filter { showHidden || !it.isHidden }
                .firstOrNull { it.spec.path == segments[i] }
                ?: return Result.failure(NoSuchElementException("invalid path: ${segments[i]}"))
            node = next
            i++
        }

        val leafProvider = (node as? LeafView)?.provider
        if (leafProvider != null) {
            resolvedLeafProviders.add(leafProvider)
        }
        val remaining =
            if (i < segments.size) Path.of(segments.drop(i).joinToString("/")) else Path.of(".")
        val consumed =
            if (i == 0) Path.of(".") else Path.of(segments.subList(0, i).joinToString("/"))
        return Result.success(Triple(node, remaining, consumed))
    }

    // The immediate children (one level) of whatever page the path resolves to. Fails if the
    // path doesn't fully resolve to a branch node (e.g. it's a leaf, or doesn't exist). showHidden
    // defaults to false since this is what drives the app's own tree navigation (GET /api/tree) —
    // any other caller that wants hidden branches included can pass showHidden = true explicitly.
    suspend fun getChildrenAt(path: Path, showHidden: Boolean = false): Result<List<DataViewSpec>> {
        return walk(path, showHidden).mapCatching { (node, remaining, _) ->
            val branchNode = node as? BranchView
            if (branchNode == null || remaining.toString() != ".") {
                throw NoSuchElementException("not a branch: $path")
            }
            val normalized = path.normalize()
            val prefix = if (normalized.toString().isEmpty()) {
                ""
            } else {
                (0 until normalized.nameCount).joinToString("/") { normalized.getName(it).name }
            }
            childrenOf(branchNode.provider, prefix)
                .filter { showHidden || !it.isHidden }
                .map { it.spec.withPathPrefix(prefix) }
        }
    }

    suspend fun getDeepLinkFallback(path: String): Result<DataViewSpec> = runCatching {
        deepLinkFallback?.invoke(path) ?: throw NoSuchElementException("no fallback for: $path")
    }

    private suspend fun <T> withProvider(
        path: Path,
        block: suspend (LeafDataTree, Path, Path) -> Result<T>
    ): Result<T> {
        return walk(path).fold(
            onSuccess = { (node, remaining, consumed) ->
                val leafNode = node as? LeafView
                if (leafNode == null) {
                    Result.failure(NoSuchElementException("no data provider for root view"))
                } else {
                    block(leafNode.provider, remaining, consumed)
                }
            },
            onFailure = { Result.failure(it) }
        )
    }

    override suspend fun invalidateCache() {
        childrenCache.clear()
        resolvedLeafProviders.forEach { it.invalidateCache() }
    }

    override suspend fun getDirectoryForPath(
        path: Path,
        pageRequest: PageRequest,
        invalidateCache: Boolean
    ): Result<PaginatedResponse<Entry>> {
        if (invalidateCache) refreshProviders()
        return withProvider(path) { dataProvider, subPath, consumed ->
            dataProvider.getDirectoryForPath(subPath, pageRequest, invalidateCache)
                .map { response ->
                    response.copy(
                        data = response.data.map { entry ->
                            // Prefix with the leaf's own root path (the part of the request that
                            // routed us here), not the full requested path
                            val consumedStr = consumed.toString()
                            val newPath = if (consumedStr == ".") entry.path else "$consumedStr/${entry.path}"
                            entry.copy(path = newPath)
                        }
                    )
                }
        }
    }

    override suspend fun listFilePaths(directoryPath: Path): Result<List<String>> {
        return withProvider(directoryPath) { dataProvider, subPath, consumed ->
            dataProvider.listFilePaths(subPath).map { paths ->
                // prefix with leaf root, matching getDirectoryForPath
                val consumedStr = consumed.toString()
                paths.map { p -> if (consumedStr == ".") p else "$consumedStr/$p" }
            }
        }
    }

    override suspend fun getBytes(filePath: Path): Result<InputStream> {
        return withProvider(filePath) { dataProvider, subPath, _ ->
            dataProvider.getBytes(subPath)
        }
    }

    override suspend fun getThumbnailBytes(filePath: Path, type: EntryType): Result<InputStream> {
        return withProvider(filePath) { dataProvider, subPath, _ ->
            dataProvider.getThumbnailBytes(subPath, type)
        }
    }

    override suspend fun notify(directoryPath: Path) {
        withProvider(directoryPath) { dataProvider, subPath, _ ->
            Result.success(dataProvider.notify(subPath))
        }
    }

    override suspend fun getDirectoryMeta(directoryPath: Path): Result<DirectoryMeta> {
        return withProvider(directoryPath) { dataProvider, subPath, _ ->
            dataProvider.getDirectoryMeta(subPath)
        }
    }

    override suspend fun checkWrite(filePath: Path): WriteCheck {
        return withProvider(filePath) { dataProvider, subPath, _ ->
            Result.success(dataProvider.checkWrite(subPath))
        }.getOrElse { WriteCheck.InvalidPath }
    }

    override suspend fun <T> writeBytes(
        filePath: Path,
        block: suspend (OutputStream) -> T
    ): Result<T> {
        return withProvider(filePath) { dataProvider, subPath, _ ->
            dataProvider.writeBytes(subPath, block)
        }.also { if (it.isSuccess) invalidateCache() }
    }

    override suspend fun delete(filePath: Path): Result<Int> {
        return withProvider(filePath) { dataProvider, subPath, _ ->
            dataProvider.delete(subPath)
        }.also { if (it.isSuccess) invalidateCache() }
    }

    override suspend fun rename(filePath: Path, newName: String): Result<Boolean> {
        return withProvider(filePath) { dataProvider, subPath, _ ->
            dataProvider.rename(subPath, newName)
        }.also { if (it.getOrDefault(false)) invalidateCache() }
    }

    override suspend fun startJob(
        path: Path,
        params: Map<String, String>,
        selfOrigin: String,
        mintCallbackState: (jobId: String) -> String
    ): Result<JobStart> {
        return withProvider(path) { dataProvider, subPath, _ ->
            dataProvider.startJob(subPath, params, selfOrigin, mintCallbackState)
        }
    }

    override suspend fun getJobStatus(path: Path, jobId: String): JobStatus {
        return withProvider(path) { dataProvider, subPath, consumed ->
            val status = dataProvider.getJobStatus(subPath, jobId)
            // job results are files, which can be read after
            val resultPath = (status as? JobStatus.Succeeded)?.resultPath
            val prefixed = if (status is JobStatus.Succeeded && resultPath != null) {
                val consumedStr = consumed.toString()
                val fullPath = if (consumedStr == ".") resultPath else Path.of("$consumedStr/$resultPath")
                status.copy(resultPath = fullPath)
            } else {
                status
            }
            Result.success(prefixed)
        }.getOrElse { JobStatus.NotFound }
    }

    // Re-resolves `path` and hands the callback data to whichever provider owns it.
    override suspend fun completeJob(path: Path, jobId: String, data: Map<String, String>): Result<Unit> {
        return withProvider(path) { dataProvider, subPath, _ ->
            dataProvider.completeJob(subPath, jobId, data)
        }
    }
}
