package com.example.pos.sync

import kotlinx.coroutines.CancellationException

/** Preserve lifecycle cancellation while keeping ordinary offline queue errors actionable. */
object QueueSaveFailurePolicy {
    fun userMessage(error: Exception, fallback: String): String {
        if (error is CancellationException) throw error
        return error.message ?: fallback
    }
}
