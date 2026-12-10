package com.example.pos.ui.shell

internal data class ChequeRegisterLoad<C, A>(
    val cheques: C?,
    val accounts: A?,
)

/** Keeps the cheque register readable when only its optional bank lookup fails. */
internal object ChequeRegisterLoadPolicy {
    suspend fun <C, A> load(
        fetchCheques: suspend () -> C?,
        fetchAccounts: suspend () -> A?,
    ): ChequeRegisterLoad<C, A> {
        val (chequeResult, accountResult) = SuspendFallbackPolicy.captureBoth(fetchCheques, fetchAccounts)
        return ChequeRegisterLoad(chequeResult.getOrNull(), accountResult.getOrNull())
    }
}
