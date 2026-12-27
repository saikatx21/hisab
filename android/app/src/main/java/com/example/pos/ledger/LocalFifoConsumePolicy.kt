package com.example.pos.ledger

import com.example.pos.data.LocalFifoLotEntity
import java.math.BigInteger

data class LocalFifoAllocation(
    val lotId: Long,
    val qtyMilli: Long,
    val costPaise: Long,
)

data class LocalFifoConsumePlan(
    val allocations: List<LocalFifoAllocation>,
    val cogsPaise: Long,
    val remainingLots: List<LocalFifoLotEntity>,
)

class InsufficientLocalStock(
    val productId: String,
    val requestedMilli: Long,
    val availableMilli: Long,
) : IllegalStateException("Insufficient local stock for $productId: wanted $requestedMilli milli-units, have $availableMilli")

/** Integer-milli-unit port of Worker `planConsume`, including FIFO ties and cost rounding. */
object LocalFifoConsumePolicy {
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
    private const val MAX_LINE_QTY_MILLI = 100_000_000L

    fun plan(
        scope: String,
        productId: String,
        kind: String,
        requestedMilli: Long,
        lots: List<LocalFifoLotEntity>,
        locationId: String? = null,
        allowedPendingSaleLotIds: Set<Long> = emptySet(),
    ): LocalFifoConsumePlan {
        require(scope.isNotBlank() && productId.isNotBlank()) { "Company and product scope are required" }
        require(kind == "good" || kind == "service") { "Unsupported item kind: $kind" }
        require(requestedMilli in 1..MAX_LINE_QTY_MILLI) { "Sale quantity must be positive and within supported range" }

        LocalFifoLotSnapshotPolicy.validate(scope, lots)
        if (kind == "service") return LocalFifoConsumePlan(emptyList(), 0, lots)

        val fifo = lots.asSequence()
            .filter { it.productId == productId && (locationId == null || it.locationId == locationId) }
            .toList()
        require(fifo.all { it.qtyRemainingMilli <= MAX_SAFE_INTEGER && it.costRemainingPaise <= MAX_SAFE_INTEGER }) {
            "FIFO quantity and cost must be safe integer values"
        }
        val orderedLots = fifo.sortedWith(compareBy<LocalFifoLotEntity>({ it.receivedAt }, { it.lotId }))
        var available = 0L
        orderedLots.forEach { lot ->
            available = Math.addExact(available, lot.qtyRemainingMilli)
            require(available <= MAX_SAFE_INTEGER) { "Available FIFO quantity exceeds safe integer range" }
        }
        if (available < requestedMilli) throw InsufficientLocalStock(productId, requestedMilli, available)

        var needed = requestedMilli
        var totalCost = 0L
        val allocations = mutableListOf<LocalFifoAllocation>()
        val updatedLots = mutableMapOf<Long, LocalFifoLotEntity>()
        orderedLots.forEach { lot ->
            if (needed == 0L || lot.qtyRemainingMilli == 0L) return@forEach
            check(!lot.costPending || lot.lotId in allowedPendingSaleLotIds) {
                "FIFO lot ${lot.lotId} has pending cost and is blocked from sale"
            }
            val take = minOf(needed, lot.qtyRemainingMilli)
            // Whole-lot consumption takes the exact remainder so no paisa is stranded.
            val cost = if (take == lot.qtyRemainingMilli) lot.costRemainingPaise
            else roundedProportionalCost(lot.costRemainingPaise, take, lot.qtyRemainingMilli)
            require(cost in 0..lot.costRemainingPaise) { "FIFO allocation exceeds remaining lot value" }
            allocations += LocalFifoAllocation(lot.lotId, take, cost)
            needed -= take
            totalCost = Math.addExact(totalCost, cost)
            require(totalCost <= MAX_SAFE_INTEGER) { "FIFO cost exceeds safe integer range" }
            updatedLots[lot.lotId] = lot.copy(
                qtyRemainingMilli = lot.qtyRemainingMilli - take,
                costRemainingPaise = lot.costRemainingPaise - cost,
            )
        }
        check(needed == 0L) { "Validated FIFO plan did not satisfy requested quantity" }
        val remainingLots = lots.map { updatedLots[it.lotId] ?: it }
        return LocalFifoConsumePlan(allocations, totalCost, remainingLots)
    }

    /** Worker gst.js divRound: floor((numerator + floor(denominator/2))/denominator). */
    private fun roundedProportionalCost(costPaise: Long, takeMilli: Long, lotQtyMilli: Long): Long {
        val numerator = BigInteger.valueOf(costPaise).multiply(BigInteger.valueOf(takeMilli))
        val denominator = BigInteger.valueOf(lotQtyMilli)
        val half = denominator.divide(BigInteger.valueOf(2L))
        val maxSafe = BigInteger.valueOf(MAX_SAFE_INTEGER)
        require(numerator <= maxSafe && numerator <= maxSafe.subtract(half)) {
            "FIFO proportional cost exceeds the Worker's safe integer range"
        }
        val rounded = numerator.add(half).divide(denominator)
        if (rounded > BigInteger.valueOf(MAX_SAFE_INTEGER)) {
            throw IllegalArgumentException("FIFO allocation exceeds safe integer range")
        }
        return rounded.longValueExact()
    }
}
