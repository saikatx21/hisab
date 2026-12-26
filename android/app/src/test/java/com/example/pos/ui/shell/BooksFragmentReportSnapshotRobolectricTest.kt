package com.example.pos.ui.shell

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.pos.R
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.data.LocalCreditNoteEntity
import com.example.pos.data.LocalSaleDocumentEntity
import com.example.pos.data.PosDb
import com.example.pos.data.ReportSnapshotEntity
import com.example.pos.net.PosApi
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BooksFragmentReportSnapshotRobolectricTest {
    @After
    fun clearSession() {
        listOf("sessionToken", "session", "persistenceContext").forEach { name ->
            runCatching {
                PosApi::class.java.getDeclaredField(name).apply {
                    isAccessible = true
                    set(PosApi, null)
                }
            }
        }
    }

    @Test
    fun gstTransactionsRouteRendersLocalBookFromCompanyScopedRoomRows() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val scope = "gst-ui-${UUID.randomUUID()}"
        val period = ReportPeriod.thisMonth()
        val throughExclusive = java.time.LocalDate.parse(period.to).plusDays(1).toString()
        val session = SessionAuthPolicy.Session(
            token = "gst-ui-test-token",
            userId = 1,
            username = "gst-ui-test",
            role = "admin",
            displayName = "GST UI Test",
            companyId = scope,
        )
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }
            .invoke(PosApi, session)
        PosDb.switchCatalogScope(app, scope)
        val dao = PosDb.get(app).dao()
        val saleRef = "gst-ui-sale-${UUID.randomUUID()}"
        val creditRef = "gst-ui-credit-${UUID.randomUUID()}"
        dao.insertLocalSaleDocument(
            LocalSaleDocumentEntity(
                scope = scope, clientRef = saleRef, businessDate = period.to, documentNumber = "INV-GST-UI",
                totalPaise = 2_360, paymentMode = "cash", partyId = null, sourceJson = "{}",
                calculationJson = """{"lines":[{"taxable_paise":2000,"cgst_paise":90,"sgst_paise":90,"igst_paise":180}]}""",
                createdAtMillis = 1,
            ),
        )
        dao.insertLocalCreditNote(
            LocalCreditNoteEntity(
                scope = scope, clientRef = creditRef, originalSaleClientRef = saleRef, businessDate = period.to,
                documentNumber = "CN-GST-UI", totalPaise = 1_180, refundMode = "cash", taxAdjusted = false,
                sourceJson = "{}",
                calculationJson = """{"lines":[{"taxable_paise":1000,"cgst_paise":90,"sgst_paise":90,"igst_paise":0}]}""",
                createdAtMillis = 2, actorUserId = 1,
            ),
        )

        try {
            val queriedSales = dao.localSaleDocuments(scope, period.from, throughExclusive)
            val queriedCreditNotes = dao.localCreditNotes(scope, period.from, throughExclusive)
            assertEquals(listOf("INV-GST-UI"), queriedSales.map { it.documentNumber })
            assertEquals(listOf("CN-GST-UI"), queriedCreditNotes.map { it.documentNumber })
            assertTrue(dao.localSaleDocuments("other-company", period.from, throughExclusive).isEmpty())
            assertTrue(dao.localCreditNotes("other-company", period.from, throughExclusive).isEmpty())
            ensureWorkManager(app)
            val controller = Robolectric.buildActivity(com.example.pos.ui.shell.ShellActivity::class.java).setup()
            try {
                val activity = controller.get()
                activity.openBookReport(BookReportKind.GST_TRANSACTIONS)
                val dialog = requireNotNull(ShadowDialog.getLatestDialog())
                waitUntil(requireNotNull(dialog.window).decorView) {
                    val text = allText(dialog.window!!.decorView)
                    text.contains("INV-GST-UI") && text.contains("CN-GST-UI") && text.contains("Local Book")
                }
                val rendered = allText(requireNotNull(dialog.window).decorView)
                assertTrue(rendered.contains("INV-GST-UI"))
                assertTrue(rendered.contains("CN-GST-UI"))
                assertTrue(rendered.contains("Local Book"))
                // GST history lists the saved positive amounts. Sales Register nets the credit.
                fun assertAmounts(number: String, expected: List<Long>) {
                    val fields = rendered.substringAfter("$number\n", missingDelimiterValue = "").lines()
                        .takeWhile { !it.contains("INV-GST-UI") && !it.contains("CN-GST-UI") }
                    val labels = listOf(R.string.report_taxable_value, R.string.report_cgst, R.string.report_sgst,
                        R.string.report_igst, R.string.report_total)
                    labels.zip(expected).forEach { (label, paise) ->
                        val index = fields.indexOf(app.getString(label))
                        assertTrue("Missing ${app.getString(label)} on $number", index >= 0)
                        assertEquals(number, ReportRenderer.display(app, ReportValue.ofPaise(paise)), fields[index + 1])
                    }
                }
                assertAmounts("INV-GST-UI", listOf(2_000L, 90L, 90L, 180L, 2_360L))
                assertAmounts("CN-GST-UI", listOf(1_000L, 90L, 90L, 0L, 1_180L))
                assertTrue(rendered.contains(app.getString(R.string.report_gst_tax_adjusted) + "\n" +
                    app.getString(R.string.report_saved_no)))
            } finally {
                controller.pause().stop().destroy()
            }
        } finally {
            PosDb.switchCatalogScope(app, null)
        }
    }

    @Test
    fun gstr1SnapshotUsesExactFilingMonthAndCompanyScope() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val companyA = "books-gst-a-${UUID.randomUUID()}"
        val companyB = "books-gst-b-${UUID.randomUUID()}"
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        }.format(Date())
        val period = requireNotNull(ReportPeriod.filingMonthOf(date))
        val cacheKey = BookReportKind.GSTR1.path(period, preflight = true)
        val dao = PosDb.get(app).dao()
        val cachedAt = 1_798_000_000_000L
        dao.clearReportSnapshots(companyA)
        dao.clearReportSnapshots(companyB)
        dao.upsertReportSnapshot(
            ReportSnapshotEntity(
                scope = companyA,
                cacheKey = cacheKey,
                payload = """{"fp":"${period.queryValue()}","data":{"b2cs":[{"pos":"09","txval":"123.45"}]}}""",
                cachedAtMillis = cachedAt,
            ),
        )
        try {
            val companySnapshot = dao.reportSnapshot(companyA, cacheKey)
            assertNotNull(companySnapshot)
            assertEquals(cachedAt, companySnapshot?.cachedAtMillis)
            assertNull(dao.reportSnapshot(companyA, BookReportKind.GSTR1.path(period)))
            assertNull(dao.reportSnapshot(companyB, cacheKey))
            val presentation = BookReportPresentation.fromResponse(
                BookReportKind.GSTR1,
                mapOf("fp" to period.queryValue(), "data" to mapOf("b2cs" to listOf(mapOf("pos" to "09", "txval" to "123.45")))),
            )
            assertNotNull(presentation)
            assertEquals(BookReportKind.GSTR1, presentation?.kind)
            assertEquals(1, presentation?.sections?.single()?.rows?.size)
        } finally {
            dao.clearReportSnapshots(companyA)
            dao.clearReportSnapshots(companyB)
        }
    }

    private fun waitUntil(view: View, condition: () -> Boolean) {
        repeat(150) {
            ShadowLooper.idleMainLooper()
            if (condition()) return
            Thread.sleep(20)
        }
        assertTrue("Timed out waiting for GST Transaction Register; visible=${allText(view)}", condition())
    }

    private fun allText(view: View): String = buildString {
        fun collect(node: View) {
            if (node is TextView) append(node.text?.toString().orEmpty()).append('\n')
            if (node is ViewGroup) {
                for (index in 0 until node.childCount) collect(node.getChildAt(index))
            }
        }
        collect(view)
    }

    private fun ensureWorkManager(context: android.content.Context) {
        runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
    }
}
