package com.example.pos

import com.example.pos.payment.CreditSalePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CreditSalePolicyTest {
    @Test fun onlyCreditRequiresCustomer() {
        assertTrue(CreditSalePolicy.requiresCustomer("credit"))
        assertTrue(!CreditSalePolicy.requiresCustomer("cash"))
        assertTrue(!CreditSalePolicy.requiresCustomer("split"))
    }

    @Test fun creditCannotChargeWithoutPositiveCustomer() {
        assertTrue(CreditSalePolicy.validateCustomer("credit", null) != null)
        assertTrue(CreditSalePolicy.validateCustomer("credit", 0) != null)
        assertTrue(CreditSalePolicy.validateCustomer("credit", -1) != null)
        assertNull(CreditSalePolicy.validateCustomer("credit", 7))
    }

    @Test fun nonCreditModesNeverCarryStaleAttribution() {
        assertNull(CreditSalePolicy.partyIdForUpload("cash", 7))
        assertNull(CreditSalePolicy.partyIdForUpload("upi", 7))
        assertEquals(7, CreditSalePolicy.partyIdForUpload("credit", 7))
    }

    @Test fun onlyPositiveCustomerIdsAreUploaded() {
        assertNull(CreditSalePolicy.partyIdForUpload("credit", null))
        assertNull(CreditSalePolicy.partyIdForUpload("credit", 0))
        assertNull(CreditSalePolicy.partyIdForUpload("credit", -2))
        assertEquals(19, CreditSalePolicy.partyIdForUpload("credit", 19))
    }
}
