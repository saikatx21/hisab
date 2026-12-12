package com.example.pos.stock

import kotlinx.coroutines.CancellationException

/** Keeps an uncertain stock posting tied to its original idempotency key. */
internal object StockAdjustmentRetryPolicy {
    data class Request(
        val clientRef: String,
        val productId: String,
        val direction: StockAdjustPolicy.Direction,
        val quantity: Int,
        val reason: String,
        val costPaise: Int?,
    )

    sealed interface Decision {
        data class Ready(val request: Request) : Decision
        data object UnresolvedRequestChanged : Decision
    }

    /** Capture transport/runtime failures as an uncertain result, never cancellation. */
    suspend fun <T> capturePosting(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    fun resolve(
        pending: Request?,
        productId: String,
        direction: StockAdjustPolicy.Direction,
        quantity: Int,
        reason: String,
        costPaise: Int?,
        newClientRef: String,
    ): Decision {
        if (pending != null) {
            return if (pending.productId == productId && pending.direction == direction &&
                pending.quantity == quantity && pending.reason == reason && pending.costPaise == costPaise
            ) Decision.Ready(pending) else Decision.UnresolvedRequestChanged
        }
        return Decision.Ready(Request(newClientRef, productId, direction, quantity, reason, costPaise))
    }
}
