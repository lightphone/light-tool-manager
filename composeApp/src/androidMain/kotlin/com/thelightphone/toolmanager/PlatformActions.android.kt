package com.thelightphone.toolmanager

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontWeight
import com.thelightphone.filemanager.Remote
import io.ktor.http.HttpStatusCode

// ANDROID NOT CURRENTLY SUPPORTED
// WE JUST NEED AN ACTIVE BUILD TO GET COMPOSE PREVIEWS TO SHOW
actual fun getBaseUrl(): String = "http://10.0.2.2:8080"

actual fun triggerDownload(url: String) {}

actual fun navigateToExternalUrl(url: String) {}

actual fun consumeResumeJobParams(): Pair<String, String>? = null

actual fun getInitialDeepLinkPath(): String? = null

actual fun pushBrowserState(path: String?) {}

actual fun replaceBrowserState(path: String?) {}

actual fun onBrowserBack(handler: (path: String?) -> Unit) {}
actual fun triggerFilePicker(
    multiple: Boolean,
    directory: Boolean,
    onFilesSelected: (files: List<PickedFile>) -> Unit,
    onCancelled: () -> Unit
) {}
actual fun registerFileDropHandler(
    isEnabled: () -> Boolean,
    onDragActive: (Boolean) -> Unit,
    onFilesDropped: (files: List<PickedFile>) -> Unit,
): () -> Unit = {}

actual fun getApiKey(): String? = null

actual fun getReturnUrl(): String? = null

actual fun getBackUrl(): String? = null

actual fun navigateToUrl(url: String) {}

actual suspend fun platformUploadOctetStream(
    remote: Remote,
    url: String,
    bytes: ByteArray,
    timeoutMillis: Long,
): HttpStatusCode = remote.uploadBytes(url, bytes, timeoutMillis)

internal actual fun fontFromBytes(identity: String, data: ByteArray, weight: FontWeight): Font? = null