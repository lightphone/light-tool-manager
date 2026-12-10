package com.thelightphone.toolmanager

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Devices
import androidx.compose.ui.tooling.preview.Preview
import com.thelightphone.filemanager.Remote
import kotlinx.coroutines.launch

@Composable
fun UploadScreen(
    spec: UploadSpec,
    isUploading: Boolean,
    onUploadClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.widthIn(max = InnerColumnWidth)
    ) {
        SpecHeaderText(spec)
        TextButton(
            enabled = !isUploading,
            text = spec.buttonText,
            dashed = true,
            showProgress = isUploading,
            onClick = onUploadClick,
        )
    }
}

@Composable
fun UploadScreen(
    remote: Remote,
    spec: UploadSpec,
    onAlert: (ToolManagerAlert) -> Unit = ::pushGlobalAlert
) {
    val rootPath = remember(spec) { spec.path }
    var currentPath by remember(spec) { mutableStateOf(rootPath) }
    var isUploading by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    fun onUpload(files: List<PickedFile>) {
        coroutineScope.launch {
            uploadFiles(
                files,
                currentPath,
                remote,
                onAlert = onAlert,
                onIsUploading = { isUploading = it }) {}
        }
    }

    fun onClickUpload() {
        isUploading = true
        triggerFilePicker(
            onFilesSelected = { files -> onUpload(files) },
            onCancelled = { isUploading = false }
        )
    }

    FileDropTarget(enabled = !isUploading, onFilesDropped = ::onUpload) {
        UploadScreen(spec, isUploading, ::onClickUpload)
    }
}

@Preview(device = Devices.DESKTOP)
@Composable
fun UploadScreenPreview() {
    AppTheme {
        val spec = UploadSpec(
            "Upload",
            "",
            headerText = "Sample thing\nTry this.",
            buttonText = "Click Here to Upload"
        )
        UploadScreen(spec, false, onUploadClick = {})
    }
}