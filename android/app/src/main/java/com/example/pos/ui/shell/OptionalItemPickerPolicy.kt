package com.example.pos.ui.shell

internal data class OptionalItemPickerPresentation(
    val options: List<String>,
    val retryAvailable: Boolean,
    val itemSelectionEnabled: Boolean,
)

internal object OptionalItemPickerPolicy {
    fun present(names: List<String>?, emptyItemLabel: String): OptionalItemPickerPresentation {
        val options = listOf(emptyItemLabel) + names.orEmpty()
        return OptionalItemPickerPresentation(
            options = options,
            retryAvailable = names == null,
            itemSelectionEnabled = !names.isNullOrEmpty(),
        )
    }
}
