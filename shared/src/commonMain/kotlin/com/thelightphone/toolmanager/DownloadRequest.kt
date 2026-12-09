package com.thelightphone.toolmanager

import kotlinx.serialization.Serializable

@Serializable
data class DownloadRequest(
    val paths: List<String>
)

@Serializable
data class SelectAllDownloadRequest(
    val directory: String,
    val excludedPaths: List<String> = emptyList(),
    // count the user confirmed; server refuses with 409 if the folder no longer matches
    val expectedCount: Int
)
