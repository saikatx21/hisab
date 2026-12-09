package com.example.pos.ui.shell

import kotlinx.coroutines.CancellationException

/** Convert ordinary suspend-call failures to a Result without swallowing cancellation. */
object SuspendFallbackPolicy {
    suspend fun <T> capture(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }
}
