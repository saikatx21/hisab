package com.example.pos

import com.example.pos.net.PosApi
import com.example.pos.party.PartyTransactionPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyTransactionPolicyTest {
    @Test fun `rupee input becomes exact integer paise`() {
        assertEquals(1L, PartyTransactionPolicy.amountToPaise("0.01"))
        assertEquals(12505L, PartyTransactionPolicy.amountToPaise("125.05"))
        assertNull(PartyTransactionPolicy.amountToPaise("12.345"))
        assertNull(PartyTransactionPolicy.amountToPaise("0"))
        assertEquals(9_007_199_254_740_991L, PartyTransactionPolicy.amountToPaise("90071992547409.91"))
        assertNull(PartyTransactionPolicy.amountToPaise("90071992547409.92"))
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
            12345L,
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
            12345L,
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
            100L,
            "2026-10-22",
            "second-ref",
            "Issued",
            quotedBank,
        )
        assertTrue(escapedBody.contains("Bank \\\"A\\\" \\\\ Branch"))
        val bankBody = PartyTransactionPolicy.requestBody(
            PartyTransactionPolicy.Kind.PAYMENT,
            PartyTransactionPolicy.Mode.BANK,
            100L,
            "2026-10-22",
            "third-ref",
            "Transfer",
            cheque,
        )
        assertTrue(!bankBody.contains("\"cheque\""))
    }

    @Test fun `paise formatting preserves sign and cents`() {
        assertEquals("₹ 0.01", PartyTransactionPolicy.formatPaise(1L))
        assertEquals("₹ 125.05", PartyTransactionPolicy.formatPaise(12505L))
        assertEquals("-₹ 5.00", PartyTransactionPolicy.formatPaise(-500L))
        assertEquals("₹ 2,14,74,836.48", PartyTransactionPolicy.formatPaise(2_147_483_648L))
    }

    @Test fun `request body serializes safe paise above Int range exactly`() {
        val body = PartyTransactionPolicy.requestBody(
            PartyTransactionPolicy.Kind.PAYMENT,
            PartyTransactionPolicy.Mode.BANK,
            2_147_483_648L,
            "2026-12-20",
            "large-payment",
            "",
        )
        assertTrue(body.contains("\"amount_paise\":2147483648"))
    }

    @Test fun `request body rejects paise outside Worker safe integer range`() {
        assertThrows(IllegalArgumentException::class.java) {
            PartyTransactionPolicy.requestBody(
                PartyTransactionPolicy.Kind.PAYMENT,
                PartyTransactionPolicy.Mode.BANK,
                9_007_199_254_740_992L,
                "2026-12-20",
                "unsafe-payment",
                "",
            )
        }
    }

    @Test fun `party ledger parser preserves Worker paise beyond Int range`() {
        val largePaise = 2_147_483_648L
        val payload = JSONObject()
            .put("party", JSONObject().put("id", 51).put("code", "CUST-51").put("name", "Customer A").put("party_type", "customer"))
            .put("outstanding_paise", largePaise)
            .put("aging", JSONObject().put("0_30", largePaise).put("31_60", 0).put("61_90", 0).put("90_plus", 0))
            .put("entries", JSONArray().put(
                JSONObject()
                    .put("type", "receipt")
                    .put("date", "2026-12-20")
                    .put("amount_paise", largePaise)
                    .put("balance_paise", largePaise)
                    .put("cash_amount_paise", largePaise)
                    .put("discount_paise", 0)
            ))
            .put("as_of", "2026-12-20")

        val ledger = PosApi.parsePartyLedgerResponse(payload)

        assertEquals(largePaise, ledger.outstandingPaise)
        assertEquals(largePaise, ledger.aging["0_30"])
        assertEquals(largePaise, ledger.entries.single().amountPaise)
        assertEquals(largePaise, ledger.entries.single().balancePaise)
        assertEquals(largePaise, ledger.entries.single().cashAmountPaise)
    }

    @Test fun `FIFO proposal sorts oldest first and leaves excess on account`() {
        val documents = listOf(
            PartyTransactionPolicy.OpenDocument("new", "2026-04-02", 250L),
            PartyTransactionPolicy.OpenDocument("old", "2026-04-01", 100L),
        )
        assertEquals(
            listOf(
                PartyTransactionPolicy.InvoiceAllocation("old", 100L),
                PartyTransactionPolicy.InvoiceAllocation("new", 150L),
            ),
            PartyTransactionPolicy.fifoProposal(250L, documents),
        )
    }

    @Test fun `manual allocation validation rejects overpayment and unknown documents`() {
        val documents = listOf(PartyTransactionPolicy.OpenDocument("INV-1", "2026-04-01", 300L))
        assertTrue(PartyTransactionPolicy.validAllocations(
            500L, documents, listOf(PartyTransactionPolicy.InvoiceAllocation("INV-1", 250L)),
        ))
        assertFalse(PartyTransactionPolicy.validAllocations(
            500L, documents, listOf(PartyTransactionPolicy.InvoiceAllocation("INV-1", 301L)),
        ))
        assertFalse(PartyTransactionPolicy.validAllocations(
            500L, documents, listOf(PartyTransactionPolicy.InvoiceAllocation("OTHER", 100L)),
        ))
    }

    @Test fun `request body includes confirmed allocations and preserves on-account remainder`() {
        val body = PartyTransactionPolicy.requestBody(
            PartyTransactionPolicy.Kind.RECEIPT,
            PartyTransactionPolicy.Mode.BANK,
            500L,
            "2026-10-22",
            "fixed-ref",
            "Partly applied",
            allocations = listOf(PartyTransactionPolicy.InvoiceAllocation("INV-1", 300L)),
        )
        assertTrue(body.contains("\"allocations\":[{\"document_ref\":\"INV-1\",\"amount_paise\":300}]"))
    }

    @Test fun `settlement discount is sent and requires full allocated invoices`() {
        val documents = listOf(
            PartyTransactionPolicy.OpenDocument("INV-1", "2026-04-01", 300L),
            PartyTransactionPolicy.OpenDocument("INV-2", "2026-04-02", 200L),
        )
        val full = listOf(
            PartyTransactionPolicy.InvoiceAllocation("INV-1", 300L),
            PartyTransactionPolicy.InvoiceAllocation("INV-2", 200L),
        )
        assertTrue(PartyTransactionPolicy.validFullSettlement(500L, documents, full))
        assertFalse(PartyTransactionPolicy.validFullSettlement(
            500L, documents, listOf(PartyTransactionPolicy.InvoiceAllocation("INV-1", 300L)),
        ))
        assertFalse(PartyTransactionPolicy.validFullSettlement(
            500L, documents, listOf(
                PartyTransactionPolicy.InvoiceAllocation("INV-1", 299L),
                PartyTransactionPolicy.InvoiceAllocation("INV-2", 201L),
            ),
        ))
        val body = PartyTransactionPolicy.requestBody(
            PartyTransactionPolicy.Kind.RECEIPT,
            PartyTransactionPolicy.Mode.BANK,
            500L,
            "2026-10-22",
            "discount-ref",
            "Settled with discount",
            allocations = full,
            discountPaise = 25L,
        )
        assertTrue(body.contains("\"discount_paise\":25"))
    }
}
