package com.example.pos.stock

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Captures per-item bulk write failures without cancelling successful sibling writes. */
object BulkItemMutationPolicy {
    suspend fun <T> captureEach(
        itemIds: List<String>,
        mutation: suspend (String) -> T,
    ): List<Pair<String, Result<T>>> = coroutineScope {
        itemIds.map { itemId ->
            async { itemId to capture { mutation(itemId) } }
        }.awaitAll()
    }

    private suspend fun <T> capture(mutation: suspend () -> T): Result<T> = try {
        Result.success(mutation())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }
}
