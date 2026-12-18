package com.example.pos.data

import com.example.pos.ledger.LocalJournalLine
import com.example.pos.ledger.LocalJournalVoucherDraft
import com.example.pos.ledger.LocalLedgerRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LocalCompanyBookTest {
    @Test fun localPostingProtectsCatalogAndCompanyLedgerSurvivesReopen() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        var db = PosDb.open(app, "catalog.db")
        try {
            val dao = db.dao()
            val item = ProductEntity("tea", "Tea", 12000, 2000L, "good")
            assertTrue(dao.replaceCatalogWhenSalesQueueIsClear("a", listOf(item)))
            assertEquals(1, dao.decrementStockIfAvailable("tea", 1000L))
            for (code in listOf("1000", "1200")) {
                dao.insertLocalLedgerAccount(LocalLedgerAccountEntity("a", code, code, "asset"))
            }
            LocalLedgerRepository(db).post(
                LocalJournalVoucherDraft("a", "j1", "journal", null, "Fixture", "2026-12-15", 1000L),
                listOf(LocalJournalLine("1000", 100L, 0L), LocalJournalLine("1200", 0L, 100L)),
            )
            assertFalse(dao.replaceCatalogWhenSalesQueueIsClear("a", listOf(item)))
            assertNull(dao.localLedgerVoucher("b", "j1"))
            assertTrue(dao.localLedgerLines("b", "j1").isEmpty())
            dao.upsertReportSnapshot(ReportSnapshotEntity("a", "local_party_tax_states", "[]", 100L))
            repeat(42) { dao.upsertReportSnapshot(ReportSnapshotEntity("a", "/reports/$it", "{}", 2L + it)) }
            dao.trimReportSnapshots("a")
            db.close()
            db = PosDb.open(app, "catalog.db")
            assertEquals("[]", db.dao().reportSnapshot("a", "local_party_tax_states")?.payload)
            assertNull(db.dao().reportSnapshot("b", "local_party_tax_states"))
            assertEquals(1000L, db.dao().product("tea")?.stockMilli)
            assertEquals(1, db.dao().products().size)
            assertEquals(2, db.dao().localLedgerLines("a", "j1").size)
        } finally {
            db.close()
        }
    }

    @Test fun verificationOutboxAttemptsRemainBoundToCompanyAndSaleAfterReopen() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "runs.db")
        try {
            val dao = db.dao()
            dao.insertLocalSaleDocument(
                LocalSaleDocumentEntity(
                    scope = "a",
                    clientRef = "sale-1",
                    businessDate = "2026-12-15",
                    documentNumber = "INV-1",
                    totalPaise = 5000L,
                    paymentMode = "cash",
                    partyId = null,
                    sourceJson = "{}",
                    calculationJson = "{}",
                    createdAtMillis = 5000L,
                    deviceId = "device",
                    deviceSequence = 1L,
                ),
            )
            dao.insertLocalSaleOutbox(
                LocalSaleVerificationOutboxEntity("a", "sale-1", "2026-12-15", 5000L),
            )
            assertEquals(1, dao.localSaleVerificationDay("a", "2026-12-15", 6000L).size)
            assertTrue(dao.localSaleVerificationDay("b", "2026-12-15", 6000L).isEmpty())
            assertEquals(1, dao.recordLocalSaleVerificationAttempt("a", "sale-1", 6000L, "transport"))
            assertEquals(0, dao.recordLocalSaleVerificationAttempt("b", "sale-1", 7000L, "transport"))
            dao.finishLocalSaleVerification("a", "sale-1", "verified", 8000L, null)
            val saved = dao.localSaleVerificationDay("a", "2026-12-15", 9000L).single()
            assertEquals("verified", saved.status)
            assertEquals(1, saved.attemptCount)
            assertEquals(6000L, saved.lastAttemptAtMillis)
            assertEquals(8000L, saved.verifiedAtMillis)
        } finally {
            db.close()
        }
    }

    @Test fun chartRefreshReplacesStaleAccountsBeforePostingAndPreservesPostedChart() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "chart-refresh.db")
        try {
            val dao = db.dao()
            dao.insertLocalLedgerAccounts(
                listOf(
                    LocalLedgerAccountEntity("a", "1000", "Old cash name", "asset"),
                    LocalLedgerAccountEntity("a", "obsolete", "Removed account", "asset"),
                    LocalLedgerAccountEntity("b", "1000", "Other company cash", "asset"),
                ),
            )

            assertTrue(
                dao.replaceLocalLedgerAccountsWhenPostingHasNotStarted(
                    "a",
                    listOf(
                        LocalLedgerAccountEntity("a", "1000", "Cash", "asset"),
                        LocalLedgerAccountEntity("a", "1200", "Stock", "asset"),
                    ),
                ),
            )
            assertEquals(setOf("1000", "1200"), dao.localLedgerAccounts("a").map { it.accountCode }.toSet())
            assertEquals("Cash", dao.localLedgerAccounts("a").single { it.accountCode == "1000" }.name)

            LocalLedgerRepository(db).post(
                LocalJournalVoucherDraft("a", "chart-post", "journal", null, "Fixture", "2026-12-17", 1000L),
                listOf(LocalJournalLine("1000", 100L, 0L), LocalJournalLine("1200", 0L, 100L)),
            )
            assertFalse(
                dao.replaceLocalLedgerAccountsWhenPostingHasNotStarted(
                    "a",
                    listOf(LocalLedgerAccountEntity("a", "1000", "Changed cash", "income")),
                ),
            )

            assertEquals("Cash", dao.localLedgerAccounts("a").single { it.accountCode == "1000" }.name)
            assertEquals("asset", dao.localLedgerAccounts("a").single { it.accountCode == "1000" }.type)
            assertEquals("Other company cash", dao.localLedgerAccounts("b").single().name)
        } finally {
            db.close()
        }
    }
}
