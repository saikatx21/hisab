package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalInventoryLossItcPolicyTest {
    private val evidence = LocalInventoryLossItcPolicy.Evidence(
        companyId = "company-a", invoiceId = "invoice-1", invoiceLineId = "line-1",
        filedGstr3bPeriod = "2026-12", gstr3bFiledAt = "2026-12-20",
        gstr2bReference = "2B-1", itcLedgerReference = null, reviewer = "reviewer-1", reviewedAt = "2026-12-21",
    )

    private fun request(
        status: LocalInventoryLossItcPolicy.ClaimStatus = LocalInventoryLossItcPolicy.ClaimStatus.CLAIMED,
        classification: LocalInventoryLossItcPolicy.Classification = LocalInventoryLossItcPolicy.Classification.DOCUMENTED_PHYSICAL_LOSS,
        lineQty: Long = 10_000L,
        lostQty: Long = 3_000L,
        returnedQty: Long = 0L,
        previousWriteoffQty: Long = 0L,
        claimed: LocalInventoryLossItcPolicy.Components = LocalInventoryLossItcPolicy.Components(101, 202, 303, 7),
        prior: LocalInventoryLossItcPolicy.Components = LocalInventoryLossItcPolicy.Components(),
        proof: LocalInventoryLossItcPolicy.Evidence? = evidence,
    ) = LocalInventoryLossItcPolicy.Request(
        companyId = "company-a", sourceCompanyId = "company-a", invoiceId = "invoice-1", invoiceLineId = "line-1",
        claimStatus = status, classification = classification, lineQuantityMilli = lineQty,
        quantityReturnedMilli = returnedQty, quantityPreviouslyWrittenOffMilli = previousWriteoffQty,
        quantityLostMilli = lostQty, claimedItcPaise = claimed, priorReversalsPaise = prior, evidence = proof,
    )

    @Test fun claimedPhysicalLossReversesEachComponentFromProvenLineItc() {
        val result = LocalInventoryLossItcPolicy.evaluate(request())
        assertEquals(LocalInventoryLossItcPolicy.Decision.REVERSE, result.decision)
        assertEquals(LocalInventoryLossItcPolicy.Components(30, 61, 91, 2), result.reversalPaise)
    }

    @Test fun notClaimedRecordsNoReversal() {
        val result = LocalInventoryLossItcPolicy.evaluate(request(status = LocalInventoryLossItcPolicy.ClaimStatus.NOT_CLAIMED))
        assertEquals(LocalInventoryLossItcPolicy.Decision.NO_REVERSAL, result.decision)
        assertEquals(LocalInventoryLossItcPolicy.Components(), result.reversalPaise)
    }

    @Test fun unknownDisputedLegacyAndUnresolvedCategoriesAreHeld() {
        val unknown = LocalInventoryLossItcPolicy.evaluate(request(status = LocalInventoryLossItcPolicy.ClaimStatus.UNKNOWN))
        val disputed = LocalInventoryLossItcPolicy.evaluate(request(status = LocalInventoryLossItcPolicy.ClaimStatus.DISPUTED))
        val legacy = LocalInventoryLossItcPolicy.evaluate(request(proof = null))
        val unresolved = LocalInventoryLossItcPolicy.evaluate(request(classification = LocalInventoryLossItcPolicy.Classification.UNRESOLVED_VARIANCE))
        val wastage = LocalInventoryLossItcPolicy.evaluate(request(classification = LocalInventoryLossItcPolicy.Classification.NORMAL_WASTAGE))
        listOf(unknown, disputed, legacy, unresolved, wastage).forEach {
            assertEquals(LocalInventoryLossItcPolicy.Decision.HELD, it.decision)
            assertEquals(LocalInventoryLossItcPolicy.Components(), it.reversalPaise)
        }
    }

    @Test fun lastRemainingQuantityTakesExactComponentRemainder() {
        val result = LocalInventoryLossItcPolicy.evaluate(
            request(lineQty = 3_000, lostQty = 1_000, returnedQty = 1_000, previousWriteoffQty = 1_000,
                claimed = LocalInventoryLossItcPolicy.Components(10, 8, 0, 1),
                prior = LocalInventoryLossItcPolicy.Components(6, 5, 0, 0)),
        )
        assertEquals(LocalInventoryLossItcPolicy.Components(4, 3, 0, 1), result.reversalPaise)
    }

    @Test fun cumulativeReversalIsCappedAtRemainingClaimedLineItc() {
        val result = LocalInventoryLossItcPolicy.evaluate(
            request(lineQty = 10_000, lostQty = 9_000,
                claimed = LocalInventoryLossItcPolicy.Components(10, 10, 10, 10),
                prior = LocalInventoryLossItcPolicy.Components(9, 8, 7, 6)),
        )
        assertEquals(LocalInventoryLossItcPolicy.Components(1, 2, 3, 4), result.reversalPaise)
    }

    @Test fun evidenceAndCompanyMustMatchTheSourceIdentity() {
        val wrongLine = evidence.copy(invoiceLineId = "other-line")
        assertEquals(LocalInventoryLossItcPolicy.Decision.HELD, LocalInventoryLossItcPolicy.evaluate(request(proof = wrongLine)).decision)
        assertThrows(IllegalArgumentException::class.java) {
            LocalInventoryLossItcPolicy.evaluate(request().copy(sourceCompanyId = "company-b"))
        }
    }

    @Test fun countCorrectionNeverReverses() {
        val result = LocalInventoryLossItcPolicy.evaluate(request(classification = LocalInventoryLossItcPolicy.Classification.COUNT_CORRECTION))
        assertEquals(LocalInventoryLossItcPolicy.Decision.NO_REVERSAL, result.decision)
    }
}
