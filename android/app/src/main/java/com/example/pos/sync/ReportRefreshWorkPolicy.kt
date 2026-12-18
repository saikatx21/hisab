package com.example.pos.sync

import kotlinx.coroutines.CancellationException

/** Converts unexpected periodic-refresh failures into retry requests without swallowing cancellation. */
internal object ReportRefreshWorkPolicy {
    sealed interface Outcome<out T> {
        data class Success<T>(val value: T) : Outcome<T>
        object Retry : Outcome<Nothing>
    }

    suspend fun <T> capture(block: suspend () -> T): Outcome<T> = try {
        Outcome.Success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Outcome.Retry
    }
}
