package com.example.pos.ui.shell

import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.CheckBox
import android.widget.ListView
import android.widget.TextView
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.data.LocalBootstrapStateEntity
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalSaleDocumentEntity
import com.example.pos.data.LocalSaleFifoAllocationEntity
import com.example.pos.data.LocalShopSnapshotEntity
import com.example.pos.data.LocalVoucherCounterEntity
import com.example.pos.data.PosDb
import com.example.pos.data.ProductEntity
import com.example.pos.ledger.LocalJournalVoucherDraft
import com.example.pos.ledger.LocalLedgerRepository
import com.example.pos.ledger.LocalSaleVoucherPolicy
import com.example.pos.net.PosApi
import com.example.pos.sync.MemoryAndroidKeyStoreEntries
import com.example.pos.sync.MemoryAndroidKeyStoreProvider
import com.example.pos.sync.OfflineDeviceKeyStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.security.KeyPairGenerator
import java.security.Provider
import java.security.Security
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MoreFragmentLocalCreditNoteUpiRobolectricTest {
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
    fun saleReturnChooserPostsUpiRefundOfflineToBankAccount() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        previousKeyStoreProvider = Security.getProvider("AndroidKeyStore")
        Security.removeProvider("AndroidKeyStore")
        MemoryAndroidKeyStoreEntries.entries.clear()
        MemoryAndroidKeyStoreEntries.provision(
            KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair(),
        )
        Security.insertProviderAt(MemoryAndroidKeyStoreProvider(), 1)
        installedKeyStoreProvider = true
        runCatching { WorkManager.getInstance(app) }
            .getOrElse { WorkManager.initialize(app, Configuration.Builder().build()) }

        val scope = "local-cn-upi-${UUID.randomUUID()}"
        val session = SessionAuthPolicy.Session("local-cn-upi-token", 7, "local-cn-upi", "admin", "Local CN UPI", scope)
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }.invoke(PosApi, session)
        PosApi::class.java.getDeclaredField("persistenceContext").apply {
            isAccessible = true
            set(PosApi, app)
        }
        assertTrue("This regression must use an API-unconfigured build", !PosApi.configured)
        PosDb.switchCatalogScope(app, scope)

        val dao = PosDb.get(app).dao()
        val day = LocalDate.now(ZoneId.of("Asia/Kolkata")).toString()
        val fy = LocalDate.now(ZoneId.of("Asia/Kolkata")).let { date ->
            if (date.monthValue >= 4) "${date.year.toString().takeLast(2)}-${(date.year + 1).toString().takeLast(2)}"
            else "${(date.year - 1).toString().takeLast(2)}-${date.year.toString().takeLast(2)}"
        }
        val saleRef = "local-cn-upi-sale-${UUID.randomUUID()}"
        dao.upsertProducts(listOf(ProductEntity("local-cn-upi-item", "Offline Tea", 1_180, 8_000L)))
        dao.upsertLocalBootstrapState(LocalBootstrapStateEntity(scope, true, System.currentTimeMillis()))
        dao.upsertLocalShopSnapshot(
            LocalShopSnapshotEntity(
                scope, scope,
                """{"company_id":"$scope","financial_year_start":"04-01","credit_note_series":"CN","credit_note_cutoff_mmdd":"11-30"}""",
                System.currentTimeMillis(),
            ),
        )
        dao.insertLocalLedgerAccounts(
            listOf(
                "1000" to "asset", "1010" to "asset", "1200" to "asset", "2010" to "liability",
                "2100" to "liability", "2110" to "liability", "2120" to "liability", "4000" to "income",
                "4100" to "income", "5000" to "expense", "5900" to "income", "5910" to "expense",
            ).map { (code, type) -> LocalLedgerAccountEntity(scope, code, "Account $code", type) },
        )
        dao.upsertLocalFifoLots(listOf(LocalFifoLotEntity(scope, 41L, "local-cn-upi-item", null, 0L, 0L, day)))
        dao.insertLocalVoucherCounter(LocalVoucherCounterEntity(scope, fy, "CN", 1L))
        dao.insertLocalSaleDocument(
            LocalSaleDocumentEntity(
                scope, saleRef, day, "INV-LOCAL-CN-UPI", 1_180L, "cash", null,
                """{"recipient_known":true,"recipient_gstin":"27ABCDE1234F1Z5","items":[{"id":"local-cn-upi-item","name":"Offline Tea","unit":"Pcs","tax_code":"0902","gst_rate_bps":1800}],"document_details":{"_offline_bill_settings":{"gstin":"27FGHIJ5678K1Z5"}}}""",
                """{"registration":"regular","place_of_supply":"27","total_paise":1180,"round_off_paise":0,"lines":[{"product_id":"local-cn-upi-item","kind":"good","quantity_milli":2000,"taxable_paise":1000,"cgst_paise":90,"sgst_paise":90,"igst_paise":0}]}""",
                System.currentTimeMillis(),
            ),
        )
        dao.insertLocalSaleFifoAllocations(listOf(LocalSaleFifoAllocationEntity(scope, saleRef, 0, 0, 41L, 2_000L, 8_000L)))
        LocalLedgerRepository(PosDb.get(app)).post(
            LocalJournalVoucherDraft(scope, saleRef, "sale", "INV-LOCAL-CN-UPI", "Sale", day, System.currentTimeMillis(), 7),
            LocalSaleVoucherPolicy.build(1_180L, 1_000L, 90L, 90L, 0L, 0L, 0L, 8_000L, "cash"),
        )
        val keyStore = OfflineDeviceKeyStore(app)
        val identity = requireNotNull(keyStore.createIdentity())
        keyStore.rememberWriterAssignment(scope, identity.deviceId, 7, "admin", "active", true)
        assertTrue(keyStore.isApprovedPrimaryWriter(scope, 7))

        val controller = Robolectric.buildActivity(ShellActivity::class.java).setup()
        try {
            val activity = controller.get()
            activity.navigateTo(ShellDestination.MORE)
            val fragment = activity.supportFragmentManager.findFragmentByTag(ShellDestination.MORE.name) as MoreFragment
            fragment.openHomeTransactionShortcut(AddTransactionMenuPolicy.Action.SALE_RETURN)
            waitForDialog("INV-LOCAL-CN-UPI")
            clickListItem(0)
            waitForDialog("Offline Tea")
            val returnDialog = requireNotNull(ShadowDialog.getLatestDialog())
            findView<android.widget.CheckBox>(returnDialog.window!!.decorView) {
                it.text.toString().contains("Offline Tea")
            }.performClick()
            findView<EditText>(returnDialog.window!!.decorView) { it.isEnabled }.setText("1")
            findView<CheckBox>(returnDialog.window!!.decorView) { it.text.toString().contains("Reduce output GST") }.performClick()
            (returnDialog as androidx.appcompat.app.AlertDialog)
                .getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick()
            waitForDialog("Cash")
            val refundDialog = requireNotNull(ShadowDialog.getLatestDialog())
            assertTrue(dialogText(refundDialog).contains("UPI"))
            clickListItem(3)
            waitForDialog("Recipient registration")
            clickListItem(0)
            waitForDialog("Recipient tax evidence")
            clickListItem(0)
            waitForDialog("Evidence reference")
            val evidenceForm = requireNotNull(ShadowDialog.getLatestDialog()).window!!.decorView
            findView<EditText>(evidenceForm) { it.hint?.toString()?.contains("GSTIN") == true }.setText("27ABCDE1234F1Z5")
            findView<EditText>(evidenceForm) { it.hint?.toString()?.contains("Evidence reference") == true }
                .setText("recipient-confirmation-1")
            findView<CheckBox>(evidenceForm) { it.text.toString().contains("annual return") }.performClick()
            (requireNotNull(ShadowDialog.getLatestDialog()) as androidx.appcompat.app.AlertDialog)
                .getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick()
            waitForDialog("INV-LOCAL-CN-UPI")
            (requireNotNull(ShadowDialog.getLatestDialog()) as androidx.appcompat.app.AlertDialog)
                .getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick()
            waitForDialog("CN/")

            val note = dao.localCreditNotes(scope, "0000-01-01", "9999-12-31").single()
            val voucher = requireNotNull(dao.localLedgerVoucher(scope, note.clientRef))
            val lines = dao.localLedgerLines(scope, note.clientRef)
            assertEquals("credit_note", voucher.type)
            assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })
            assertEquals("upi", note.refundMode)
            assertTrue(note.taxAdjusted)
            assertEquals("recipient-confirmation-1", org.json.JSONObject(note.sourceJson).getString("tax_evidence_reference"))
            assertEquals("27ABCDE1234F1Z5", org.json.JSONObject(note.sourceJson).getString("recipient_gstin"))
            assertEquals(590L, lines.single { it.accountCode == "1010" }.creditPaise)
            assertEquals(45L, lines.single { it.accountCode == "2100" }.debitPaise)
            assertEquals(45L, lines.single { it.accountCode == "2110" }.debitPaise)
            assertTrue(lines.none { it.accountCode == "5910" })
            val resultDialog = requireNotNull(ShadowDialog.getLatestDialog()) as androidx.appcompat.app.AlertDialog
            assertTrue(dialogText(resultDialog).contains("Output GST adjusted"))
            resultDialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).performClick()
            waitForDialog("GST adjusted")
            assertTrue(dialogText(requireNotNull(ShadowDialog.getLatestDialog())).contains("GST adjusted"))
        } finally {
            controller.pause().stop().destroy()
            PosDb.switchCatalogScope(app, null)
        }
    }

    private fun waitForDialog(text: String) {
        repeat(150) {
            ShadowLooper.idleMainLooper()
            if (ShadowDialog.getLatestDialog()?.isShowing == true && dialogText(ShadowDialog.getLatestDialog()!!).contains(text, true)) return
            Thread.sleep(20)
        }
        val latest = ShadowDialog.getLatestDialog()
        assertTrue(
            "Timed out waiting for dialog containing $text; visible=${latest?.let(::dialogText)}",
            latest?.let(::dialogText)?.contains(text, true) == true,
        )
    }

    private fun dialogText(dialog: android.app.Dialog): String = dialog.window?.decorView?.let(::allText).orEmpty()

    private fun clickListItem(index: Int) {
        val dialog = requireNotNull(ShadowDialog.getLatestDialog())
        val list = findView<ListView>(dialog.window!!.decorView) { true }
        list.performItemClick(list.getChildAt(index), index, list.adapter.getItemId(index))
    }

    private inline fun <reified T : View> findView(view: View, noinline predicate: (T) -> Boolean): T =
        findViewRecursive(view, T::class.java, predicate)

    private fun <T : View> findViewRecursive(view: View, type: Class<T>, predicate: (T) -> Boolean): T {
        if (type.isInstance(view)) {
            val typed = type.cast(view)
            if (predicate(typed)) return typed
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            runCatching { findViewRecursive(view.getChildAt(i), type, predicate) }.getOrNull()?.let { return it }
        }
        error("View ${type.simpleName} not found")
    }

    private fun allText(view: View): String = buildString {
        fun collect(node: View) {
            if (node is TextView) append(node.text?.toString().orEmpty()).append('\n')
            if (node is ViewGroup) for (index in 0 until node.childCount) collect(node.getChildAt(index))
        }
        collect(view)
    }
}
