package com.thelightphone.toolmanager

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Devices
import androidx.compose.ui.tooling.preview.Preview

// Header text only, no action
@Composable
fun TextScreen(spec: TextSpec) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.widthIn(max = InnerColumnWidth)
    ) {
        SpecHeaderText(spec)
    }
}

@Preview(device = Devices.DESKTOP)
@Composable
fun TextScreenPreview() {
    AppTheme {
        TextScreen(TextSpec("Moved", "", headerText = "This page has moved.\nCheck the main menu."))
    }
}
