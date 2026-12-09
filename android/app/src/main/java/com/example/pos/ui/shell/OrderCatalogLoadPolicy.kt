package com.example.pos.ui.shell

import kotlinx.coroutines.CancellationException

/** Keep lifecycle cancellation distinct from an unavailable order catalogue. */
object OrderCatalogLoadPolicy {
    suspend fun <T> load(block: suspend () -> T?): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}
