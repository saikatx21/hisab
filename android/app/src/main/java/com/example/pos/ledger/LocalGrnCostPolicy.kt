package com.example.pos.ledger

import java.math.BigInteger

/** Integer-only receipt-time costing rules shared with Worker G1. */
object LocalGrnCostPolicy {
    enum class Source { APPROVED_PO, DELIVERY_DOCUMENT, LAST_APPROVED_INVOICE, COST_PENDING }

    data class Candidate(
        val unitCostPaise: Long,
        val ownerApproved: Boolean = false,
    )

    data class Resolution(
        val unitCostPaise: Long,
        val source: Source,
        val estimated: Boolean,
        val costPending: Boolean,
    ) {
        val saleBlocked: Boolean get() = costPending
    }

    fun resolve(
        approvedPo: Candidate?,
        poQuantityWithinOrder: Boolean,
        ownerApprovedOverReceipt: Boolean,
        deliveryDocument: Candidate?,
        lastApprovedInvoice: Candidate?,
        ownerApprovedPending: Boolean,
    ): Resolution {
        listOfNotNull(approvedPo, deliveryDocument, lastApprovedInvoice).forEach {
            require(it.unitCostPaise in 0..MAX_SAFE_INTEGER) { "GRN unit cost must be a non-negative safe integer in paise" }
        }
        require(approvedPo == null || poQuantityWithinOrder || ownerApprovedOverReceipt) {
            "PO over-receipt requires explicit owner approval"
        }
        approvedPo?.takeIf { poQuantityWithinOrder || ownerApprovedOverReceipt }?.let {
            return Resolution(it.unitCostPaise, Source.APPROVED_PO, estimated = false, costPending = false)
        }
        deliveryDocument?.takeIf { it.ownerApproved }?.let {
            return Resolution(it.unitCostPaise, Source.DELIVERY_DOCUMENT, estimated = false, costPending = false)
        }
        lastApprovedInvoice?.takeIf { it.ownerApproved }?.let {
            return Resolution(it.unitCostPaise, Source.LAST_APPROVED_INVOICE, estimated = true, costPending = false)
        }
        require(ownerApprovedPending) { "Cost-pending receipt requires owner approval" }
        return Resolution(0L, Source.COST_PENDING, estimated = false, costPending = true)
    }

    /** Half-up paise rounding for a paise-per-whole-unit cost and milli quantity. */
    fun totalCostPaise(unitCostPaise: Long, quantityMilli: Long): Long {
        require(unitCostPaise in 0..MAX_SAFE_INTEGER) { "GRN unit cost is outside the supported range" }
        require(quantityMilli in 1..MAX_QUANTITY_MILLI) { "GRN quantity must be positive safe milli-units" }
        val thousand = BigInteger.valueOf(THOUSAND)
        val rounded = (BigInteger.valueOf(unitCostPaise).multiply(BigInteger.valueOf(quantityMilli)) +
            BigInteger.valueOf(THOUSAND / TWO)) / thousand
        require(rounded <= BigInteger.valueOf(MAX_SAFE_INTEGER)) { "GRN line cost exceeds the safe integer paise range" }
        return rounded.toLong()
    }

    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
    private const val MAX_QUANTITY_MILLI = 100_000_000L
    private const val THOUSAND = 1_000L
    private const val TWO = 2L
}
