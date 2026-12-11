package com.example.pos

import com.example.pos.auth.SessionRefreshPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionRefreshPolicyTest {
    @Test
    fun firstForegroundAttemptsRefresh() {
        assertTrue(SessionRefreshPolicy.shouldAttempt(10_000, 0, 0))
    }

    @Test
    fun recentSuccessfulRefreshIsThrottled() {
        assertFalse(SessionRefreshPolicy.shouldAttempt(20_000, 10_000, 10_000))
    }

    @Test
    fun expiredSuccessIntervalAllowsAnotherRefresh() {
        assertTrue(
            SessionRefreshPolicy.shouldAttempt(
                10_000 + SessionRefreshPolicy.SUCCESS_INTERVAL_MS,
                10_000,
                10_000,
            ),
        )
    }

    @Test
    fun failedAttemptCanRetryAfterConnectivityReturns() {
        assertFalse(SessionRefreshPolicy.shouldAttempt(20_000, 0, 10_000))
        assertTrue(
            SessionRefreshPolicy.shouldAttempt(
                10_000 + SessionRefreshPolicy.RETRY_INTERVAL_MS,
                0,
                10_000,
            ),
        )
    }

    @Test
    fun clockMovingBackDoesNotLockOutRefresh() {
        assertTrue(SessionRefreshPolicy.shouldAttempt(5_000, 10_000, 10_000))
    }
}
