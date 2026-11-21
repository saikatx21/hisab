package com.example.pos.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityPolicyTest {
    @Test
    fun inactivity_policy_waits_until_timeout_then_locks() {
        val policy = InactivityPolicy(timeoutMs = 15_000L)
        policy.start(nowMs = 1_000L)

        assertFalse(policy.shouldLock(nowMs = 15_999L))
        assertTrue(policy.shouldLock(nowMs = 16_000L))
    }

    @Test
    fun activity_resets_the_idle_period() {
        val policy = InactivityPolicy(timeoutMs = 15_000L)
        policy.start(nowMs = 1_000L)
        policy.recordActivity(nowMs = 10_000L)

        assertFalse(policy.shouldLock(nowMs = 24_999L))
        assertTrue(policy.shouldLock(nowMs = 25_000L))
    }

    @Test
    fun backgrounding_requires_unlock_even_before_timeout() {
        val policy = InactivityPolicy(timeoutMs = 15_000L)
        policy.start(nowMs = 1_000L)
        policy.markBackgrounded()

        assertTrue(policy.shouldLock(nowMs = 1_001L))
    }

    @Test
    fun internal_activity_transition_does_not_count_as_backgrounding() {
        val policy = InactivityPolicy(timeoutMs = 15_000L)
        policy.start(nowMs = 1_000L)

        policy.markBackgrounded(internalTransition = true)

        // Shell -> full-screen till is still inside Hisab. The shell must not
        // demand a second credential when the till returns to it.
        assertFalse(policy.shouldLock(nowMs = 1_001L))
    }

    @Test
    fun document_picker_pause_is_internal_once_then_backgrounding_locks() {
        val policy = InactivityPolicy(timeoutMs = 15_000L)
        policy.start(nowMs = 1_000L)

        policy.markNextPauseInternalTransition()
        policy.markBackgrounded()
        assertFalse(policy.shouldLock(nowMs = 1_001L))

        policy.markBackgrounded()
        assertTrue(policy.shouldLock(nowMs = 1_002L))
    }

    @Test(expected = IllegalArgumentException::class)
    fun inactivity_timeout_must_be_positive() {
        InactivityPolicy(timeoutMs = 0L)
    }

    @Test
    fun root_warning_checks_only_explicit_signals() {
        assertFalse(RootWarningDetector.isLikelyCompromised("release-keys", emptySet()))
        assertTrue(RootWarningDetector.isLikelyCompromised("release-keys,test-keys", emptySet()))
        assertTrue(
            RootWarningDetector.isLikelyCompromised(
                buildTags = "release-keys",
                existingPaths = setOf("/system/xbin/su"),
            ),
        )
    }
}
