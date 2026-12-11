package com.example.pos.sync

import kotlinx.coroutines.CancellationException

/** Ordinary local catalogue read errors are recoverable; lifecycle cancellation is control flow. */
object CatalogLoadFailurePolicy {
    fun rethrowCancellation(error: Exception) {
        if (error is CancellationException) throw error
    }

    fun shouldShowRetry(error: Exception): Boolean {
        rethrowCancellation(error)
        return true
    }
}
