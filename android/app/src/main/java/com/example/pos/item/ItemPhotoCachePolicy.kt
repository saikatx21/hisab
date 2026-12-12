package com.example.pos.item

import kotlinx.coroutines.CancellationException

/** Separates a successful server upload from a recoverable local photo-cache write. */
object ItemPhotoCachePolicy {
    suspend fun cache(write: suspend () -> Unit): Boolean = try {
        write()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}
