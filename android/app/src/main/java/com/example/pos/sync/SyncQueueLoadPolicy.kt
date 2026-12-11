package com.example.pos.sync

/** Show queue contents only when both local status reads completed. */
object SyncQueueLoadPolicy {
    fun shouldShowRetry(pending: Result<*>, failed: Result<*>): Boolean =
        pending.isFailure || failed.isFailure
}
