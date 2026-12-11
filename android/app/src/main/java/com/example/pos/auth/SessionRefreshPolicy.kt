package com.example.pos.auth

/** Throttle server session renewal while the app resumes from internal screens. */
internal object SessionRefreshPolicy {
    const val SUCCESS_INTERVAL_MS = 12L * 60 * 60 * 1000
    const val RETRY_INTERVAL_MS = 60L * 1000

    fun shouldAttempt(nowMs: Long, lastSuccessAtMs: Long, lastAttemptAtMs: Long): Boolean {
        val successIsDue = lastSuccessAtMs <= 0 || nowMs < lastSuccessAtMs ||
            nowMs - lastSuccessAtMs >= SUCCESS_INTERVAL_MS
        val retryIsDue = lastAttemptAtMs <= 0 || nowMs < lastAttemptAtMs ||
            nowMs - lastAttemptAtMs >= RETRY_INTERVAL_MS
        return successIsDue && retryIsDue
    }
}
