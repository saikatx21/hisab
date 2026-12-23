package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalGrnCostPolicyTest {
    @Test
    fun approvedPoHasPriorityAndOverReceiptNeedsExplicitApproval() {
        val resolution = LocalGrnCostPolicy.resolve(
            approvedPo = LocalGrnCostPolicy.Candidate(12_345),
            poQuantityWithinOrder = true,
            ownerApprovedOverReceipt = false,
            deliveryDocument = LocalGrnCostPolicy.Candidate(20_000, ownerApproved = true),
            lastApprovedInvoice = LocalGrnCostPolicy.Candidate(30_000, ownerApproved = true),
            ownerApprovedPending = false,
        )
        assertEquals(LocalGrnCostPolicy.Source.APPROVED_PO, resolution.source)
        assertEquals(12_345L, resolution.unitCostPaise)
        assertFalse(resolution.saleBlocked)

        val overReceipt = LocalGrnCostPolicy.resolve(
            approvedPo = LocalGrnCostPolicy.Candidate(12_345),
            poQuantityWithinOrder = false,
            ownerApprovedOverReceipt = true,
            deliveryDocument = null,
            lastApprovedInvoice = null,
            ownerApprovedPending = false,
        )
        assertEquals(LocalGrnCostPolicy.Source.APPROVED_PO, overReceipt.source)
    }

    @Test
    fun deliveryAndEstimatedInvoiceNeedOwnerApprovalAndFollowPrecedence() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalGrnCostPolicy.resolve(
                approvedPo = LocalGrnCostPolicy.Candidate(1_000),
                poQuantityWithinOrder = false,
                ownerApprovedOverReceipt = false,
                deliveryDocument = LocalGrnCostPolicy.Candidate(2_000, ownerApproved = true),
                lastApprovedInvoice = null,
                ownerApprovedPending = true,
            )
        }
        val delivery = LocalGrnCostPolicy.resolve(
            approvedPo = null,
            poQuantityWithinOrder = false,
            ownerApprovedOverReceipt = false,
            deliveryDocument = LocalGrnCostPolicy.Candidate(2_500, ownerApproved = true),
            lastApprovedInvoice = LocalGrnCostPolicy.Candidate(1_000, ownerApproved = true),
            ownerApprovedPending = false,
        )
        assertEquals(LocalGrnCostPolicy.Source.DELIVERY_DOCUMENT, delivery.source)
        assertFalse(delivery.estimated)

        val invoice = LocalGrnCostPolicy.resolve(
            approvedPo = null,
            poQuantityWithinOrder = false,
            ownerApprovedOverReceipt = false,
            deliveryDocument = LocalGrnCostPolicy.Candidate(2_500, ownerApproved = false),
            lastApprovedInvoice = LocalGrnCostPolicy.Candidate(1_000, ownerApproved = true),
            ownerApprovedPending = false,
        )
        assertEquals(LocalGrnCostPolicy.Source.LAST_APPROVED_INVOICE, invoice.source)
        assertTrue(invoice.estimated)
    }

    @Test
    fun pendingCostIsZeroAndExplicitlySaleBlocked() {
        val pending = LocalGrnCostPolicy.resolve(
            approvedPo = null,
            poQuantityWithinOrder = false,
            ownerApprovedOverReceipt = false,
            deliveryDocument = null,
            lastApprovedInvoice = null,
            ownerApprovedPending = true,
        )
        assertEquals(0L, pending.unitCostPaise)
        assertEquals(LocalGrnCostPolicy.Source.COST_PENDING, pending.source)
        assertTrue(pending.costPending)
        assertTrue(pending.saleBlocked)
        assertThrows(IllegalArgumentException::class.java) {
            LocalGrnCostPolicy.resolve(null, false, false, null, null, false)
        }
    }

    @Test
    fun costUsesHalfUpIntegerMilliRoundingAndRejectsUnsafeValues() {
        assertEquals(1_234L, LocalGrnCostPolicy.totalCostPaise(1_234, 1_000))
        assertEquals(2L, LocalGrnCostPolicy.totalCostPaise(1, 1_500))
        assertEquals(1L, LocalGrnCostPolicy.totalCostPaise(1, 500))
        assertThrows(IllegalArgumentException::class.java) {
            LocalGrnCostPolicy.totalCostPaise(1, 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalGrnCostPolicy.totalCostPaise(9_007_199_254_740_991L, 100_000_000)
        }
    }
}
