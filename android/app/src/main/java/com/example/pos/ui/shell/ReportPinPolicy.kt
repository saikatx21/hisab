package com.example.pos.ui.shell

/** Stable ordering for the user's pinned, supported reports. */
object ReportPinPolicy {
    fun <T> pinnedFirst(items: List<T>, pinnedKeys: Set<String>, keyOf: (T) -> String): List<T> =
        items.filter { keyOf(it) in pinnedKeys } + items.filter { keyOf(it) !in pinnedKeys }
}
