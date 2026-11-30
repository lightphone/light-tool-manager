package com.thelightphone.toolmanager

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Handle dragging/dropping files/folders over [content]. Translucent overlay with border when active.
@Composable
fun FileDropTarget(
    enabled: Boolean,
    onFilesDropped: (files: List<PickedFile>) -> Unit,
    content: @Composable () -> Unit,
) {
    var isDragActive by remember { mutableStateOf(false) }
    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnFilesDropped by rememberUpdatedState(onFilesDropped)

    DisposableEffect(Unit) {
        val unregister = registerFileDropHandler(
            isEnabled = { latestEnabled },
            onDragActive = { isDragActive = it },
            onFilesDropped = { latestOnFilesDropped(it) },
        )
        onDispose { unregister() }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        content()
        if (isDragActive && enabled) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .matchParentSize()
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.85f))
                    .border(2.dp, MaterialTheme.colorScheme.onBackground)
            ) {
                Text("drop to upload", fontSize = 24.sp)
            }
        }
    }
}
