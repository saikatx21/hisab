package com.example.pos.party

/** Online lookup outcomes and non-secret login scope; never grants server access. */
object CustomerLookupPolicy {
    enum class Failure { SIGN_IN_REQUIRED, FORBIDDEN, UNAVAILABLE, CONNECTION }

    fun failureForStatus(status: Int): Failure? = when (status) {
        in 200..299 -> null
        401 -> Failure.SIGN_IN_REQUIRED
        403 -> Failure.FORBIDDEN
        404 -> Failure.UNAVAILABLE
        else -> Failure.CONNECTION
    }

    fun isCurrentSession(selectedSession: String?, currentSession: String?): Boolean =
        !selectedSession.isNullOrBlank() && selectedSession == currentSession
}
