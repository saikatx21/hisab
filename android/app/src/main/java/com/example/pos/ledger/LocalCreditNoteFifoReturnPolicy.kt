package com.example.pos.ledger

import java.math.BigInteger

data class LocalCreditNoteSaleAllocation(
    val allocationNumber: Int,
    val lotId: Long,
    val qtyMilli: Long,
    val costPaise: Long,
)

data class LocalCreditNoteReturnAllocation(
    val allocationNumber: Int,
    val lotId: Long,
    val qtyMilli: Long,
    val costPaise: Long,
)

data class LocalCreditNoteFifoReturnPlan(
    val allocations: List<LocalCreditNoteReturnAllocation>,
    val costPaise: Long,
)

/** Worker `planReturn` parity: reverse sale consumption and conserve remaining FIFO cost. */
object LocalCreditNoteFifoReturnPolicy {
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L

    fun plan(
        saleAllocations: List<LocalCreditNoteSaleAllocation>,
        previousReturns: List<LocalCreditNoteReturnAllocation>,
        requestedQtyMilli: Long,
    ): LocalCreditNoteFifoReturnPlan {
        require(requestedQtyMilli in 1..MAX_SAFE_INTEGER) { "Return quantity must be a positive safe integer" }
        require(saleAllocations.isNotEmpty()) { "A stocked sale line needs its original FIFO allocations" }
        require(saleAllocations.map(LocalCreditNoteSaleAllocation::allocationNumber).distinct().size == saleAllocations.size) {
            "Original FIFO allocation numbers must be unique"
        }
        require(saleAllocations.all {
            it.allocationNumber >= 0 && it.lotId > 0L && it.qtyMilli in 1..MAX_SAFE_INTEGER &&
                it.costPaise in 0..MAX_SAFE_INTEGER
        }) { "Original FIFO allocation is invalid" }

        val originalByNumber = saleAllocations.associateBy(LocalCreditNoteSaleAllocation::allocationNumber)
        val returnedByNumber = mutableMapOf<Int, Pair<Long, Long>>()
        previousReturns.forEach { returned ->
            val original = originalByNumber[returned.allocationNumber]
                ?: throw IllegalArgumentException("Prior return references a missing FIFO allocation")
            require(returned.lotId == original.lotId && returned.qtyMilli in 1..MAX_SAFE_INTEGER &&
                returned.costPaise in 0..MAX_SAFE_INTEGER) { "Prior FIFO return is invalid" }
            val current = returnedByNumber[returned.allocationNumber] ?: (0L to 0L)
            returnedByNumber[returned.allocationNumber] =
                Math.addExact(current.first, returned.qtyMilli) to Math.addExact(current.second, returned.costPaise)
        }

        val remainingByNumber = saleAllocations.associate { allocation ->
            val returned = returnedByNumber[allocation.allocationNumber] ?: (0L to 0L)
            require(returned.first <= allocation.qtyMilli && returned.second <= allocation.costPaise) {
                "Prior returns exceed original FIFO allocation"
            }
            allocation.allocationNumber to (allocation.qtyMilli - returned.first to allocation.costPaise - returned.second)
        }

        var needed = requestedQtyMilli
        var totalCost = 0L
        val planned = mutableListOf<LocalCreditNoteReturnAllocation>()
        saleAllocations.sortedBy(LocalCreditNoteSaleAllocation::allocationNumber).asReversed().forEach { allocation ->
            if (needed == 0L) return@forEach
            val (remainingQty, remainingCost) = remainingByNumber.getValue(allocation.allocationNumber)
            if (remainingQty == 0L) return@forEach
            val take = minOf(needed, remainingQty)
            val cost = if (take == remainingQty) remainingCost else roundedProportionalCost(remainingCost, take, remainingQty)
            planned += LocalCreditNoteReturnAllocation(allocation.allocationNumber, allocation.lotId, take, cost)
            needed -= take
            totalCost = Math.addExact(totalCost, cost)
            require(totalCost <= MAX_SAFE_INTEGER) { "Returned FIFO cost exceeds safe integer range" }
        }
        require(needed == 0L) { "Requested quantity exceeds the remaining returnable quantity" }
        return LocalCreditNoteFifoReturnPlan(planned, totalCost)
    }

    private fun roundedProportionalCost(costPaise: Long, takeMilli: Long, remainingQtyMilli: Long): Long {
        val product = BigInteger.valueOf(costPaise).multiply(BigInteger.valueOf(takeMilli))
        val denominator = BigInteger.valueOf(remainingQtyMilli)
        val half = denominator.divide(BigInteger.valueOf(2L))
        val maxSafe = BigInteger.valueOf(MAX_SAFE_INTEGER)
        require(product <= maxSafe && product <= maxSafe.subtract(half)) {
            "FIFO return cost exceeds the Worker's safe integer range"
        }
        return product.add(half).divide(denominator).longValueExact()
    }
}
