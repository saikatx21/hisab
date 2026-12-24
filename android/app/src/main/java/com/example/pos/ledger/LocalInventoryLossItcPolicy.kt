package com.example.pos.ledger

import java.math.BigInteger

/** Pure, evidence-gated ITC decision for ordinary inventory losses and write-offs. */
object LocalInventoryLossItcPolicy {
    enum class ClaimStatus { CLAIMED, NOT_CLAIMED, UNKNOWN, DISPUTED }
    enum class Classification { COUNT_CORRECTION, DOCUMENTED_PHYSICAL_LOSS, UNRESOLVED_VARIANCE, NORMAL_WASTAGE }
    enum class Decision { NO_REVERSAL, REVERSE, HELD }

    data class Components(val cgst: Long = 0L, val sgst: Long = 0L, val igst: Long = 0L, val cess: Long = 0L) {
        operator fun plus(other: Components) = Components(
            Math.addExact(cgst, other.cgst), Math.addExact(sgst, other.sgst),
            Math.addExact(igst, other.igst), Math.addExact(cess, other.cess),
        )
        operator fun minus(other: Components) = Components(cgst - other.cgst, sgst - other.sgst, igst - other.igst, cess - other.cess)
        fun isZero() = cgst == 0L && sgst == 0L && igst == 0L && cess == 0L
    }

    data class Evidence(
        val companyId: String,
        val invoiceId: String,
        val invoiceLineId: String,
        val filedGstr3bPeriod: String?,
        val gstr3bFiledAt: String?,
        val gstr2bReference: String?,
        val itcLedgerReference: String?,
        val reviewer: String?,
        val reviewedAt: String?,
    )

    data class Request(
        val companyId: String,
        val sourceCompanyId: String,
        val invoiceId: String?,
        val invoiceLineId: String?,
        val claimStatus: ClaimStatus,
        val classification: Classification,
        val lineQuantityMilli: Long,
        val quantityReturnedMilli: Long,
        val quantityPreviouslyWrittenOffMilli: Long,
        val quantityLostMilli: Long,
        val claimedItcPaise: Components,
        val priorReversalsPaise: Components,
        val evidence: Evidence?,
    )

    data class Result(val decision: Decision, val reversalPaise: Components, val reason: String?)

    fun evaluate(request: Request): Result {
        require(request.companyId.isNotBlank() && request.sourceCompanyId == request.companyId) { "inventory loss source company mismatch" }
        require(request.lineQuantityMilli > 0L && request.quantityLostMilli > 0L) { "inventory loss quantities must be positive" }
        require(request.quantityReturnedMilli >= 0L && request.quantityPreviouslyWrittenOffMilli >= 0L) { "prior quantities cannot be negative" }
        val remainingQty = Math.subtractExact(
            Math.subtractExact(request.lineQuantityMilli, request.quantityReturnedMilli),
            request.quantityPreviouslyWrittenOffMilli,
        )
        require(remainingQty >= request.quantityLostMilli) { "inventory loss exceeds remaining source-line quantity" }
        val claimed = request.claimedItcPaise
        val prior = request.priorReversalsPaise
        require(listOf(claimed.cgst, claimed.sgst, claimed.igst, claimed.cess).all { it >= 0L }) { "ITC components cannot be negative" }
        require(listOf(prior.cgst, prior.sgst, prior.igst, prior.cess).all { it >= 0L }) { "prior reversals cannot be negative" }
        require(prior.cgst <= claimed.cgst && prior.sgst <= claimed.sgst && prior.igst <= claimed.igst && prior.cess <= claimed.cess) {
            "prior ITC reversal exceeds claimed line ITC"
        }

        if (request.classification == Classification.UNRESOLVED_VARIANCE || request.classification == Classification.NORMAL_WASTAGE) {
            return Result(Decision.HELD, Components(), "loss classification requires review")
        }
        if (request.classification == Classification.COUNT_CORRECTION) return Result(Decision.NO_REVERSAL, Components(), null)
        if (request.claimStatus == ClaimStatus.UNKNOWN || request.claimStatus == ClaimStatus.DISPUTED) {
            return Result(Decision.HELD, Components(), "ITC claim status is not proven")
        }
        if (request.invoiceId.isNullOrBlank() || request.invoiceLineId.isNullOrBlank()) {
            return Result(Decision.HELD, Components(), "source invoice and line evidence are required")
        }
        val evidence = request.evidence
        if (evidence == null || evidence.companyId != request.companyId || evidence.invoiceId != request.invoiceId ||
            evidence.invoiceLineId != request.invoiceLineId || evidence.filedGstr3bPeriod.isNullOrBlank() ||
            evidence.gstr3bFiledAt.isNullOrBlank() || (evidence.gstr2bReference.isNullOrBlank() && evidence.itcLedgerReference.isNullOrBlank()) ||
            evidence.reviewer.isNullOrBlank() || evidence.reviewedAt.isNullOrBlank()
        ) return Result(Decision.HELD, Components(), "filed-return and source-line evidence is incomplete")

        if (request.claimStatus == ClaimStatus.NOT_CLAIMED) return Result(Decision.NO_REVERSAL, Components(), null)
        val eligible = claimed - prior
        val lastQuantity = remainingQty == request.quantityLostMilli
        fun component(total: Long, alreadyReversed: Long): Long {
            val left = total - alreadyReversed
            if (lastQuantity) return left
            val denominator = BigInteger.valueOf(request.lineQuantityMilli)
            val rounded = (BigInteger.valueOf(total).multiply(BigInteger.valueOf(request.quantityLostMilli)) +
                denominator.add(BigInteger.ONE).divide(BigInteger.TWO)) / denominator
            return minOf(left, rounded.toLong())
        }
        val reversal = Components(
            component(claimed.cgst, prior.cgst), component(claimed.sgst, prior.sgst),
            component(claimed.igst, prior.igst), component(claimed.cess, prior.cess),
        )
        require(reversal.cgst <= eligible.cgst && reversal.sgst <= eligible.sgst && reversal.igst <= eligible.igst && reversal.cess <= eligible.cess)
        return Result(Decision.REVERSE, reversal, null)
    }
}
