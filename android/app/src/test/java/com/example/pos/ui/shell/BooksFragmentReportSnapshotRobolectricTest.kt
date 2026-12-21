package com.example.pos.ui.shell

import com.example.pos.data.PosDb
import com.example.pos.data.ReportSnapshotEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BooksFragmentReportSnapshotRobolectricTest {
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
}
