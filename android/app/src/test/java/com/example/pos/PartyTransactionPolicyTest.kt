package com.example.pos

import com.example.pos.party.PartyTransactionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun `cheque party transaction includes validated instrument details`() {
        val cheque = PartyTransactionPolicy.chequeDetails("00123456", "2026-10-22", "State Bank")
        assertEquals("00123456", cheque?.instrumentNumber)
        assertEquals("State Bank", cheque?.bankName)
        assertNull(PartyTransactionPolicy.chequeDetails("12A", "2026-10-22", "State Bank"))
        assertNull(PartyTransactionPolicy.chequeDetails("12", "2026-02-31", "State Bank"))
        assertNull(PartyTransactionPolicy.chequeDetails("12", "2026-10-22", ""))

        val body = PartyTransactionPolicy.requestBody(
            PartyTransactionPolicy.Kind.RECEIPT,
            PartyTransactionPolicy.Mode.CHEQUE,
            12345,
            "2026-10-22",
            "fixed-ref",
            "Cheque received",
            cheque,
        )
        assertTrue(body.contains("\"mode\":\"cheque\""))
        assertTrue(body.contains("\"instrument_number\":\"00123456\""))
        assertTrue(body.contains("\"instrument_date\":\"2026-10-22\""))
        assertTrue(body.contains("\"bank_name\":\"State Bank\""))

        val quotedBank = PartyTransactionPolicy.chequeDetails("99", "2026-10-22", "Bank \"A\" \\ Branch")
        val escapedBody = PartyTransactionPolicy.requestBody(
            PartyTransactionPolicy.Kind.PAYMENT,
            PartyTransactionPolicy.Mode.CHEQUE,
            100,
            "2026-10-22",
            "second-ref",
            "Issued",
            quotedBank,
        )
        assertTrue(escapedBody.contains("Bank \\\"A\\\" \\\\ Branch"))
        val bankBody = PartyTransactionPolicy.requestBody(
            PartyTransactionPolicy.Kind.PAYMENT,
            PartyTransactionPolicy.Mode.BANK,
            100,
            "2026-10-22",
            "third-ref",
            "Transfer",
            cheque,
        )
        assertTrue(!bankBody.contains("\"cheque\""))
    }

    @Test fun `paise formatting preserves sign and cents`() {
        assertEquals("₹ 0.01", PartyTransactionPolicy.formatPaise(1))
        assertEquals("₹ 125.05", PartyTransactionPolicy.formatPaise(12505))
        assertEquals("-₹ 5.00", PartyTransactionPolicy.formatPaise(-500))
    }

    @Test fun `FIFO proposal sorts oldest first and leaves excess on account`() {
        val documents = listOf(
            PartyTransactionPolicy.OpenDocument("new", "2026-04-02", 250),
            PartyTransactionPolicy.OpenDocument("old", "2026-04-01", 100),
        )
        assertEquals(
            listOf(
                PartyTransactionPolicy.InvoiceAllocation("old", 100),
                PartyTransactionPolicy.InvoiceAllocation("new", 150),
            ),
            PartyTransactionPolicy.fifoProposal(250, documents),
        )
    }

    @Test fun `manual allocation validation rejects overpayment and unknown documents`() {
        val documents = listOf(PartyTransactionPolicy.OpenDocument("INV-1", "2026-04-01", 300))
        assertTrue(PartyTransactionPolicy.validAllocations(
            500, documents, listOf(PartyTransactionPolicy.InvoiceAllocation("INV-1", 250)),
        ))
        assertFalse(PartyTransactionPolicy.validAllocations(
            500, documents, listOf(PartyTransactionPolicy.InvoiceAllocation("INV-1", 301)),
        ))
        assertFalse(PartyTransactionPolicy.validAllocations(
            500, documents, listOf(PartyTransactionPolicy.InvoiceAllocation("OTHER", 100)),
        ))
    }

    @Test fun `request body includes confirmed allocations and preserves on-account remainder`() {
        val body = PartyTransactionPolicy.requestBody(
            PartyTransactionPolicy.Kind.RECEIPT,
            PartyTransactionPolicy.Mode.BANK,
            500,
            "2026-10-22",
            "fixed-ref",
            "Partly applied",
            allocations = listOf(PartyTransactionPolicy.InvoiceAllocation("INV-1", 300)),
        )
        assertTrue(body.contains("\"allocations\":[{\"document_ref\":\"INV-1\",\"amount_paise\":300}]"))
    }

    @Test fun `settlement discount is sent and requires full allocated invoices`() {
        val documents = listOf(
            PartyTransactionPolicy.OpenDocument("INV-1", "2026-04-01", 300),
            PartyTransactionPolicy.OpenDocument("INV-2", "2026-04-02", 200),
        )
        val full = listOf(
            PartyTransactionPolicy.InvoiceAllocation("INV-1", 300),
            PartyTransactionPolicy.InvoiceAllocation("INV-2", 200),
        )
        assertTrue(PartyTransactionPolicy.validFullSettlement(500, documents, full))
        assertFalse(PartyTransactionPolicy.validFullSettlement(
            500, documents, listOf(PartyTransactionPolicy.InvoiceAllocation("INV-1", 300)),
        ))
        assertFalse(PartyTransactionPolicy.validFullSettlement(
            500, documents, listOf(
                PartyTransactionPolicy.InvoiceAllocation("INV-1", 299),
                PartyTransactionPolicy.InvoiceAllocation("INV-2", 201),
            ),
        ))
        val body = PartyTransactionPolicy.requestBody(
            PartyTransactionPolicy.Kind.RECEIPT,
            PartyTransactionPolicy.Mode.BANK,
            500,
            "2026-10-22",
            "discount-ref",
            "Settled with discount",
            allocations = full,
            discountPaise = 25,
        )
        assertTrue(body.contains("\"discount_paise\":25"))
    }
}
