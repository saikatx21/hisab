package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalCreditNoteFifoReturnPolicyTest {
    @Test
    fun returnsMostRecentlyConsumedAllocationFirstAndConservesCost() {
        val plan = LocalCreditNoteFifoReturnPolicy.plan(
            saleAllocations = listOf(
                LocalCreditNoteSaleAllocation(0, 10L, 600L, 600L),
                LocalCreditNoteSaleAllocation(1, 20L, 400L, 800L),
            ),
            previousReturns = emptyList(),
            requestedQtyMilli = 700L,
        )

        assertEquals(
            listOf(
                LocalCreditNoteReturnAllocation(1, 20L, 400L, 800L),
                LocalCreditNoteReturnAllocation(0, 10L, 300L, 300L),
            ),
            plan.allocations,
        )
        assertEquals(1_100L, plan.costPaise)
    }

    @Test
    fun laterPartialReturnConsumesOnlyRemainingQuantityAndCost() {
        val original = listOf(LocalCreditNoteSaleAllocation(0, 10L, 3L, 2L))
        val first = LocalCreditNoteFifoReturnPolicy.plan(original, emptyList(), 1L)
        val second = LocalCreditNoteFifoReturnPolicy.plan(original, first.allocations, 2L)

        assertEquals(1L, first.costPaise)
        assertEquals(1L, second.costPaise)
        assertEquals(2L, second.allocations.single().qtyMilli)
        assertEquals(1L, second.allocations.single().costPaise)
    }

    @Test
    fun shuffledAllocationsAreConsumedByDescendingAllocationNumber() {
        val plan = LocalCreditNoteFifoReturnPolicy.plan(
            saleAllocations = listOf(
                LocalCreditNoteSaleAllocation(2, 30L, 5L, 50L),
                LocalCreditNoteSaleAllocation(0, 10L, 5L, 10L),
                LocalCreditNoteSaleAllocation(1, 20L, 5L, 30L),
            ),
            previousReturns = emptyList(),
            requestedQtyMilli = 7L,
        )

        assertEquals(
            listOf(
                LocalCreditNoteReturnAllocation(2, 30L, 5L, 50L),
                LocalCreditNoteReturnAllocation(1, 20L, 2L, 12L),
            ),
            plan.allocations,
        )
        assertEquals(62L, plan.costPaise)
    }

    @Test
    fun fullTakeAllowsMaxSafeCostAndZeroCostLargeQuantity() {
        val maxSafe = 9_007_199_254_740_991L
        val maxCostPlan = LocalCreditNoteFifoReturnPolicy.plan(
            listOf(LocalCreditNoteSaleAllocation(0, 10L, 1L, maxSafe)),
            emptyList(),
            1L,
        )
        val zeroCostPlan = LocalCreditNoteFifoReturnPolicy.plan(
            listOf(LocalCreditNoteSaleAllocation(0, 10L, maxSafe, 0L)),
            emptyList(),
            maxSafe,
        )

        assertEquals(maxSafe, maxCostPlan.costPaise)
        assertEquals(maxSafe, zeroCostPlan.allocations.single().qtyMilli)
        assertEquals(0L, zeroCostPlan.costPaise)
    }

    @Test
    fun rejectsUnsafePartialCostArithmeticAndInvalidPriorAllocationState() {
        val maxSafe = 9_007_199_254_740_991L
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNoteFifoReturnPolicy.plan(
                listOf(LocalCreditNoteSaleAllocation(0, 10L, 2L, maxSafe)),
                emptyList(),
                1L,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNoteFifoReturnPolicy.plan(
                listOf(LocalCreditNoteSaleAllocation(0, 10L, 2L, 10L)),
                listOf(LocalCreditNoteReturnAllocation(0, 11L, 1L, 5L)),
                1L,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNoteFifoReturnPolicy.plan(
                listOf(LocalCreditNoteSaleAllocation(0, 10L, 2L, 10L)),
                listOf(LocalCreditNoteReturnAllocation(0, 10L, 1L, 11L)),
                1L,
            )
        }
    }

    @Test
    fun rejectsOverReturnAndInvalidPriorAllocationState() {
        val original = listOf(LocalCreditNoteSaleAllocation(0, 10L, 1_000L, 500L))
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNoteFifoReturnPolicy.plan(original, emptyList(), 1_001L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNoteFifoReturnPolicy.plan(
                original,
                listOf(LocalCreditNoteReturnAllocation(0, 10L, 1_001L, 500L)),
                1L,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalCreditNoteFifoReturnPolicy.plan(original, emptyList(), 0L)
        }
    }
}
