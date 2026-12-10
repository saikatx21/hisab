package com.example.pos.ui.shell

/** Maps a failed bank-history read to the screen retry state and propagates cancellation. */
internal object BankAccountTransactionsLoadPolicy {
    suspend fun <T> load(fetch: suspend () -> T?): T? =
        SuspendFallbackPolicy.capture(fetch).getOrNull()
}
