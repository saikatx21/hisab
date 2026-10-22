package com.example.pos.sync

/** The action a queued sale needs after the server responds. */
enum class SyncOutcome {
    STORED,
    RETRY,
    AUTH_REQUIRED,
    PERMANENT_REJECTION,
}

/**
 * Keep transport/authentication recovery distinct from invalid sale data.
 *
 * 408/425/429 and 5xx responses are temporary. A 401 needs a new session, not
 * an infinite retry with the same bearer. Other 4xx responses are retained for
 * operator review because the server will not accept the unchanged payload.
 */
fun syncOutcomeForHttpStatus(status: Int): SyncOutcome = when {
    status in 200..299 -> SyncOutcome.STORED
    status == 401 -> SyncOutcome.AUTH_REQUIRED
    status == 408 || status == 425 || status == 429 || status in 500..599 -> SyncOutcome.RETRY
    status in 400..499 -> SyncOutcome.PERMANENT_REJECTION
    else -> SyncOutcome.RETRY
}
