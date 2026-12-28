package com.example.pos.ui.shell

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.ProductEntity
import com.example.pos.data.PosDb
import com.example.pos.ledger.LocalJournalLine
import com.example.pos.ledger.LocalJournalVoucherDraft
import com.example.pos.ledger.LocalLedgerRepository
import com.example.pos.net.PosApi
import com.google.android.material.card.MaterialCardView
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowDialog
import kotlinx.coroutines.runBlocking
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DashboardFragmentLocalReadRobolectricTest {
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
    fun dashboardUsesLocalReportsWithoutConfiguredApiOrRefreshAction() {
        val app = RuntimeEnvironment.getApplication()
        val scope = "local-dashboard-${UUID.randomUUID()}"
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }
            .invoke(
                PosApi,
                SessionAuthPolicy.Session(
                    "local-dashboard-token", 1, "local-dashboard", "admin", "Local Dashboard", companyId = scope,
                ),
            )
        assertFalse(PosApi.configured)
        runBlocking { PosDb.switchCatalogScope(app, scope) }
        val dao = PosDb.get(app).dao()
        runBlocking {
            dao.upsertProducts(listOf(ProductEntity("dashboard-stock-test", "Stock", 0, 1_000L)))
            dao.upsertLocalFifoLots(
                listOf(LocalFifoLotEntity(scope, 1L, "dashboard-stock-test", null, 1_000L, 300_000L, "2026-12-01")),
            )
            dao.insertLocalLedgerAccounts(listOf(
                LocalLedgerAccountEntity(scope, "1100", "Sundry Debtors", "asset"),
                LocalLedgerAccountEntity(scope, "1200", "Stock in Hand", "asset"),
                LocalLedgerAccountEntity(scope, "2000", "Sundry Creditors", "liability"),
                LocalLedgerAccountEntity(scope, "3000", "Capital", "equity"),
            ))
            dao.refreshLocalVoucherCounter(scope, "26-27", "JV", 1L, postedType = "journal")
            LocalLedgerRepository(PosDb.get(app)).post(
                LocalJournalVoucherDraft(scope, "dashboard-capital-test", "journal", null, "Capital breakdown test", "2026-12-20", 1_500L, 1),
                listOf(
                    LocalJournalLine("1100", 100_000, 0),
                    LocalJournalLine("1200", 300_000, 0),
                    LocalJournalLine("2000", 0, 50_000),
                    LocalJournalLine("3000", 0, 350_000),
                ),
            )
        }
        val controller = Robolectric.buildActivity(ShellActivity::class.java).setup()
        try {
            controller.get().navigateTo(ShellDestination.DASHBOARD)
            val decor = controller.get().window.decorView
            repeat(150) {
                ShadowLooper.idleMainLooper()
                if (allText(decor).contains("Local Book")) return@repeat
                Thread.sleep(20)
            }
            val rendered = allText(decor)
            assertTrue("Dashboard did not render local data: $rendered", rendered.contains("Local Book"))
            assertTrue("Capital Employed should include debtors and stock: $rendered", rendered.contains("₹ 3,500.00"))
            assertFalse(rendered.contains("Retry"))
            assertFalse(rendered.contains("Refresh Dashboard"))
            assertTrue(rendered.contains(app.getString(com.example.pos.R.string.dashboard_local_unavailable)))
            var node = findTextView(decor, app.getString(com.example.pos.R.string.dashboard_capital_employed))
            while (node != null && node !is MaterialCardView) node = node.parent as? View
            requireNotNull(node).performClick()
            repeat(20) { ShadowLooper.idleMainLooper() }
            val breakdown = ShadowDialog.getLatestDialog()?.window?.decorView?.let(::allText).orEmpty()
            assertTrue(breakdown.contains("Total Assets − Total Liabilities"))
            assertTrue(breakdown.contains("Sundry Debtors"))
            assertTrue(breakdown.contains("Stock in Hand"))
            assertTrue(breakdown.contains("Sundry Creditors"))
            assertFalse(breakdown.contains("1100"))
            assertFalse(breakdown.contains("1200"))
            assertFalse(breakdown.contains("2000"))
        } finally {
            controller.pause().stop().destroy()
            runBlocking { PosDb.switchCatalogScope(app, null) }
        }
    }

    private fun allText(view: View): String = buildString {
        fun collect(node: View) {
            if (node is TextView) append(node.text?.toString().orEmpty()).append('\n')
            if (node is ViewGroup) repeat(node.childCount) { collect(node.getChildAt(it)) }
        }
        collect(view)
    }

    private fun findTextView(view: View, expected: String): View? {
        if (view is TextView && view.text?.toString() == expected) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) findTextView(view.getChildAt(index), expected)?.let { return it }
        }
        return null
    }
}
