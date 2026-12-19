package com.example.pos

import android.app.Dialog
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.data.LocalBootstrapStateEntity
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalProductGstRateEntity
import com.example.pos.data.LocalShopSnapshotEntity
import com.example.pos.data.LocalVoucherCounterEntity
import com.example.pos.data.PosDb
import com.example.pos.data.ProductEntity
import com.example.pos.net.PosApi
import com.example.pos.sync.MemoryAndroidKeyStoreEntries
import com.example.pos.sync.MemoryAndroidKeyStoreProvider
import com.example.pos.sync.OfflineDeviceKeyStore
import com.example.pos.ui.CartLine
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import java.security.KeyPairGenerator
import java.security.Provider
import java.security.Security
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityLocalSaleRobolectricTest {
    private var previousKeyStoreProvider: Provider? = null
    private var installedKeyStoreProvider = false

    @After
    fun cleanup() {
        if (installedKeyStoreProvider) {
            Security.removeProvider("AndroidKeyStore")
            MemoryAndroidKeyStoreEntries.entries.clear()
            previousKeyStoreProvider?.let { Security.insertProviderAt(it, 1) }
        }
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
    fun offlineCheckoutPrintAndHistoryStayRoomBacked() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val testKeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        previousKeyStoreProvider = Security.getProvider("AndroidKeyStore")
        Security.removeProvider("AndroidKeyStore")
        MemoryAndroidKeyStoreEntries.entries.clear()
        MemoryAndroidKeyStoreEntries.provision(testKeyPair)
        Security.insertProviderAt(MemoryAndroidKeyStoreProvider(), 1)
        installedKeyStoreProvider = true
        ensureWorkManager(app)

        val scope = "offline-ui-${UUID.randomUUID()}"
        installAdminSession(scope)
        val contextField = PosApi::class.java.getDeclaredField("persistenceContext")
        contextField.isAccessible = true
        contextField.set(PosApi, app)

        val dao = PosDb.get(app).dao()
        val oldCatalog = dao.products()
        val date = LocalDate.now(ZoneId.of("Asia/Kolkata"))
        val financialYear = when {
            date.monthValue >= 4 -> "${date.year.toString().takeLast(2)}-${(date.year + 1).toString().takeLast(2)}"
            else -> "${(date.year - 1).toString().takeLast(2)}-${date.year.toString().takeLast(2)}"
        }
        val now = System.currentTimeMillis()
        val settings = JSONObject()
            .put("company_id", scope)
            .put("state_code", "19")
            .put("price_mode", "inclusive")
            .put("round_off_enabled", true)
            .put("gst_registration", "regular")
            .put("bill_format", "58mm")
            .put("cash_sale_default", true)
            .put("invoice_preview_enabled", true)
            .put("offline_invoice_series", "INV")
            .put("financial_year_start", "04-01")
            .put("offline_bill_settings", JSONObject()
                .put("legal_name", "Offline Test Shop")
                .put("address", "Kolkata")
                .put("phone", "9000000000")
                .put("gstin", "19ABCDE1234F1Z5")
                .put("gst_registration", "regular")
                .put("bill_format", "58mm")
                .put("print_time_on_invoices", true)
                .put("print_party_name_on_invoices", true)
                .put("print_place_of_supply_enabled", true)
                .put("count_label", "Pcs")
                .put("bill_footer", "Thank you")
                .put("bill_footer_enabled", true))
            .toString()

        PosDb.switchCatalogScope(app, scope)
        dao.upsertProducts(listOf(ProductEntity("offline-tea", "Offline Tea", 11_800, 1_000L, "good", "0902", 1_800, "PCS")))
        dao.upsertLocalBootstrapState(LocalBootstrapStateEntity(scope, true, now))
        dao.upsertLocalShopSnapshot(LocalShopSnapshotEntity(scope, scope, settings, now))
        dao.insertLocalLedgerAccounts(
            listOf(
                "1000" to "asset", "1010" to "asset", "1020" to "asset", "1100" to "asset", "1200" to "asset",
                "2100" to "liability", "2110" to "liability", "2120" to "liability", "3100" to "equity",
                "3200" to "equity", "4000" to "income", "4100" to "income", "5000" to "expense", "5900" to "expense",
            ).map { (code, type) -> LocalLedgerAccountEntity(scope, code, "Account $code", type) },
        )
        dao.insertLocalProductGstRates(listOf(LocalProductGstRateEntity(scope, "offline-tea", 1_800, "2020-01-01")))
        dao.upsertLocalFifoLots(listOf(LocalFifoLotEntity(scope, 1, "offline-tea", null, 1_000, 6_000, "2026-12-01T00:00:00Z")))
        dao.insertLocalVoucherCounter(LocalVoucherCounterEntity(scope, financialYear, "INV", 1))
        val keyStore = OfflineDeviceKeyStore(app)
        val identity = requireNotNull(keyStore.createIdentity())
        keyStore.rememberWriterAssignment(scope, identity.deviceId, 1, "admin", "active", true)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            waitUntil { readBoolean(activity, "localBootstrapReady") }
            val product = requireNotNull(dao.product("offline-tea"))
            val addToCart = MainActivity::class.java.getDeclaredMethod("addToCart", ProductEntity::class.java, Int::class.javaPrimitiveType)
                .apply { isAccessible = true }
            addToCart.invoke(activity, product, 1)
            val binding = MainActivity::class.java.getDeclaredField("b").apply { isAccessible = true }.get(activity)
            val charge = binding.javaClass.getField("charge").get(binding) as View
            assertTrue(charge.isEnabled)
            charge.performClick()

            waitUntil { runBlocking { dao.recentLocalSaleDocuments(scope, 5).isNotEmpty() } }
            val invoice = dao.recentLocalSaleDocuments(scope, 5).single()
            assertTrue(invoice.documentNumber.endsWith("0001"))
            assertEquals("pending", dao.localSaleVerificationDay(scope, invoice.businessDate, Long.MAX_VALUE).single().status)
            val voucher = requireNotNull(dao.localLedgerVoucher(scope, invoice.clientRef))
            val lines = dao.localLedgerLines(scope, invoice.clientRef)
            assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })
            assertEquals(17_800L, voucher.totalPaise) // 11,800 sale plus 6,000 FIFO COGS

            val history = binding.javaClass.getField("history").get(binding) as View
            val priorDialog = ShadowDialog.getLatestDialog()
            priorDialog?.dismiss()
            history.performClick()
            waitUntil { ShadowDialog.getLatestDialog()?.let { it !== priorDialog && it.isShowing } == true }
            val historyDialog = requireNotNull(ShadowDialog.getLatestDialog())
            waitUntil { findList(historyDialog.window?.decorView ?: return@waitUntil false) != null }
            val historyList = requireNotNull(findList(historyDialog.window?.decorView ?: error("History dialog has no window")))
            assertEquals(1, historyList.count)
            assertTrue(historyList.adapter.getItem(0).toString().contains(invoice.documentNumber))
            historyList.performItemClick(historyList.getChildAt(0), 0, historyList.adapter.getItemId(0))
            waitUntil { ShadowDialog.getLatestDialog()?.isShowing == true }
            val billPreview = ShadowDialog.getLatestDialog()!!
            assertTrue(findText(billPreview, "Invoice ${invoice.documentNumber}"))
            val billWebView = requireNotNull(findWebView(billPreview.window?.decorView ?: error("Bill preview has no window")))
            val renderedBill = requireNotNull(shadowOf(billWebView).lastLoadDataWithBaseURL).data
            assertTrue(renderedBill.contains("Offline Tea"))
            assertTrue(renderedBill.contains("Thank you"))

            val print = binding.javaClass.getField("print").get(binding) as View
            print.performClick()
            waitUntil { findText(requireNotNull(ShadowDialog.getLatestDialog()), "Invoice ${invoice.documentNumber}") }
        } finally {
            controller.pause().stop().destroy()
            runBlocking {
                dao.clearProducts()
                if (oldCatalog.isNotEmpty()) dao.upsertProducts(oldCatalog)
            }
        }
    }

    private fun waitUntil(condition: () -> Boolean) {
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        assertTrue("Timed out waiting for Activity state", condition())
    }

    private fun findText(dialog: Dialog, expected: String): Boolean = findText(dialog.window?.decorView ?: return false, expected)

    private fun findText(view: View, expected: String): Boolean {
        if (view is TextView && view.text?.toString() == expected) return true
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) if (findText(view.getChildAt(index), expected)) return true
        }
        return false
    }

    private fun findList(view: View): android.widget.ListView? {
        if (view is android.widget.ListView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) findList(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun findWebView(view: View): android.webkit.WebView? {
        if (view is android.webkit.WebView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) findWebView(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun readBoolean(activity: MainActivity, name: String): Boolean =
        MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.getBoolean(activity)

    private fun installAdminSession(companyId: String) {
        val session = SessionAuthPolicy.Session(
            token = "offline-ui-test-token",
            userId = 1,
            username = "offline-ui-test",
            role = "admin",
            displayName = "Offline UI Test",
            companyId = companyId,
        )
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }
            .invoke(PosApi, session)
    }

    private fun ensureWorkManager(context: android.content.Context) {
        runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
    }
}
