package com.example.pos

import com.example.pos.payment.PaymentAllocation
import com.example.pos.payment.parseAmountPaise
import com.example.pos.payment.validSplitPayments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentTest {
    @Test fun `amounts parse to exact paise without floating point`() {
        assertEquals(2000, parseAmountPaise("20.00"))
        assertEquals(5, parseAmountPaise("0.05"))
        assertNull(parseAmountPaise("20.001"))
        assertNull(parseAmountPaise("-1.00"))
    }

    @Test fun `split payments must equal the sale total and use unique modes`() {
        val payments = listOf(
            PaymentAllocation("cash", 2_000),
            PaymentAllocation("upi", 3_000),
        )
        assertTrue(validSplitPayments(payments, 5_000))
        assertFalse(validSplitPayments(payments, 4_999))
        assertFalse(
            validSplitPayments(
                listOf(PaymentAllocation("cash", 2_000), PaymentAllocation("cash", 3_000)),
                5_000,
            ),
        )
    }

    @Test fun `split payments reject unsupported or non-positive entries`() {
        assertFalse(validSplitPayments(listOf(PaymentAllocation("cheque", 5_000)), 5_000))
        assertFalse(validSplitPayments(listOf(PaymentAllocation("cash", 0)), 0))
    }
}
