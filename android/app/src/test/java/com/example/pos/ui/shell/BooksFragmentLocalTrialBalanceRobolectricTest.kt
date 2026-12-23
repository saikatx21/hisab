package com.example.pos.ui.shell

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalLedgerLineEntity
import com.example.pos.data.LocalLedgerVoucherEntity
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.PosDb
import com.example.pos.data.ProductEntity
import com.example.pos.net.PosApi
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BooksFragmentLocalTrialBalanceRobolectricTest {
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
    fun trialBalanceRendersScopedRoomLedgerWithApiUnconfigured() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val scope = "local-tb-${UUID.randomUUID()}"
        val otherScope = "local-tb-other-${UUID.randomUUID()}"
        val date = ReportPeriod.thisMonth().to
        val session = SessionAuthPolicy.Session(
            token = "local-tb-test-token",
            userId = 1,
            username = "local-tb-test",
            role = "admin",
            displayName = "Local TB Test",
            companyId = scope,
        )
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }
            .invoke(PosApi, session)
        assertTrue(!PosApi.configured)
        PosDb.switchCatalogScope(app, scope)
        val dao = PosDb.get(app).dao()
        dao.insertLocalLedgerAccounts(
            listOf(
                LocalLedgerAccountEntity(scope, "1000", "Cash", "asset"),
                LocalLedgerAccountEntity(scope, "4000", "Sales", "income"),
                LocalLedgerAccountEntity(otherScope, "1000", "Other Cash", "asset"),
                LocalLedgerAccountEntity(otherScope, "4000", "Other Sales", "income"),
            ),
        )
        dao.insertLocalLedgerVoucher(
            LocalLedgerVoucherEntity(scope, "voucher-a", "sale", "INV-LOCAL", "cash sale", date, 1_000, 2, 1),
        )
        dao.insertLocalLedgerLines(
            listOf(
                LocalLedgerLineEntity(scope, "voucher-a", 1, "1000", 1_000, 0),
                LocalLedgerLineEntity(scope, "voucher-a", 2, "4000", 0, 1_000),
            ),
        )
        val priorDate = "${date.substring(0, 4).toInt() - 1}-12-31"
        dao.insertLocalLedgerVoucher(
            LocalLedgerVoucherEntity(scope, "voucher-opening", "opening", "OPENING", "opening balance", priorDate, 500, 2, 0),
        )
        dao.insertLocalLedgerLines(
            listOf(
                LocalLedgerLineEntity(scope, "voucher-opening", 1, "1000", 500, 0),
                LocalLedgerLineEntity(scope, "voucher-opening", 2, "4000", 0, 500),
            ),
        )
        dao.insertLocalLedgerVoucher(
            LocalLedgerVoucherEntity(otherScope, "voucher-b", "sale", "INV-OTHER", "other sale", date, 9_000, 2, 2),
        )
        dao.insertLocalLedgerLines(
            listOf(
                LocalLedgerLineEntity(otherScope, "voucher-b", 1, "1000", 9_000, 0),
                LocalLedgerLineEntity(otherScope, "voucher-b", 2, "4000", 0, 9_000),
            ),
        )

        try {
            assertEquals(4, dao.localLedgerReportLines(scope, null, date).size)
            assertTrue(dao.localLedgerReportLines(otherScope, date, date).all {
                it.accountName != "Cash"
            })
            ensureWorkManager(app)
            val controller = Robolectric.buildActivity(ShellActivity::class.java).setup()
            try {
                controller.get().openBookReport(BookReportKind.TRIAL_BALANCE)
                val dialog = requireNotNull(ShadowDialog.getLatestDialog())
                waitUntil(requireNotNull(dialog.window).decorView) {
                    val text = allText(dialog.window!!.decorView)
                    text.contains("Local Book") && text.contains("Cash") && text.contains("15.00")
                }
                val rendered = allText(requireNotNull(dialog.window).decorView)
                assertTrue(rendered.contains("Local Book"))
                assertTrue(rendered.contains("Cash"))
                assertTrue(rendered.contains("Sales"))
                assertTrue(rendered.contains("15.00"))
                assertTrue(!rendered.contains("Other Cash"))
                dialog.dismiss()

                controller.get().openBookReport(BookReportKind.PROFIT_LOSS)
                val profitDialog = requireNotNull(ShadowDialog.getLatestDialog())
                waitUntil(requireNotNull(profitDialog.window).decorView) {
                    val text = allText(profitDialog.window!!.decorView)
                    text.contains("Local Book") && text.contains("10.00")
                }
                assertTrue(allText(requireNotNull(profitDialog.window).decorView).contains("10.00"))
                profitDialog.dismiss()

                controller.get().openBookReport(BookReportKind.BALANCE_SHEET)
                val balanceDialog = requireNotNull(ShadowDialog.getLatestDialog())
                waitUntil(requireNotNull(balanceDialog.window).decorView) {
                    val text = allText(balanceDialog.window!!.decorView)
                    text.contains("Local Book") && text.contains("15.00")
                }
                assertTrue(allText(requireNotNull(balanceDialog.window).decorView).contains("15.00"))
                balanceDialog.dismiss()

                controller.get().openBookReport(BookReportKind.DAY_BOOK)
                val dayBookDialog = requireNotNull(ShadowDialog.getLatestDialog())
                waitUntil(requireNotNull(dayBookDialog.window).decorView) {
                    val text = allText(dayBookDialog.window!!.decorView)
                    text.contains("Local Book") && text.contains("INV-LOCAL")
                }
                assertTrue(allText(requireNotNull(dayBookDialog.window).decorView).contains("INV-LOCAL"))
                assertTrue(!allText(requireNotNull(dayBookDialog.window).decorView).contains("INV-OTHER"))
                dayBookDialog.dismiss()

                controller.get().openBookReport(BookReportKind.CASH_BOOK)
                val cashBookDialog = requireNotNull(ShadowDialog.getLatestDialog())
                waitUntil(requireNotNull(cashBookDialog.window).decorView) {
                    val text = allText(cashBookDialog.window!!.decorView)
                    text.contains("Local Book") && text.contains("15.00")
                }
                assertTrue(allText(requireNotNull(cashBookDialog.window).decorView).contains("15.00"))
            } finally {
                controller.pause().stop().destroy()
            }
        } finally {
            PosDb.switchCatalogScope(app, null)
        }
    }

    @Test
    fun stockSummaryRendersExactScopedFifoQuantityAndCostOffline() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val scope = "local-stock-report-${UUID.randomUUID()}"
        val productId = "item-${UUID.randomUUID()}"
        val session = SessionAuthPolicy.Session(
            token = "local-stock-report-token",
            userId = 1,
            username = "local-stock-report",
            role = "admin",
            displayName = "Local Stock Report",
            companyId = scope,
        )
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }
            .invoke(PosApi, session)
        assertTrue(!PosApi.configured)
        PosDb.switchCatalogScope(app, scope)
        val dao = PosDb.get(app).dao()
        dao.insertLocalLedgerAccounts(
            listOf(
                LocalLedgerAccountEntity(scope, "1200", "Stock in Hand", "asset"),
                LocalLedgerAccountEntity(scope, "3000", "Opening Capital", "equity"),
            ),
        )
        dao.insertLocalLedgerVoucher(
            LocalLedgerVoucherEntity(scope, "stock-opening", "opening", "STOCK-OPEN", "opening stock", "2026-12-01", 1_625, 1, 1),
        )
        dao.insertLocalLedgerLines(
            listOf(
                LocalLedgerLineEntity(scope, "stock-opening", 1, "1200", 1_625, 0),
                LocalLedgerLineEntity(scope, "stock-opening", 2, "3000", 0, 1_625),
            ),
        )
        dao.upsertProducts(listOf(ProductEntity(productId, "Tea", 1_250, 1_500, category = "Grocery")))
        dao.upsertLocalFifoLots(
            listOf(
                LocalFifoLotEntity(scope, 1, productId, null, 1_000, 1_000, "2026-12-01"),
                LocalFifoLotEntity(scope, 2, productId, null, 500, 625, "2026-12-02"),
            ),
        )
        assertEquals("Tea", PosDb.productsForCatalogScope(app, scope)?.single()?.name)
        assertNull(PosDb.productsForCatalogScope(app, "another-company"))
        ensureWorkManager(app)
        val controller = Robolectric.buildActivity(ShellActivity::class.java).setup()
        try {
            controller.get().openBookReport(BookReportKind.STOCK_SUMMARY)
            val dialog = requireNotNull(ShadowDialog.getLatestDialog())
            waitUntil(requireNotNull(dialog.window).decorView) {
                val text = allText(dialog.window!!.decorView)
                text.contains("Local Book") && text.contains("Tea") && text.contains("1.5") && text.contains("16.25")
            }
            val rendered = allText(requireNotNull(dialog.window).decorView)
            assertTrue(rendered.contains("Local Book"))
            assertTrue(rendered.contains("Tea"))
            assertTrue(rendered.contains("1.5"))
            assertTrue(rendered.contains("16.25"))
        } finally {
            controller.pause().stop().destroy()
            PosDb.switchCatalogScope(app, null)
        }
    }

    private fun waitUntil(view: View, condition: () -> Boolean) {
        repeat(150) {
            ShadowLooper.idleMainLooper()
            if (condition()) return
            Thread.sleep(20)
        }
        assertTrue("Timed out waiting for local trial balance; visible=${allText(view)}", condition())
    }

    private fun allText(view: View): String = buildString {
        fun collect(node: View) {
            if (node is TextView) append(node.text?.toString().orEmpty()).append('\n')
            if (node is ViewGroup) repeat(node.childCount) { collect(node.getChildAt(it)) }
        }
        collect(view)
    }

    private fun ensureWorkManager(context: android.content.Context) {
        runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
    }
}
