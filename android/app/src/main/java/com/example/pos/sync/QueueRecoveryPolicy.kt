package com.example.pos.sync

/**
 * Which local rejected-sale action the queue dialog may offer.
 *
 * Requeueing is deliberately unavailable without a configured till API. A
 * disconnected build can review retained rows, but it must not make a local
 * state change that gives the operator the impression that a server retry was
 * started.
 */
enum class QueueRecoveryAction {
    NONE,
    RETRY,
    CONFIGURE,
}

fun failedSalesAction(failedCount: Int, apiConfigured: Boolean): QueueRecoveryAction = when {
    failedCount <= 0 -> QueueRecoveryAction.NONE
    apiConfigured -> QueueRecoveryAction.RETRY
    else -> QueueRecoveryAction.CONFIGURE
}
