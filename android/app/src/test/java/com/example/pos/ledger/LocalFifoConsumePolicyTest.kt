package com.example.pos.ledger

import com.example.pos.data.LocalFifoLotEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalFifoConsumePolicyTest {
    private fun lot(id: Long, qty: Long, cost: Long, receivedAt: String) =
        LocalFifoLotEntity("company-a", id, "item-1", null, qty, cost, receivedAt)

    @Test fun consumesOldestLotsInWorkerOrderAndTakesWholeLotCostExactly() {
        val plan = LocalFifoConsumePolicy.plan(
            scope = "company-a", productId = "item-1", kind = "good", requestedMilli = 1_500,
            lots = listOf(lot(2, 1_000, 101, "2026-02"), lot(1, 1_000, 100, "2026-01")),
        )
        assertEquals(listOf(1L, 2L), plan.allocations.map { it.lotId })
        assertEquals(listOf(1_000L, 500L), plan.allocations.map { it.qtyMilli })
        assertEquals(listOf(100L, 51L), plan.allocations.map { it.costPaise })
        assertEquals(151L, plan.cogsPaise)
        assertEquals(listOf(0L, 500L), plan.remainingLots.sortedBy { it.lotId }.map { it.qtyRemainingMilli })
        assertEquals(listOf(0L, 50L), plan.remainingLots.sortedBy { it.lotId }.map { it.costRemainingPaise })
    }

    @Test fun fractionalQuantityUsesIntegerMilliUnitsAndHalfUpCostAllocation() {
        val plan = LocalFifoConsumePolicy.plan(
            scope = "company-a", productId = "item-1", kind = "good", requestedMilli = 1,
            lots = listOf(lot(1, 2, 1, "2026-01")),
        )
        assertEquals(1L, plan.allocations.single().qtyMilli)
        assertEquals(1L, plan.allocations.single().costPaise)
        assertEquals(0L, plan.remainingLots.single().costRemainingPaise)
    }

    @Test fun rejectsProportionalCostProductsOutsideWorkerSafeIntegerRange() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalFifoConsumePolicy.plan(
                "company-a", "item-1", "good", 2,
                listOf(lot(1, 3, 9_007_199_254_740_991L, "2026-01")),
            )
        }
    }

    @Test fun serviceConsumesNoLotsAndHasNoCogs() {
        val rows = listOf(lot(1, 0, 0, "2026-01"))
        val plan = LocalFifoConsumePolicy.plan("company-a", "item-1", "service", 1, rows)
        assertEquals(emptyList<LocalFifoAllocation>(), plan.allocations)
        assertEquals(0L, plan.cogsPaise)
        assertEquals(rows, plan.remainingLots)
    }

    @Test fun rejectsCrossCompanyLotsAndInsufficientStock() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalFifoConsumePolicy.plan(
                "company-a", "item-1", "good", 1,
                listOf(lot(1, 2, 1, "2026-01").copy(scope = "company-b")),
            )
        }
        val error = assertThrows(InsufficientLocalStock::class.java) {
            LocalFifoConsumePolicy.plan("company-a", "item-1", "good", 3, listOf(lot(1, 2, 1, "2026-01")))
        }
        assertEquals(2L, error.availableMilli)
        assertEquals(3L, error.requestedMilli)
    }

    @Test fun selectsOnlyRequestedProductAndOptionalLocationFromCompanySnapshot() {
        val plan = LocalFifoConsumePolicy.plan(
            "company-a", "item-1", "good", 1, locationId = "north",
            lots = listOf(
                lot(1, 1, 5, "2026-01").copy(locationId = "south"),
                lot(2, 1, 7, "2026-02").copy(productId = "item-2", locationId = "north"),
                lot(3, 1, 9, "2026-03").copy(locationId = "north"),
            ),
        )
        assertEquals(listOf(3L), plan.allocations.map { it.lotId })
        assertEquals(9L, plan.cogsPaise)
        assertEquals(listOf(1L, 1L, 0L), plan.remainingLots.sortedBy { it.lotId }.map { it.qtyRemainingMilli })
    }

    @Test fun zeroQuantityLotsKeepReturnProvenanceButDoNotAffectAvailability() {
        val plan = LocalFifoConsumePolicy.plan(
            "company-a", "item-1", "good", 1,
            listOf(lot(1, 0, 0, "2026-01"), lot(2, 1, 3, "2026-02")),
        )
        assertEquals(listOf(2L), plan.allocations.map { it.lotId })
        assertEquals(2, plan.remainingLots.size)
    }

    @Test fun pendingCostBlocksOnlyWhenConsumedUnlessThatLotHasOwnerOverride() {
        val pending = lot(2, 1_000, 0, "2026-02").copy(costPending = true)
        assertThrows(IllegalStateException::class.java) {
            LocalFifoConsumePolicy.plan(
                "company-a", "item-1", "good", 1_001,
                listOf(lot(1, 1_000, 100, "2026-01"), pending),
            )
        }

        val pricedLotOnly = LocalFifoConsumePolicy.plan(
            "company-a", "item-1", "good", 1_000,
            listOf(lot(1, 1_000, 100, "2026-01"), pending),
        )
        assertEquals(listOf(1L), pricedLotOnly.allocations.map { it.lotId })

        val approvedOverride = LocalFifoConsumePolicy.plan(
            "company-a", "item-1", "good", 1_001,
            lots = listOf(lot(1, 1_000, 100, "2026-01"), pending),
            allowedPendingSaleLotIds = setOf(2L),
        )
        assertEquals(listOf(1L, 2L), approvedOverride.allocations.map { it.lotId })
    }
}
