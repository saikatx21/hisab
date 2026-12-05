package com.example.pos

import com.example.pos.party.PartyTransactionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyTransactionPolicyTest {
    @Test fun `rupee input becomes exact integer paise`() {
        assertEquals(1, PartyTransactionPolicy.amountToPaise("0.01"))
        assertEquals(12505, PartyTransactionPolicy.amountToPaise("125.05"))
        assertNull(PartyTransactionPolicy.amountToPaise("12.345"))
        assertNull(PartyTransactionPolicy.amountToPaise("0"))
    }

    @Test fun `transaction validation accepts receipt and payment`() {
        assertNull(PartyTransactionPolicy.validate(
            PartyTransactionPolicy.Kind.RECEIPT, "100.00", "2026-10-22", "Cash received",
        ))
        assertNull(PartyTransactionPolicy.validate(
            PartyTransactionPolicy.Kind.PAYMENT, "100.00", "2026-10-22", "Supplier paid",
        ))
    }

    @Test fun `transaction validation rejects invalid values`() {
        assertTrue(PartyTransactionPolicy.validate(
            PartyTransactionPolicy.Kind.RECEIPT, "0", "2026-10-22", "",
        ) != null)
        assertTrue(PartyTransactionPolicy.validate(
            PartyTransactionPolicy.Kind.RECEIPT, "10", "2026-02-31", "",
        ) != null)
        assertTrue(PartyTransactionPolicy.validate(
            PartyTransactionPolicy.Kind.RECEIPT, "10", "2026-10-22", "x".repeat(501),
        ) != null)
    }

    @Test fun `body keeps mode date narration and stable client reference`() {
        val body = PartyTransactionPolicy.requestBody(
            PartyTransactionPolicy.Kind.RECEIPT,
            PartyTransactionPolicy.Mode.UPI,
            12345,
            "2026-10-22",
            "fixed-ref",
            "Paid \"today\"",
        )
        assertTrue(body.contains("\"mode\":\"upi\""))
        assertTrue(body.contains("\"amount_paise\":12345"))
        assertTrue(body.contains("\"client_ref\":\"fixed-ref\""))
        assertTrue(body.contains("Paid \\\"today\\\""))
    }

    @Test fun `paise formatting preserves sign and cents`() {
        assertEquals("₹ 0.01", PartyTransactionPolicy.formatPaise(1))
        assertEquals("₹ 125.05", PartyTransactionPolicy.formatPaise(12505))
        assertEquals("-₹ 5.00", PartyTransactionPolicy.formatPaise(-500))
    }
}
