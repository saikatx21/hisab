package com.example.pos.stock

import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.ledger.LocalJournalLine
import com.example.pos.ledger.LocalStockAdjustmentDraft
import com.example.pos.ledger.LocalStockAdjustmentPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LocalStockAdjustmentPolicyTest {
    @Test
    fun localStockOutOnlyAllowsCountCorrectionsUntilLossEvidenceIsIntegrated() {
        assertEquals(listOf("found", "recount_up", "production_in"), LocalStockAdjustmentPolicy.localReasonsFor(StockAdjustPolicy.Direction.IN))
        assertEquals(listOf("recount_down"), LocalStockAdjustmentPolicy.localReasonsFor(StockAdjustPolicy.Direction.OUT))
        assertNotNull(LocalStockAdjustmentPolicy.validateLocal(
            "company-a", "adjust-loss", "item-1", StockAdjustPolicy.Direction.OUT, 1_000, "shrinkage", null,
        ))
    }

    @Test
    fun localValidationRejectsInboundAndUnsupportedReasonAndRequiresWholeMilliUnits() {
        assertNull(LocalStockAdjustmentPolicy.validateLocal(
            "company-a", "adjust-1", "item-1", StockAdjustPolicy.Direction.OUT, 2_000, "recount_down", null,
        ))
        assertNull(LocalStockAdjustmentPolicy.validateLocal(
            "company-a", "adjust-1", "item-1", StockAdjustPolicy.Direction.IN, 2_000, "found", 250,
        ))
        assertEquals("inbound adjustment requires a positive safe-integer total cost in paise", LocalStockAdjustmentPolicy.validateLocal(
            "company-a", "adjust-1", "item-1", StockAdjustPolicy.Direction.IN, 2_000, "found", null,
        ))
        assertEquals("inbound adjustment requires a positive safe-integer total cost in paise", LocalStockAdjustmentPolicy.validateLocal(
            "company-a", "adjust-1", "item-1", StockAdjustPolicy.Direction.IN, 2_000, "found", 9_007_199_254_740_992L,
        ))
        assertEquals("inbound adjustment requires a positive safe-integer total cost in paise", LocalStockAdjustmentPolicy.validateLocal(
            "company-a", "adjust-1", "item-1", StockAdjustPolicy.Direction.IN, 2_000, "found", 0,
        ))
        for (reason in listOf("damage", "theft", "free_sample", "expiry")) {
            assertEquals("reason is not enabled for local posting", LocalStockAdjustmentPolicy.validateLocal(
                "company-a", "adjust-$reason", "item-1", StockAdjustPolicy.Direction.OUT, 2_000, reason, null,
            ))
        }
        assertEquals("quantity must be positive and within supported range", LocalStockAdjustmentPolicy.validateLocal(
            "company-a", "adjust-1", "item-1", StockAdjustPolicy.Direction.OUT, 0, "recount_down", null,
        ))
    }

    @Test
    fun localOutUsesExactFifoCostAndBalancedLedgerLines() {
        val draft = LocalStockAdjustmentDraft(
            scope = "company-a", clientRef = "adjust-1", productId = "item-1",
            quantityMilli = 1_500, reason = "recount_down", date = "2026-12-20",
            narration = "recount", actorUserId = 7, postedAtMillis = 100,
        )
        val plan = LocalStockAdjustmentPolicy.plan(
            draft,
            listOf(lot(1, 1_000, 1_001, "2026-01-01"), lot(2, 1_000, 2_000, "2026-01-02")),
            setOf("1200", "5100"),
        )
        assertEquals(2_001L, plan.costPaise)
        assertEquals(500L, plan.remainingLots.single { it.lotId == 2L }.qtyRemainingMilli)
        assertEquals(1_000L, plan.remainingLots.single { it.lotId == 2L }.costRemainingPaise)
        assertEquals(2_001L, plan.lines.single { it.accountCode == "5100" }.debitPaise)
        assertEquals(2_001L, plan.lines.single { it.accountCode == "1200" }.creditPaise)
    }

    @Test
    fun matchesWorkerCountCorrectionVoucherAndLotRemainderInExactPaise() {
        val plan = LocalStockAdjustmentPolicy.plan(
            LocalStockAdjustmentDraft(
                scope = "company-a", clientRef = "OUT", productId = "item-1",
                quantityMilli = 4_000, reason = "recount_down", date = "2026-04-11",
                narration = "", actorUserId = 1, postedAtMillis = 1,
            ),
            listOf(lot(1, 10_000, 5_000, "2026-04-10")),
            setOf("1200", "5100"),
        )
        assertEquals(2_000L, plan.costPaise)
        assertEquals(listOf(LocalJournalLine("5100", 2_000, 0), LocalJournalLine("1200", 0, 2_000)), plan.lines)
        assertEquals(6_000L, plan.remainingLots.single().qtyRemainingMilli)
        assertEquals(3_000L, plan.remainingLots.single().costRemainingPaise)
    }

    @Test
    fun inboundUsesSubmittedTotalCostAndAddsCompanyScopedFifoLot() {
        val draft = LocalStockAdjustmentDraft(
            scope = "company-a", clientRef = "IN", productId = "item-1", quantityMilli = 1_250,
            reason = "production_in", date = "2026-12-20", narration = "", actorUserId = 7,
            postedAtMillis = 100, direction = StockAdjustPolicy.Direction.IN, inputCostPaise = 2_501,
        )
        val plan = LocalStockAdjustmentPolicy.plan(
            draft,
            listOf(lot(1, 4_000, 8_000, "2026-01-01"), lot(1, 8_000, 16_000, "2026-01-01").copy(scope = "company-b")),
            setOf("1200", "3100"),
        )
        assertEquals(2_501L, plan.costPaise)
        assertEquals(listOf(LocalJournalLine("1200", 2_501, 0), LocalJournalLine("3100", 0, 2_501)), plan.lines)
        assertEquals("company-a", plan.inboundLot?.scope)
        assertEquals(2L, plan.inboundLot?.lotId)
        assertEquals(1_250L, plan.inboundLot?.qtyRemainingMilli)
        assertEquals(2_501L, plan.inboundLot?.costRemainingPaise)
        assertEquals(2, plan.remainingLots.size)
        assertEquals(8_000L, plan.remainingLots.single { it.scope == "company-b" }.qtyRemainingMilli)
    }

    private fun lot(id: Long, qty: Long, cost: Long, received: String) = LocalFifoLotEntity(
        scope = "company-a", lotId = id, productId = "item-1", locationId = null,
        qtyRemainingMilli = qty, costRemainingPaise = cost, receivedAt = received,
    )
}
