package com.example.pos.ui.shell

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** Convert ordinary suspend-call failures to a Result without swallowing cancellation. */
object SuspendFallbackPolicy {
    suspend fun <T> capture(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    suspend fun <A, B> captureBoth(
        first: suspend () -> A,
        second: suspend () -> B,
    ): Pair<Result<A>, Result<B>> = coroutineScope {
        val firstRead = async { capture(first) }
        val secondRead = async { capture(second) }
        firstRead.await() to secondRead.await()
    }

    suspend fun <A, B, C> captureTriple(
        first: suspend () -> A,
        second: suspend () -> B,
        third: suspend () -> C,
    ): Triple<Result<A>, Result<B>, Result<C>> = coroutineScope {
        val firstRead = async { capture(first) }
        val secondRead = async { capture(second) }
        val thirdRead = async { capture(third) }
        Triple(firstRead.await(), secondRead.await(), thirdRead.await())
    }
}
