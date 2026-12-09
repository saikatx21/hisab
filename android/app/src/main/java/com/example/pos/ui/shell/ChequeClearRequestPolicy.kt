package com.example.pos.ui.shell

import com.example.pos.net.PosApi

/** Map ambiguous cheque-clear transport failures to feedback without retrying a ledger write. */
object ChequeClearRequestPolicy {
    suspend fun execute(request: suspend () -> PosApi.WriteResult): PosApi.WriteResult =
        SuspendFallbackPolicy.capture(request).getOrElse { PosApi.WriteResult.NetworkError }
}
