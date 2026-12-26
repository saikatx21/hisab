package com.example.pos.ledger

import com.example.pos.data.LocalCreditNoteEntity
import com.example.pos.data.LocalSaleDocumentEntity
import com.example.pos.ui.shell.BookReportKind
import com.example.pos.ui.shell.BookReportPresentation
import com.example.pos.ui.shell.ReportValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalSalesRegisterPolicyTest {
    @Test
    fun netsCompanyAndDateScopedCommercialCreditNotesWithNegativeSalesValues() {
        val sale = LocalSaleDocumentEntity(
            scope = "company-a", clientRef = "sale-1", businessDate = "2026-12-20", documentNumber = "INV-1",
            totalPaise = 2_360, paymentMode = "cash", partyId = null, sourceJson = "{}",
            calculationJson = """{"lines":[{"taxable_paise":2000,"cgst_paise":180,"sgst_paise":180,"igst_paise":0}]}""",
            createdAtMillis = 1,
        )
        val note = LocalCreditNoteEntity(
            scope = "company-a", clientRef = "note-1", originalSaleClientRef = "sale-1", businessDate = "2026-12-21",
            documentNumber = "CN-1", totalPaise = 1_180, refundMode = "cash", taxAdjusted = false,
            sourceJson = "{}",
            calculationJson = """{"lines":[{"taxable_paise":1000,"cgst_paise":90,"sgst_paise":90,"igst_paise":0}]}""",
            createdAtMillis = 2, actorUserId = 7,
        )

        val payload = LocalSalesRegisterPolicy.payload(
            "company-a", "2026-12-20", "2026-12-21",
            listOf(sale, sale.copy(scope = "company-b", clientRef = "foreign"), sale.copy(businessDate = "2026-12-22")),
            listOf(note),
        )
        assertEquals(1_180L, (payload["totals"] as Map<*, *>)["total_paise"])
        assertEquals(1_000L, (payload["totals"] as Map<*, *>)["taxable_paise"])
        val rows = payload["documents"] as List<*>
        assertEquals(2, rows.size)
        val invoice = rows[0] as Map<*, *>
        val credit = rows[1] as Map<*, *>
        assertEquals("INV-1", invoice["document_no"])
        assertEquals(2_360L, invoice["total_paise"])
        assertEquals("CN-1", credit["document_no"])
        assertEquals(-1_180L, credit["total_paise"])
        assertEquals(-1_000L, credit["taxable_paise"])
        val report = BookReportPresentation.fromResponse(BookReportKind.SALES_REGISTER, payload)
        assertNotNull(report)
        assertEquals(ReportValue.ofPaise(1_180), report!!.metrics.first().value)

        val taxAdjustedPayload = LocalSalesRegisterPolicy.payload(
            "company-a", "2026-12-20", "2026-12-21", listOf(sale), listOf(note.copy(taxAdjusted = true)),
        )
        assertEquals(1_180L, (taxAdjustedPayload["totals"] as Map<*, *>)["total_paise"])
        assertEquals(1_000L, (taxAdjustedPayload["totals"] as Map<*, *>)["taxable_paise"])
    }
}
