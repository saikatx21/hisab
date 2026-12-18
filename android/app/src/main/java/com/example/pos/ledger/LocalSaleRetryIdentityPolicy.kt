package com.example.pos.ledger

/** A local sale reference is idempotent only for identical content from its original posting device. */
data class LocalSaleRetryIdentity(
    val scope: String,
    val clientRef: String,
    val deviceId: String?,
    val businessDate: String,
    val totalPaise: Long,
    val paymentMode: String,
    val partyId: String?,
    val sourceJson: String,
    val calculationJson: String,
)

object LocalSaleRetryIdentityPolicy {
    fun isSameSale(existing: LocalSaleRetryIdentity, retry: LocalSaleRetryIdentity): Boolean =
        existing.scope == retry.scope &&
            existing.clientRef == retry.clientRef &&
            existing.deviceId != null && existing.deviceId == retry.deviceId &&
            existing.businessDate == retry.businessDate &&
            existing.totalPaise == retry.totalPaise &&
            existing.paymentMode == retry.paymentMode &&
            existing.partyId == retry.partyId &&
            existing.sourceJson == retry.sourceJson &&
            existing.calculationJson == retry.calculationJson
}
