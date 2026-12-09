package com.example.pos.ui.shell

/** Keep lifecycle cancellation distinct from an unavailable order catalogue. */
object OrderCatalogLoadPolicy {
    suspend fun <T> load(block: suspend () -> T?): T? =
        SuspendFallbackPolicy.capture(block).getOrNull()
}
