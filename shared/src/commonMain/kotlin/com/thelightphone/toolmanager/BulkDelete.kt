package com.thelightphone.toolmanager

import kotlinx.serialization.Serializable

// Select-all delete: every file in `directory` except `excludedPaths`
@Serializable
data class BulkDeleteRequest(
    val directory: String,
    val excludedPaths: List<String> = emptyList(),
    // count the user confirmed; server refuses with 409 if the folder no longer matches
    val expectedCount: Int
)

@Serializable
data class BulkDeleteResponse(
    val deletedCount: Int,
    val failedCount: Int = 0
)
