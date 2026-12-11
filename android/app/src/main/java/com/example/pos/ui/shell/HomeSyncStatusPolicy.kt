package com.example.pos.ui.shell

/** Keeps a failed or unreadable local queue from looking like a clean sync state. */
internal object HomeSyncStatusPolicy {
    enum class State { CLEAR, PENDING, FAILED, UNAVAILABLE }

    data class Summary(val state: State, val count: Int)

    fun fromCounts(pending: Int?, failed: Int?): Summary {
        if (pending == null || failed == null || pending < 0 || failed < 0) {
            return Summary(State.UNAVAILABLE, 0)
        }
        return when {
            failed > 0 -> Summary(State.FAILED, failed)
            pending > 0 -> Summary(State.PENDING, pending)
            else -> Summary(State.CLEAR, 0)
        }
    }
}
