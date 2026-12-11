package com.example.pos.sync

import kotlinx.coroutines.CancellationException

/** Ordinary local catalogue read errors are recoverable; lifecycle cancellation is control flow. */
object CatalogLoadFailurePolicy {
    fun shouldShowRetry(error: Exception): Boolean {
        if (error is CancellationException) throw error
        return true
    }
}
