package com.example.pos

import com.example.pos.payment.PaymentAllocation
import com.example.pos.payment.evaluateSplitPaymentAmounts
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
        assertFalse(validSplitPayments(listOf(PaymentAllocation("crypto", 5_000)), 5_000))
        assertTrue(validSplitPayments(listOf(PaymentAllocation("cheque", 5_000)), 5_000))
        assertFalse(validSplitPayments(listOf(PaymentAllocation("cash", 0)), 0))
    }

    @Test fun `split editor preserves exact entries and reports remaining amount`() {
        val result = evaluateSplitPaymentAmounts(
            listOf("cash" to "20.00", "upi" to "5.05", "card" to ""),
            totalPaise = 3_000,
        )

        assertEquals(
            listOf(PaymentAllocation("cash", 2_000), PaymentAllocation("upi", 505)),
            result.payments,
        )
        assertEquals(2_505L, result.allocatedPaise)
        assertEquals(495L, result.remainingPaise)
        assertFalse(result.isExact)
    }

    @Test fun `split editor reports invalid mode without discarding prior valid fields`() {
        val result = evaluateSplitPaymentAmounts(
            listOf("cash" to "20.00", "upi" to "not money"),
            totalPaise = 2_000,
        )

        assertEquals("upi", result.invalidMode)
        assertEquals(listOf(PaymentAllocation("cash", 2_000)), result.payments)
        assertEquals(0L, result.remainingPaise)
        assertFalse(result.isExact)
    }

    @Test fun `split editor reports over allocation in paise`() {
        val result = evaluateSplitPaymentAmounts(
            listOf("cash" to "20.01", "upi" to "0.01"),
            totalPaise = 2_000,
        )

        assertEquals(-2L, result.remainingPaise)
        assertFalse(result.isExact)
    }
    @Test fun chequeSplitAllocationUsesExactPaise() {
        val result = evaluateSplitPaymentAmounts(
            listOf("cash" to "12.34", "cheque" to "7.66"),
            totalPaise = 2_000,
        )

        assertTrue(result.isExact)
        assertEquals(
            listOf(PaymentAllocation("cash", 1_234), PaymentAllocation("cheque", 766)),
            result.payments,
        )
    }

}
