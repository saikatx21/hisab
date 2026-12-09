package com.example.pos.stock

import kotlinx.coroutines.CancellationException

/** Treat a failed export read as unavailable while keeping lifecycle cancellation intact. */
object StockItemExportLoadPolicy {
    suspend fun load(fetch: suspend () -> String?): String? = try {
        fetch()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}
