package com.example.pos.security

import kotlin.math.max

/**
 * Tracks the idle state of a shared-device workspace without touching business
 * data. The activity owns the clock and the Android credential prompt; this
 * class only defines the lock policy so it can be tested without a device.
 */
class InactivityPolicy(
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    init {
        require(timeoutMs > 0) { "Inactivity timeout must be positive" }
    }

    private var lastActivityAtMs: Long? = null
    private var backgrounded = false
    private var nextPauseIsInternal = false

    fun start(nowMs: Long) {
        lastActivityAtMs = nowMs
        backgrounded = false
        nextPauseIsInternal = false
    }

    fun recordActivity(nowMs: Long) {
        check(lastActivityAtMs != null) { "Policy must be started before activity" }
        lastActivityAtMs = nowMs
        backgrounded = false
        nextPauseIsInternal = false
    }

    /** Mark the next Activity pause as an in-app file-picker transition. */
    fun markNextPauseInternalTransition() {
        check(lastActivityAtMs != null) { "Policy must be started before a transition" }
        nextPauseIsInternal = true
    }

    fun cancelNextPauseInternalTransition() {
        nextPauseIsInternal = false
    }

    fun markBackgrounded(internalTransition: Boolean = false) {
        check(lastActivityAtMs != null) { "Policy must be started before backgrounding" }
        val isInternal = internalTransition || nextPauseIsInternal
        nextPauseIsInternal = false
        if (!isInternal) backgrounded = true
    }

    fun shouldLock(nowMs: Long): Boolean {
        val lastActivity = lastActivityAtMs ?: return false
        return backgrounded || nowMs - lastActivity >= timeoutMs
    }

    fun remainingMs(nowMs: Long): Long {
        val lastActivity = lastActivityAtMs ?: return timeoutMs
        return max(0L, timeoutMs - (nowMs - lastActivity))
    }

    companion object {
        /** Default shared-counter idle period; keep this policy configurable. */
        const val DEFAULT_TIMEOUT_MS: Long = 15 * 60 * 1000L
    }
}
