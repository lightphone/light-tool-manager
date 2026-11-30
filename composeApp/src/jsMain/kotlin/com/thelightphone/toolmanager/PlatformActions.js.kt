package com.thelightphone.toolmanager

import com.thelightphone.filemanager.Remote
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.w3c.dom.events.Event
import kotlin.coroutines.resume
import kotlin.js.Promise
import kotlin.time.Clock

actual fun triggerDownload(url: String) {
    val link = document.createElement("a")
    link.setAttribute("href", url)
    document.body?.appendChild(link)
    link.asDynamic().click()
    document.body?.removeChild(link)
}

actual fun navigateToExternalUrl(url: String) {
    window.open(url, "_blank")
}

actual fun consumeResumeJobParams(): Pair<String, String>? {
    val search = window.location.search
    if (search.isEmpty() || search == "?") return null
    val params = js("new URLSearchParams(search)")
    val path = params.get("resumeJob") as String?
    val jobId = params.get("jobId") as String?
    if (path == null || jobId == null) return null
    window.history.replaceState(null, "", window.location.pathname + window.location.hash)
    return path to jobId
}

// Contents are read lazily, one file at a time as the caller uploads them. Reading every file up
// front would hold the whole selection in memory at once, which a large folder would blow through.
private fun pickedFile(relativePath: String, file: dynamic) = PickedFile(relativePath) {
    val arrayBuffer = (file.arrayBuffer() as Promise<ArrayBuffer>).await()
    // Kotlin/JS's ByteArray is backed by Int8Array at runtime, so this reinterprets the raw bytes
    // directly instead of copying element-by-element through a boxed loop. for a large file
    // (~100MB+), the boxed-loop version blocks the single JS thread for a long time before the
    // upload even starts, which looks like the upload hanging.
    Int8Array(arrayBuffer).unsafeCast<ByteArray>()
}

// Hidden files inside a picked/dropped folder are skipped, including everything under a hidden
// subfolder. The first segment is the file or folder that was chosen deliberately, so it's exempt.
private fun isHiddenWithinFolder(relativePath: String) =
    relativePath.split('/').drop(1).any(::isHiddenFileName)

// Lots of LLM help below, this was annoying AF
actual fun triggerFilePicker(
    multiple: Boolean,
    directory: Boolean,
    onFilesSelected: (files: List<PickedFile>) -> Unit,
    onCancelled: () -> Unit
) {
    val input = document.createElement("input")
    input.setAttribute("type", "file")
    if (multiple) input.setAttribute("multiple", "true")
    // Non-standard but supported by every major browser. Recursively selects every file under the
    // chosen directory, each with a webkitRelativePath like "MyFolder/sub/photo.jpg"
    if (directory) input.setAttribute("webkitdirectory", "true")

    // Set synchronously the instant `change` fires — i.e. the moment files are chosen. The
    // focus-based cancel check below gates on this so a real selection is never misreported as a
    // cancellation.
    var fileWasChosen = false

    input.addEventListener("change") { event ->
        val files = event.target.asDynamic().files
        val fileCount = files.length as Int
        if (fileCount == 0) {
            fileWasChosen = true
            onCancelled()
            return@addEventListener
        }
        fileWasChosen = true

        val picked = (0 until fileCount).map { i ->
            val file = files[i]
            val relativePath = (file.webkitRelativePath as String?)
                ?.takeIf { directory && it.isNotEmpty() }
                ?: file.name as String
            pickedFile(relativePath, file)
        }.filterNot { isHiddenWithinFolder(it.relativePath) }
        onFilesSelected(picked)
    }

    // <input type="file"> has no universally-supported "cancelled" event, so cancellation is
    // detected by the window regaining focus (the native picker is modal) without `change` ever
    // having fired. The short delay only needs to cover dialog-close-to-change-event latency
    // (independent of file size), since `fileWasChosen` — not the reads completing — is what
    // gates whether this actually reports a cancel.
    lateinit var onWindowFocus: (Event) -> Unit
    onWindowFocus = {
        window.removeEventListener("focus", onWindowFocus)
        window.setTimeout({ if (!fileWasChosen) onCancelled() }, 300)
    }
    window.addEventListener("focus", onWindowFocus)

    input.asDynamic().click()
}

actual fun registerFileDropHandler(
    isEnabled: () -> Boolean,
    onDragActive: (Boolean) -> Unit,
    onFilesDropped: (files: List<PickedFile>) -> Unit,
): () -> Unit {
    val scope = MainScope()
    // dragenter/dragleave fire for every element the drag crosses, so a count of unmatched
    // enters is what tells us the drag has actually left the page.
    var depth = 0

    // Only react to drags carrying files (not e.g. text selected within the page)
    fun hasFiles(event: Event): Boolean {
        val types = event.asDynamic().dataTransfer?.types ?: return false
        // DOMStringList in older browsers, a plain array in newer ones - both index the same way
        return (0 until (types.length as Int)).any { types[it] == "Files" }
    }

    val onDragEnter: (Event) -> Unit = { event ->
        if (hasFiles(event)) {
            depth++
            if (isEnabled()) onDragActive(true)
        }
    }
    val onDragLeave: (Event) -> Unit = { event ->
        if (hasFiles(event)) {
            depth = maxOf(0, depth - 1)
            if (depth == 0) onDragActive(false)
        }
    }
    val onDragOver: (Event) -> Unit = { event ->
        if (hasFiles(event)) {
            // Required for the browser to allow a drop at all. A "none" dropEffect refuses it,
            // which also stops the browser from navigating away to the dropped file.
            event.preventDefault()
            event.asDynamic().dataTransfer.dropEffect = if (isEnabled()) "copy" else "none"
        }
    }
    val onDrop: (Event) -> Unit = handler@{ event ->
        if (!hasFiles(event)) return@handler
        event.preventDefault()
        depth = 0
        onDragActive(false)
        if (!isEnabled()) return@handler

        // DataTransfer items are only readable synchronously within the drop event itself, so
        // grab every entry now and walk them afterwards.
        val items = event.asDynamic().dataTransfer.items
        val entries = mutableListOf<dynamic>()
        val looseFiles = mutableListOf<dynamic>()
        for (i in 0 until (items.length as Int)) {
            val item = items[i]
            if (item.kind != "file") continue
            val entry = if (item.webkitGetAsEntry != undefined) item.webkitGetAsEntry() else null
            if (entry != null) {
                entries.add(entry)
            } else {
                val file = item.getAsFile()
                if (file != null) looseFiles.add(file)
            }
        }

        scope.launch {
            val dropped = looseFiles.map { pickedFile(it.name as String, it) }.toMutableList()
            entries.forEach { collectDroppedEntry(it, dropped) }
            if (dropped.isNotEmpty()) onFilesDropped(dropped)
        }
    }

    val listeners = listOf(
        "dragenter" to onDragEnter,
        "dragleave" to onDragLeave,
        "dragover" to onDragOver,
        "drop" to onDrop,
    )

    listeners.forEach { (event, action) -> document.addEventListener(event, action) }
    return {
        listeners.forEach { (event, action) -> document.removeEventListener(event, action) }
        scope.cancel()
    }
}

// Recursively collects the files under a dropped FileSystemEntry.
// Hidden subfolders are skipped
private suspend fun collectDroppedEntry(entry: dynamic, out: MutableList<PickedFile>) {
    val relativePath = (entry.fullPath as String).removePrefix("/")
    if (isHiddenWithinFolder(relativePath)) return
    if (entry.isFile as Boolean) {
        val file = suspendCancellableCoroutine<Any?> { cont ->
            entry.file({ f: dynamic -> cont.resume(f) }, { _: dynamic -> cont.resume(null) })
        } ?: return
        out += pickedFile(relativePath, file)
    } else if (entry.isDirectory as Boolean) {
        val reader = entry.createReader()
        // readEntries returns children in batches (100 at a time in Chrome) until an empty batch
        while (true) {
            val batch = suspendCancellableCoroutine { cont ->
                reader.readEntries(
                    { b: dynamic -> cont.resume(b) },
                    { _: dynamic -> cont.resume(emptyArray<Any>()) })
            }
            val count = batch.length as Int
            if (count == 0) break
            for (i in 0 until count) collectDroppedEntry(batch[i], out)
        }
    }
}

// ktor-client-js's HttpClient always materializes the outgoing body by copying it into a boxed
// plain JS Array (`[].slice.call(int8Array)`) before re-wrapping it as a Uint8Array — this
// happens internally regardless of how setBody() is called. For a ~100MB+ file that intermediate
// copy is what throws "invalid array length" in the browser (confirmed: this exact conversion
// OOMs under constrained heap in a direct V8 test). Calling fetch() directly here sidesteps that
// entirely — native fetch accepts a typed array as the body with no such copy.
actual suspend fun platformUploadOctetStream(
    remote: Remote,
    url: String,
    bytes: ByteArray,
    timeoutMillis: Long,
): HttpStatusCode {
    val body = bytes.unsafeCast<Int8Array>()
    val controller = js("new AbortController()")
    val timeoutId = window.setTimeout({ controller.abort() }, timeoutMillis.toInt())

    val headers = js("({})")
    headers["Content-Type"] = "application/octet-stream"
    // The Remote's own HttpClient (with its request-signing plugin, see App.kt) never runs here
    // since this bypasses HttpClient entirely — has to be signed by hand instead.
    getApiKey()?.let { apiKey ->
        val timestampMillis = Clock.System.now().toEpochMilliseconds()
        val path = Url(url).encodedPath
        val signature = signRequest(apiKey, "POST", path, timestampMillis)
        headers[TimestampHeader] = timestampMillis.toString()
        headers[SignatureHeader] = signature
    }
    val init = js("({})")
    init.method = "POST"
    init.body = body
    init.headers = headers
    init.signal = controller.signal

    try {
        val response = (window.asDynamic().fetch(url, init) as Promise<dynamic>).await()
        return HttpStatusCode.fromValue(response.status as Int)
    } finally {
        window.clearTimeout(timeoutId)
    }
}
