package com.thelightphone.toolmanager

import kotlinx.serialization.Serializable
private fun joinPath(prefix: String, segment: String) = if (prefix.isEmpty()) segment else "$prefix/$segment"

@Serializable
sealed class DataViewSpec {
    abstract val label: String
    // Whoever implements DataProvider.getChildren() must return specs whose `path` is just their
    // own local segment, never pre-prefixed with ancestry. the server prefixes centrally with
    // the full accumulated path when serving each level.
    abstract val path: String
    abstract val headerText: String?

    abstract fun withPathPrefix(prefix: String): DataViewSpec
}

@Serializable
sealed class BranchViewSpec : DataViewSpec()

@Serializable
sealed class LeafViewSpec : DataViewSpec()

@Serializable
data class RootViewSpec(
    override val label: String,
    override val path: String = label,
    override val headerText: String? = null
) : BranchViewSpec() {
    override fun withPathPrefix(prefix: String) = RootViewSpec(label, joinPath(prefix, path), headerText)
}

@Serializable
data class FileBrowserSpec(
    override val label: String,
    override val path: String,
    override val headerText: String? = null,
) : LeafViewSpec() {
    override fun withPathPrefix(prefix: String) = FileBrowserSpec(label, joinPath(prefix, path), headerText)
}

@Serializable
data class UploadSpec(
    override val label: String,
    override val path: String,
    override val headerText: String? = null,
    val buttonText: String
) : LeafViewSpec() {
    override fun withPathPrefix(prefix: String) = UploadSpec(label, joinPath(prefix, path), headerText, buttonText)
}

@Serializable
data class DownloadSpec(
    override val label: String,
    override val path: String,
    val resourceSubPath: String, // the thing to get downloaded
    override val headerText: String? = null,
    val buttonText: String
) : LeafViewSpec() {
    override fun withPathPrefix(prefix: String) = DownloadSpec(label, joinPath(prefix, path), resourceSubPath, headerText, buttonText)

    val resourceFullPath get() = joinPath(path, resourceSubPath)
}

@Serializable
data class JobSpec(
    override val label: String,
    override val path: String,
    override val headerText: String? = null,
    val buttonText: String
) : LeafViewSpec() {
    override fun withPathPrefix(prefix: String) = JobSpec(label, joinPath(prefix, path), headerText, buttonText)
}

@Serializable
data class TextSpec(
    override val label: String,
    override val path: String,
    override val headerText: String? = null,
) : LeafViewSpec() {
    override fun withPathPrefix(prefix: String) = TextSpec(label, joinPath(prefix, path), headerText)
}

@Serializable
data class CustomSpec(
    override val label: String,
    override val path: String,
) : LeafViewSpec() {

    override val headerText: String? = null
    override fun withPathPrefix(prefix: String) = CustomSpec(label, joinPath(prefix, path))
}

@Serializable
data class FormItem(
    val id: String,
    val label: String,
    val hint: String = "", // note that in current UI, hint not shown
    // Typed text is masked for this field. Still uploaded as plaintext!
    val hidden: Boolean = false,
    // Submission is blocked if field is blank.
    val required: Boolean = false,
)

// Under the hood this is an upload. The form is serialized as a FormSubmission and
// uploaded to `path` as a json text file
@Serializable
data class FormSpec(
    override val label: String,
    override val path: String,
    val items: List<FormItem>,
    override val headerText: String? = null,
    val buttonText: String
) :
    LeafViewSpec() {
    init {
        require(items.map { it.id }.toSet().size == items.size) { "FormItem ids must be unique" }
    }

    override fun withPathPrefix(prefix: String) = FormSpec(label, joinPath(prefix, path), items, headerText, buttonText)
}

@Serializable
data class FormResponse(
    val item: FormItem,
    val response: String,
)

@Serializable
data class FormSubmission(
    val responses: List<FormResponse>,
)
