package com.example.pos.ledger

import com.example.pos.data.LocalCreditNoteEntity
import com.example.pos.data.LocalSaleDocumentEntity
import com.example.pos.data.PosDb
import com.example.pos.ui.shell.BookReportKind
import com.example.pos.ui.shell.BookReportPresentation
import com.example.pos.ui.shell.ReportValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment
import kotlinx.coroutines.runBlocking
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalGstTransactionRegisterPolicyTest {
    private val databases = mutableListOf<PosDb>()

    @After
    fun closeDatabases() = databases.forEach(PosDb::close)

    @Test
    fun offlineRowsAggregateStoredLineTaxesAndReverseCreditNotesWithinCompanyAndDateRange() {
        val sale = LocalSaleDocumentEntity(
            scope = "company-a", clientRef = "s1", businessDate = "2026-12-20", documentNumber = "INV-1",
            totalPaise = 2_360, paymentMode = "cash", partyId = null, sourceJson = "{}",
            calculationJson = """{"lines":[{"taxable_paise":1000,"cgst_paise":90,"sgst_paise":90,"igst_paise":0},{"taxable_paise":1000,"cgst_paise":0,"sgst_paise":0,"igst_paise":180}]}""",
            createdAtMillis = 1,
        )
        val otherCompanySale = sale.copy(scope = "company-b", clientRef = "s2", documentNumber = "INV-OTHER")
        val creditNote = LocalCreditNoteEntity(
            scope = "company-a", clientRef = "cn1", originalSaleClientRef = "s1", businessDate = "2026-12-21",
            documentNumber = "CN-1", totalPaise = 1_180, refundMode = "cash", taxAdjusted = false,
            sourceJson = "{}",
            calculationJson = """{"lines":[{"taxable_paise":1000,"cgst_paise":90,"sgst_paise":90,"igst_paise":0}]}""",
            createdAtMillis = 2, actorUserId = 7,
        )
        val outOfRangeSale = sale.copy(businessDate = "2026-12-22", clientRef = "s3", documentNumber = "INV-LATE")

        val payload = LocalGstTransactionRegisterPolicy.payload(
            scope = "company-a", fromDate = "2026-12-20", throughDate = "2026-12-21",
            sales = listOf(sale, otherCompanySale, outOfRangeSale), creditNotes = listOf(creditNote),
        )
        val transactions = payload["transactions"] as List<*>
        assertEquals(2, transactions.size)
        assertEquals("CN-1", (transactions[0] as Map<*, *>)["document_no"])
        assertEquals("INV-1", (transactions[1] as Map<*, *>)["document_no"])

        val report = BookReportPresentation.fromResponse(BookReportKind.GST_TRANSACTIONS, payload)
        assertNotNull(report)
        val creditRow = report!!.sections.single().rows.first()
        assertEquals(ReportValue.ofPaise(1_000), creditRow.fields[1].value)
        assertEquals(ReportValue.ofPaise(90), creditRow.fields[2].value)
        assertEquals(ReportValue.ofPaise(90), creditRow.fields[3].value)
        assertEquals(ReportValue.ofPaise(1_180), creditRow.fields[5].value)
        assertEquals(0, (transactions[0] as Map<*, *>)["tax_adjusted"])
        val saleRow = report.sections.single().rows.last()
        assertEquals(ReportValue.ofPaise(2_000), saleRow.fields[1].value)
        assertEquals(ReportValue.ofPaise(90), saleRow.fields[2].value)
        assertEquals(ReportValue.ofPaise(90), saleRow.fields[3].value)
        assertEquals(ReportValue.ofPaise(180), saleRow.fields[4].value)

    }

    @Test
    fun roomRegisterUsesScopedRows() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "gst-register-${UUID.randomUUID()}.db")
            .also(databases::add)
        val dao = db.dao()
        val sale = LocalSaleDocumentEntity(
            scope = "gst-register-a", clientRef = "sale-a", businessDate = "2026-12-20", documentNumber = "INV-A",
            totalPaise = 2_360, paymentMode = "cash", partyId = null, sourceJson = "{}",
            calculationJson = """{"lines":[{"taxable_paise":2000,"cgst_paise":90,"sgst_paise":90,"igst_paise":180}]}""",
            createdAtMillis = 1,
        )
        dao.insertLocalSaleDocument(sale)
        dao.insertLocalSaleDocument(sale.copy(scope = "gst-register-b", clientRef = "sale-b", documentNumber = "INV-B"))
        val credit = LocalCreditNoteEntity(
            scope = "gst-register-a", clientRef = "cn-a", originalSaleClientRef = "sale-a", businessDate = "2026-12-21",
            documentNumber = "CN-A", totalPaise = 1_180, refundMode = "cash", taxAdjusted = false,
            sourceJson = "{}",
            calculationJson = """{"lines":[{"taxable_paise":1000,"cgst_paise":90,"sgst_paise":90,"igst_paise":0}]}""",
            createdAtMillis = 2, actorUserId = 7,
        )
        dao.insertLocalCreditNote(credit)

        val rows = LocalGstTransactionRegisterPolicy.payload(
            scope = "gst-register-a", fromDate = "2026-12-20", throughDate = "2026-12-21",
            sales = dao.localSaleDocuments("gst-register-a", "2026-12-20", "2026-12-22"),
            creditNotes = dao.localCreditNotes("gst-register-a", "2026-12-20", "2026-12-22"),
        )["transactions"] as List<*>

        assertEquals(2, rows.size)
        assertEquals("CN-A", (rows[0] as Map<*, *>)["document_no"])
        assertEquals("INV-A", (rows[1] as Map<*, *>)["document_no"])
        val creditRow = rows[0] as Map<*, *>
        val saleRow = rows[1] as Map<*, *>
        assertEquals(1_000L, creditRow["taxable_paise"])
        assertEquals(90L, creditRow["cgst_paise"])
        assertEquals(2_000L, saleRow["taxable_paise"])
        assertEquals(90L, saleRow["cgst_paise"])
        assertEquals(90L, saleRow["sgst_paise"])
        assertEquals(180L, saleRow["igst_paise"])
    }
}
