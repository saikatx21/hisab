package com.example.pos.ui.shell

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.room.withTransaction
import com.example.pos.R
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalSaleDocumentEntity
import com.example.pos.ledger.VoucherReferenceDisplayPolicy
import com.example.pos.ledger.LocalJournalLine
import com.example.pos.ledger.LocalJournalVoucherDraft
import com.example.pos.ledger.LocalLedgerRepository
import com.example.pos.data.ReportSnapshotEntity
import com.example.pos.data.CachedPartyEntity
import com.example.pos.data.CustomerEntity
import com.example.pos.data.LocalCustomerReceiptEntity
import com.example.pos.data.LocalCustomerReceiptSettlementEntity
import com.example.pos.data.LocalShopSnapshotEntity
import com.example.pos.data.PosDb
import com.example.pos.net.PosApi
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.time.LocalDate
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeFragmentLocalLedgerFeedRobolectricTest {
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
    fun replacingPartyCachesInvalidatesOnlyThatCompanyReports() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val scope = "party-cache-${UUID.randomUUID()}"
        val otherScope = "party-cache-other-${UUID.randomUUID()}"
        val dao = PosDb.get(app).dao()
        val partyReportKey = "/reports/party-balances?party_type=customer"
        val customerReportKey = "/reports/party-invoice-balances"
        dao.upsertReportSnapshot(ReportSnapshotEntity(scope, partyReportKey, "{}", 1))
        dao.upsertReportSnapshot(ReportSnapshotEntity(scope, customerReportKey, "{}", 1))
        dao.upsertReportSnapshot(ReportSnapshotEntity(otherScope, partyReportKey, "{}", 1))

        dao.replaceCompanyParties(
            scope,
            listOf(CachedPartyEntity(scope, 1, "C-1", "Asha Traders", "customer", null, null, null, "2026-12-23")),
        )
        assertNull(dao.reportSnapshot(scope, partyReportKey))
        assertNull(dao.reportSnapshot(scope, customerReportKey))
        assertTrue(dao.reportSnapshot(otherScope, partyReportKey) != null)

        dao.upsertCustomers(listOf(CustomerEntity(scope, 1, "C-1", "Asha Traders")))
        dao.upsertReportSnapshot(ReportSnapshotEntity(scope, customerReportKey, "{}", 2))
        dao.replaceCustomerCache(scope, emptyList<CustomerEntity>())
        assertTrue(dao.customers(scope).isEmpty())
        assertNull(dao.reportSnapshot(scope, customerReportKey))
        assertTrue(dao.reportSnapshot(otherScope, partyReportKey) != null)
    }

    @Test
    fun replacingSettingsSnapshotInvalidatesOnlyItsCompanyAndRejectsInvalidSourceAtomically() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val scope = "settings-cache-${UUID.randomUUID()}"
        val otherScope = "settings-cache-other-${UUID.randomUUID()}"
        val dao = PosDb.get(app).dao()
        val reportKey = "/reports/party-balances?party_type=customer"
        dao.upsertLocalShopSnapshot(LocalShopSnapshotEntity(scope, scope, "{}", 1))
        dao.upsertReportSnapshot(ReportSnapshotEntity(scope, reportKey, "stale", 1))
        dao.upsertReportSnapshot(ReportSnapshotEntity(otherScope, reportKey, "other", 1))

        dao.replaceLocalShopSnapshot(LocalShopSnapshotEntity(scope, scope, "{\"price_mode\":\"exclusive\"}", 2))
        assertNull(dao.reportSnapshot(scope, reportKey))
        assertTrue(dao.reportSnapshot(otherScope, reportKey) != null)
        assertTrue(dao.localShopSnapshot(scope)?.settingsJson?.contains("exclusive") == true)

        dao.upsertReportSnapshot(ReportSnapshotEntity(scope, reportKey, "preserve-on-failure", 3))
        PosDb.get(app).openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_settings_test BEFORE INSERT ON local_shop_snapshots " +
                "WHEN NEW.settings_json = 'fail' BEGIN SELECT RAISE(ABORT, 'source rejected'); END",
        )
        try {
            dao.replaceLocalShopSnapshot(LocalShopSnapshotEntity(scope, scope, "fail", 4))
            throw AssertionError("Failed source write should abort the transaction")
        } catch (_: Exception) {
            // The trigger simulates a failed Room write after the transaction starts.
        }
        assertTrue(dao.reportSnapshot(scope, reportKey)?.payload == "preserve-on-failure")
        assertTrue(dao.localShopSnapshot(scope)?.settingsJson?.contains("exclusive") == true)
    }

    @Test
    fun postedVoucherAppearsInHomeWithoutConfiguredApi() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val scope = "local-home-${UUID.randomUUID()}"
        val otherScope = "local-home-other-${UUID.randomUUID()}"
        val ref = "EXP-${UUID.randomUUID()}"
        val journalRef = "journal-${UUID.randomUUID()}"
        val displayRef = requireNotNull(VoucherReferenceDisplayPolicy.reference(ref))
        val displayJournalRef = requireNotNull(VoucherReferenceDisplayPolicy.reference(journalRef))
        val date = LocalDate.now().toString()
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }
            .invoke(
                PosApi,
                SessionAuthPolicy.Session("local-home-token", 1, "local-home", "admin", "Local Home", companyId = scope),
            )
        assertFalse(PosApi.configured)
        PosDb.switchCatalogScope(app, scope)
        val db = PosDb.get(app)
        val dao = db.dao()
        db.withTransaction {
            val reportCacheKey = "local-post-${UUID.randomUUID()}"
            dao.upsertReportSnapshot(ReportSnapshotEntity(scope, reportCacheKey, "{}", 1))
            val otherReportCacheKey = "other-cache-${UUID.randomUUID()}"
            dao.upsertReportSnapshot(ReportSnapshotEntity(otherScope, otherReportCacheKey, "{}", 1))
            dao.insertLocalLedgerAccounts(
                listOf(
                    LocalLedgerAccountEntity(scope, "1000", "Cash", "asset"),
                    LocalLedgerAccountEntity(scope, "1010", "Bank", "asset"),
                    LocalLedgerAccountEntity(scope, "1100", "Sundry Debtors", "asset"),
                    LocalLedgerAccountEntity(scope, "6000", "Rent", "expense"),
                    LocalLedgerAccountEntity(scope, "4000", "Sales", "revenue"),
                ),
            )
            val ledger = LocalLedgerRepository(db)
            ledger.post(
                LocalJournalVoucherDraft(scope, ref, "expense", ref, "Local rent", date, 1, 1),
                listOf(
                    LocalJournalLine("6000", 1_250, 0),
                    LocalJournalLine("1000", 0, 1_250),
                ),
            )
            ledger.post(
                LocalJournalVoucherDraft(scope, journalRef, "journal", null, "Owner adjustment", date, 2, 1),
                listOf(
                    LocalJournalLine("6000", 2_000, 0),
                    LocalJournalLine("1000", 0, 2_000),
                ),
            )
            assertNull(dao.reportSnapshot(scope, reportCacheKey))
            assertTrue(dao.reportSnapshot(otherScope, otherReportCacheKey) != null)
            dao.upsertCompanyParties(
                listOf(
                    CachedPartyEntity(
                        scope, 7, "C-7", "Asha Traders", "customer", null, null, null, date,
                        openingBalancePaise = 3_000L, openingBalanceDir = "dr", openingBalanceAsOn = date,
                    ),
                    CachedPartyEntity(scope, 8, "C-8", "Kiran Stores", "customer", null, null, null, null),
                ),
            )
            val receiptRef = "RCP-${UUID.randomUUID()}"
            ledger.post(
                LocalJournalVoucherDraft(scope, receiptRef, "party_receipt", "PIN-1", "Asha receipt", date, 2, 1),
                listOf(
                    LocalJournalLine("1000", 500, 0),
                    LocalJournalLine("1010", 1_000, 0),
                    LocalJournalLine("1100", 0, 1_500),
                ),
            )
            dao.insertLocalCustomerReceipt(
                LocalCustomerReceiptEntity(scope, receiptRef, 7, "Asha Traders", 1_500, "split", "PIN-1", date, "Asha receipt", postedAtMillis = 4, actorUserId = 1),
            )
            dao.insertLocalCustomerReceiptSettlements(
                listOf(
                    LocalCustomerReceiptSettlementEntity(scope, receiptRef, "cash", 500),
                    LocalCustomerReceiptSettlementEntity(scope, receiptRef, "bank", 1_000),
                ),
            )
            val saleRef = "SAL-${UUID.randomUUID()}"
            ledger.post(
                LocalJournalVoucherDraft(scope, saleRef, "sale", "SAL-2", "Local credit sale", date, 3, 1),
                listOf(
                    LocalJournalLine("1100", 2_500, 0),
                    LocalJournalLine("4000", 0, 2_500),
                ),
            )
            dao.insertLocalSaleDocument(
                LocalSaleDocumentEntity(
                    scope, saleRef, date, "SAL-2", 2_500, "credit", "8", "{}", "{}", 4,
                ),
            )
        }
        val controller = Robolectric.buildActivity(ShellActivity::class.java).setup()
        try {
            val decor = controller.get().window.decorView
            repeat(150) {
                ShadowLooper.idleMainLooper()
                if (allText(decor).contains(displayRef)) return@repeat
                Thread.sleep(20)
            }
            val rendered = allText(decor)
            assertTrue("Local Home feed did not render: $rendered", rendered.contains(displayRef))
            assertFalse("Raw client reference was shown: $rendered", rendered.contains(ref))
            assertTrue("Missing expense narration in $rendered", rendered.contains("Local rent"))
            assertTrue("Manual journal was omitted from Home activity: $rendered", rendered.contains(displayJournalRef))
            assertTrue("Missing manual journal label in $rendered", rendered.contains("Journal Entry"))
            assertTrue("Missing manual journal narration in $rendered", rendered.contains("Owner adjustment"))
            assertTrue("Missing receipt party in $rendered", rendered.contains("Asha Traders"))
            assertFalse("Party name takes precedence over narration", rendered.contains("Asha receipt"))
            assertTrue("Missing split payment modes in $rendered", rendered.contains("Cash + Bank"))
            decor.findViewById<View>(R.id.home_tab_parties).performClick()
            repeat(30) { ShadowLooper.idleMainLooper() }
            val partyRendered = allText(decor)
            assertFalse("Imported opening balance was discarded: $partyRendered", partyRendered.contains("Balance Unavailable"))
            assertTrue("Unallocated customer advance incorrectly reduced receivables: $partyRendered", partyRendered.contains("30.00"))
            assertTrue("Local credit sale was not added to the customer balance: $partyRendered", partyRendered.contains("25.00"))
        } finally {
            controller.pause().stop().destroy()
            PosDb.switchCatalogScope(app, null)
        }
    }

    private fun allText(view: View): String = buildString {
        fun collect(node: View) {
            if (node is TextView) append(node.text?.toString().orEmpty()).append('\n')
            if (node is ViewGroup) repeat(node.childCount) { collect(node.getChildAt(it)) }
        }
        collect(view)
    }
}
