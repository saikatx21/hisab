package com.example.pos.ui.shell

/** Preserves Home's cached party rows while a server refresh is unavailable. */
internal object HomePartyLoadPolicy {
    data class Result<T>(val parties: List<T>, val failed: Boolean)

    fun <T> resolve(loadedParties: List<T>?, previousParties: List<T>): Result<T> =
        if (loadedParties != null) Result(loadedParties, failed = false)
        else Result(previousParties, failed = true)
}
