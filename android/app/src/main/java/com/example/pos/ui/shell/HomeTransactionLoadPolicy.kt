package com.example.pos.ui.shell

/** Keeps previously loaded Home transactions when a server payload is invalid. */
internal object HomeTransactionLoadPolicy {
    data class Result<T>(val transactions: List<T>, val failed: Boolean)

    fun <T> resolve(
        parsedTransactions: List<T>?,
        previousTransactions: List<T>,
        showFailureOnInvalidPayload: Boolean,
    ): Result<T> = when {
        parsedTransactions != null -> Result(parsedTransactions, failed = false)
        showFailureOnInvalidPayload -> Result(previousTransactions, failed = true)
        else -> Result(previousTransactions, failed = false)
    }

    fun preserveFailureOnReadException(previousFailed: Boolean, hasCachedSales: Boolean): Boolean =
        previousFailed || !hasCachedSales
}
