package com.example.pos.ledger

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSaleRetryIdentityPolicyTest {
    @Test
    fun anExactRetryFromThePostingDeviceIsIdempotent() {
        val original = identity(deviceId = "a".repeat(64))

        assertTrue(LocalSaleRetryIdentityPolicy.isSameSale(original, original.copy()))
    }

    @Test
    fun aDifferentDeviceCannotClaimAnExistingLocalSaleReference() {
        val original = identity(deviceId = "a".repeat(64))

        assertFalse(LocalSaleRetryIdentityPolicy.isSameSale(original, original.copy(deviceId = "b".repeat(64))))
        assertFalse(LocalSaleRetryIdentityPolicy.isSameSale(original.copy(deviceId = null), original))
    }

    @Test
    fun changedSaleInputsAreNotAnIdempotentRetry() {
        val original = identity(deviceId = "a".repeat(64))

        assertFalse(LocalSaleRetryIdentityPolicy.isSameSale(original, original.copy(sourceJson = "{\"items\":[]}")))
        assertFalse(LocalSaleRetryIdentityPolicy.isSameSale(original, original.copy(calculationJson = "{\"total\":2}")))
        assertFalse(LocalSaleRetryIdentityPolicy.isSameSale(original, original.copy(totalPaise = 2)))
    }

    private fun identity(deviceId: String) = LocalSaleRetryIdentity(
        scope = "company-a",
        clientRef = "sale-1",
        deviceId = deviceId,
        businessDate = "2026-12-16",
        totalPaise = 100,
        paymentMode = "cash",
        partyId = null,
        sourceJson = "{\"items\":[{\"id\":\"p1\"}]}",
        calculationJson = "{\"total_paise\":100}",
    )
}
