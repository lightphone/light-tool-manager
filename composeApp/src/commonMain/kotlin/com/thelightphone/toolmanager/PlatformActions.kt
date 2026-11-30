package com.thelightphone.toolmanager

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontWeight
import com.thelightphone.filemanager.Remote
import io.ktor.http.HttpStatusCode

expect fun getBaseUrl(): String

expect fun triggerDownload(url: String)

// Opens an external URL (e.g. a job's OAuth-style redirectUrl) in a new tab
expect fun navigateToExternalUrl(url: String)

// Reads and clears the one-shot ?resumeJob=<path>&jobId=<id> query params a job-callback redirect
// (see JobCallbackPath in Application.kt) lands the browser on, returning (path, jobId) if
// present.
// TODO probably want more generic deep linking
expect fun consumeResumeJobParams(): Pair<String, String>?

// The path (see DeepLink.kt) the app was opened at, or null for the root. Read once at startup.
expect fun getInitialDeepLinkPath(): String?

// path is null for root, non-null for a directory
expect fun pushBrowserState(path: String?)

// Same as pushBrowserState, but overwrites the current history entry instead of adding one
expect fun replaceBrowserState(path: String?)

expect fun onBrowserBack(handler: (path: String?) -> Unit)

class PickedFile(
    val relativePath: String,
    val read: suspend () -> ByteArray,
) {
    val name: String get() = relativePath.substringAfterLast('/')
}

expect fun triggerFilePicker(
    multiple: Boolean = true,
    // picks a single directory (recursively, files only - empty subdirectories are not included)
    directory: Boolean = false,
    onFilesSelected: (files: List<PickedFile>) -> Unit,
    onCancelled: () -> Unit = {}
)

// While registered, files and folders dropped anywhere on the page are handed to onFilesDropped
expect fun registerFileDropHandler(
    isEnabled: () -> Boolean,
    onDragActive: (Boolean) -> Unit,
    onFilesDropped: (files: List<PickedFile>) -> Unit,
): () -> Unit

expect fun getApiKey(): String?

// Where to redirect the user's browser if the local server dies
// (most likely the Dashboard)
expect fun getReturnUrl(): String?

// Where to navigate to if the user clicks the back chevron:
expect fun getBackUrl(): String?

expect fun navigateToUrl(url: String)

// Bypasses HttpClient.post/setBody on purpose: ktor-client-js unconditionally routes every
// outgoing request body through a conversion that copies the whole payload into a boxed plain
// JS Array before re-wrapping it as a Uint8Array, no matter how setBody was called. For large
// (~100MB+) uploads, that intermediate allocation throws "invalid array length" in the
// browser. Platform actuals that don't have this problem (JVM/Android) can just delegate to
// Remote.uploadBytes internally.
expect suspend fun platformUploadOctetStream(
    remote: Remote,
    url: String,
    bytes: ByteArray,
    timeoutMillis: Long,
): HttpStatusCode

// Constructing a Font straight from raw bytes is only available on skiko-backed targets (JS,
// wasmJs)
internal expect fun fontFromBytes(identity: String, data: ByteArray, weight: FontWeight): Font?
