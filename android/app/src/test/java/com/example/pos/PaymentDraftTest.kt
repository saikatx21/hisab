package com.example.pos

import com.example.pos.payment.PaymentAllocation
import com.example.pos.payment.PaymentDraft
import com.example.pos.payment.PaymentDraftSnapshot
import com.example.pos.payment.paymentDraftSnapshot
import com.example.pos.payment.restorePaymentDraft
import com.example.pos.payment.validSplitPayments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentDraftTest {
    @Test fun `confirmed cash and upi split round trips with exact odd paise`() {
        val payments = listOf(
            PaymentAllocation("cash", 2_001),
            PaymentAllocation("upi", 3_002),
        )
        val snapshot = paymentDraftSnapshot("split", payments)

        assertEquals(
            PaymentDraftSnapshot("split", listOf("cash", "upi"), listOf(2_001, 3_002)),
            snapshot,
        )
        val restored = restorePaymentDraft(
            snapshot.selectedMode,
            snapshot.paymentModes,
            snapshot.amountsPaise,
            5_003,
        )

        assertEquals(PaymentDraft("split", payments), restored)
        assertTrue(validSplitPayments(restored.payments, 5_003))
    }

    @Test fun `round trip preserves mode order at the maximum int total`() {
        val payments = listOf(
            PaymentAllocation("upi", Int.MAX_VALUE - 1),
            PaymentAllocation("cash", 1),
        )
        val snapshot = paymentDraftSnapshot("split", payments)

        assertEquals(
            PaymentDraftSnapshot(
                "split",
                listOf("upi", "cash"),
                listOf(Int.MAX_VALUE - 1, 1),
            ),
            snapshot,
        )
        val restored = restorePaymentDraft(
            snapshot.selectedMode,
            snapshot.paymentModes,
            snapshot.amountsPaise,
            Int.MAX_VALUE,
        )

        assertEquals(PaymentDraft("split", payments), restored)
        assertTrue(validSplitPayments(restored.payments, Int.MAX_VALUE))
    }

    @Test fun `split restoration retains a single allocation accepted by the validator`() {
        val payments = listOf(PaymentAllocation("cash", 1))
        assertTrue(validSplitPayments(payments, 1))

        val restored = restorePaymentDraft("split", listOf("cash"), listOf(1), 1)

        assertEquals(PaymentDraft("split", payments), restored)
        assertTrue(validSplitPayments(restored.payments, 1))
    }

    @Test fun `snapshot values survive mutation of the original payment list`() {
        val payments = mutableListOf(
            PaymentAllocation("cash", 2_001),
            PaymentAllocation("upi", 3_002),
        )
        val confirmedPayments = payments.toList()
        val snapshot = paymentDraftSnapshot("split", payments)

        payments.clear()
        payments.add(PaymentAllocation("credit", 9_999))

        assertEquals(
            PaymentDraftSnapshot("split", listOf("cash", "upi"), listOf(2_001, 3_002)),
            snapshot,
        )
        val restored = restorePaymentDraft(
            snapshot.selectedMode,
            snapshot.paymentModes,
            snapshot.amountsPaise,
            5_003,
        )

        assertEquals(PaymentDraft("split", confirmedPayments), restored)
        assertTrue(validSplitPayments(restored.payments, 5_003))
    }

    @Test fun `split restoration rejects duplicate and unsupported allocation modes`() {
        for (modes in listOf(
            listOf("cash", "cash"),
            listOf("cash", "crypto"),
            listOf("cash", "split"),
        )) {
            assertInvalidSplitDraft(modes, listOf(2_001, 3_002), 5_003)
        }
    }

    @Test fun `split restoration rejects zero and negative entries even when totals match`() {
        for (amounts in listOf(listOf(0, 5_003), listOf(-1, 5_004))) {
            assertInvalidSplitDraft(listOf("cash", "upi"), amounts, 5_003)
        }
    }

    @Test fun `split restoration rejects unequal array lengths in either direction`() {
        assertInvalidSplitDraft(listOf("cash", "upi"), listOf(5_003), 5_003)
        assertInvalidSplitDraft(listOf("cash"), listOf(5_003, 1), 5_003)
    }

    @Test fun `split restoration rejects missing or empty arrays without switching to cash`() {
        assertInvalidSplitDraft(null, null, 5_003)
        assertInvalidSplitDraft(null, listOf(2_001, 3_002), 5_003)
        assertInvalidSplitDraft(listOf("cash", "upi"), null, 5_003)
        assertInvalidSplitDraft(emptyList(), emptyList(), 5_003)
        assertInvalidSplitDraft(emptyList(), listOf(5_003), 5_003)
        assertInvalidSplitDraft(listOf("cash"), emptyList(), 5_003)
    }

    @Test fun `split restoration rejects changed or non-positive cart totals`() {
        for (totalPaise in listOf(5_002, 5_004, 0, -1)) {
            assertInvalidSplitDraft(
                listOf("cash", "upi"),
                listOf(2_001, 3_002),
                totalPaise,
            )
        }
    }

    @Test fun `split restoration rejects an overflowing sum that wraps to the cart total`() {
        // These positive amounts wrap to 1 with an Int sum, but do not settle 1 paise.
        assertInvalidSplitDraft(
            listOf("cash", "upi", "card"),
            listOf(Int.MAX_VALUE, Int.MAX_VALUE, 3),
            1,
        )
    }

    @Test fun `all supported single modes restore unchanged and discard split allocations`() {
        for (mode in listOf("cash", "upi", "card", "bank", "credit", "cheque")) {
            val expected = PaymentDraft(mode, emptyList())

            assertEquals(
                mode,
                expected,
                restorePaymentDraft(mode, null, null, 5_003),
            )
            assertEquals(
                mode,
                expected,
                restorePaymentDraft(
                    mode,
                    listOf("cash", "upi"),
                    listOf(2_001, 3_002),
                    5_003,
                ),
            )
        }
    }

    @Test fun `legacy missing saved state restores cash with no split allocations`() {
        assertEquals(
            PaymentDraft("cash", emptyList()),
            restorePaymentDraft(null, null, null, 5_003),
        )
    }

    @Test fun `null or unknown selection falls back to cash despite saved allocations`() {
        for (mode in listOf(null, "", "SPLIT", "crypto")) {
            assertEquals(
                "saved mode=$mode",
                PaymentDraft("cash", emptyList()),
                restorePaymentDraft(
                    mode,
                    listOf("cash", "upi"),
                    listOf(2_001, 3_002),
                    5_003,
                ),
            )
        }
    }

    private fun assertInvalidSplitDraft(
        paymentModes: List<String>?,
        amountsPaise: List<Int>?,
        totalPaise: Int,
    ) {
        val restored = restorePaymentDraft("split", paymentModes, amountsPaise, totalPaise)
        val context = "modes=$paymentModes amounts=$amountsPaise total=$totalPaise"

        assertEquals(context, "split", restored.selectedMode)
        assertTrue(context, restored.payments.isEmpty())
        assertFalse(context, validSplitPayments(restored.payments, totalPaise))
    }
    @Test fun chequeSplitAllocationSurvivesRotationSnapshot() {
        val payments = listOf(
            PaymentAllocation("cash", 2_001),
            PaymentAllocation("cheque", 3_002),
        )
        val snapshot = paymentDraftSnapshot("split", payments)
        val restored = restorePaymentDraft(
            snapshot.selectedMode,
            snapshot.paymentModes,
            snapshot.amountsPaise,
            5_003,
        )

        assertEquals(PaymentDraft("split", payments), restored)
        assertTrue(validSplitPayments(restored.payments, 5_003))
    }

}
