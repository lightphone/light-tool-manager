package com.thelightphone.toolmanager

sealed interface SelectMode {
    val trackedPaths: Set<String>
    fun isSelected(path: String): Boolean
    fun selectionCount(totalFiles: Int): Int
    fun toggled(): SelectMode
    fun withTracked(paths: Set<String>): SelectMode

    // normal mode for selecting files. anything in selectedPaths is selected
    data class Add(val selectedPaths: Set<String> = emptySet()) : SelectMode {
        override val trackedPaths: Set<String> get() = selectedPaths
        override fun isSelected(path: String) = path in selectedPaths
        override fun selectionCount(totalFiles: Int) = selectedPaths.size
        override fun toggled(): SelectMode = Subtract()
        override fun withTracked(paths: Set<String>): SelectMode = Add(paths)
    }

    // "select all" - all files are selected except for excludedPaths
    data class Subtract(val excludedPaths: Set<String> = emptySet()) : SelectMode {
        override val trackedPaths: Set<String> get() = excludedPaths
        override fun isSelected(path: String) = path !in excludedPaths
        // relies on the server's file count, the server rejects stale counts on delete attempt
        override fun selectionCount(totalFiles: Int) = (totalFiles - excludedPaths.size).coerceAtLeast(0)
        override fun toggled(): SelectMode = Add()
        override fun withTracked(paths: Set<String>): SelectMode = Subtract(paths)
    }
}
