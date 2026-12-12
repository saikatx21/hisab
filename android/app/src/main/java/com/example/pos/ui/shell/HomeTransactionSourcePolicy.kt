package com.example.pos.ui.shell

/** Chooses valid fresh Home feeds, falls back per endpoint, and reports partial refreshes. */
internal object HomeTransactionSourcePolicy {
    enum class Origin { FRESH, CACHE, UNAVAILABLE }

    data class Availability(val freshValid: Boolean, val cachedValid: Boolean)
    data class Result(val origins: List<Origin>, val refreshFailed: Boolean)

    fun resolve(sources: List<Availability>): Result = Result(
        origins = sources.map { source ->
            when {
                source.freshValid -> Origin.FRESH
                source.cachedValid -> Origin.CACHE
                else -> Origin.UNAVAILABLE
            }
        },
        refreshFailed = sources.any { !it.freshValid },
    )
}
