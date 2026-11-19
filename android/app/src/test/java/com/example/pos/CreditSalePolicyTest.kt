package com.example.pos

import com.example.pos.payment.CreditSalePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CreditSalePolicyTest {
    @Test fun `only credit requires a customer`() {
        assertTrue(CreditSalePolicy.requiresCustomer("credit"))
        assertTrue(!CreditSalePolicy.requiresCustomer("cash"))
        assertTrue(!CreditSalePolicy.requiresCustomer("split"))
    }

    @Test fun `credit cannot charge without a positive customer`() {
        assertTrue(CreditSalePolicy.validateCustomer("credit", null) != null)
        assertTrue(CreditSalePolicy.validateCustomer("credit", 0) != null)
        assertTrue(CreditSalePolicy.validateCustomer("credit", -1) != null)
        assertNull(CreditSalePolicy.validateCustomer("credit", 7))
    }

    @Test fun `non-credit modes never carry stale party attribution`() {
        assertNull(CreditSalePolicy.partyIdForUpload("cash", 7))
        assertNull(CreditSalePolicy.partyIdForUpload("upi", 7))
        assertEquals(7, CreditSalePolicy.partyIdForUpload("credit", 7))
    }
}
