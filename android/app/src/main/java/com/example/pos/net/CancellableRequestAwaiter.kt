package com.example.pos.net

import kotlinx.coroutines.suspendCancellableCoroutine

internal fun interface RequestCancellation {
    fun cancel()
}

internal class RequestCallbacks<T>(
    val onSuccess: (T) -> Unit,
    val onFailure: (Throwable) -> Unit,
)

/** Bridges callback-based requests to coroutines and cancels the request with its caller. */
internal object CancellableRequestAwaiter {
    suspend fun <T> await(enqueue: (RequestCallbacks<T>) -> RequestCancellation): T =
        suspendCancellableCoroutine { continuation ->
            val callbacks = RequestCallbacks<T>(
                onSuccess = { value ->
                    continuation.resumeWith(Result.success(value))
                },
                onFailure = { error ->
                    continuation.resumeWith(Result.failure(error))
                },
            )
            val request = enqueue(callbacks)
            continuation.invokeOnCancellation { request.cancel() }
        }
}
