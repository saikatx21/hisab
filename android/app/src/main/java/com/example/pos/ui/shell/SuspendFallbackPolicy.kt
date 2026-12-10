package com.example.pos.ui.shell

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Convert ordinary suspend-call failures to a Result without swallowing cancellation. */
object SuspendFallbackPolicy {
    private data class ParallelCapture<T>(
        val result: Result<T>?,
        val cancellation: CancellationException?,
    )

    suspend fun <T> capture(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private suspend fun <T> captureParallel(block: suspend () -> T): ParallelCapture<T> = try {
        ParallelCapture(Result.success(block()), null)
    } catch (cancelled: CancellationException) {
        // Keep callback cancellation as a value so async does not replace its identity.
        ParallelCapture(null, cancelled)
    } catch (error: Exception) {
        ParallelCapture(Result.failure(error), null)
    }

    suspend fun <A, B> captureBoth(
        first: suspend () -> A,
        second: suspend () -> B,
    ): Pair<Result<A>, Result<B>> = coroutineScope {
        val firstRead = async { captureParallel(first) }
        val secondRead = async { captureParallel(second) }
        val firstResult = firstRead.await()
        val secondResult = secondRead.await()

        // A parent/lifecycle cancellation still wins over captured callback outcomes.
        currentCoroutineContext().ensureActive()
        firstResult.cancellation?.let { throw it }
        secondResult.cancellation?.let { throw it }
        firstResult.result!! to secondResult.result!!
    }
}
