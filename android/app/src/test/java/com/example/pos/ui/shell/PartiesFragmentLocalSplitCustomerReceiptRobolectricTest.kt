package com.example.pos.ui.shell

import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.pos.R
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.data.CachedPartyEntity
import com.example.pos.data.LocalBootstrapStateEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalShopSnapshotEntity
import com.example.pos.data.LocalVoucherCounterEntity
import com.example.pos.data.PosDb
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
class PartiesFragmentLocalSplitCustomerReceiptRobolectricTest {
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
    fun postsSplitCashAndBankCustomerReceiptOfflineAndShowsSettlementHistory() = runBlocking {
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

        val scope = "local-split-customer-${UUID.randomUUID()}"
        val session = SessionAuthPolicy.Session("local-split-token", 7, "local-split", "admin", "Split Customer", scope)
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }.invoke(PosApi, session)
        PosApi::class.java.getDeclaredField("persistenceContext").apply {
            isAccessible = true
            set(PosApi, app)
        }
        assertTrue("This regression must use an API-unconfigured build", !PosApi.configured)
        PosDb.switchCatalogScope(app, scope)

        val dao = PosDb.get(app).dao()
        dao.upsertCompanyParties(
            listOf(CachedPartyEntity(scope, 63, "CUST-63", "Split Customer", "customer", null, null, null, null)),
        )
        dao.upsertLocalBootstrapState(LocalBootstrapStateEntity(scope, true, System.currentTimeMillis()))
        dao.upsertLocalShopSnapshot(
            LocalShopSnapshotEntity(
                scope,
                scope,
                """{"company_id":"$scope","link_payments_to_invoices_enabled":false,"payment_in_series":"RCV","financial_year_start":"04-01"}""",
                System.currentTimeMillis(),
            ),
        )
        PosApi.restoreShopSnapshot(scope, requireNotNull(dao.localShopSnapshot(scope)))
        dao.insertLocalLedgerAccounts(
            listOf(
                LocalLedgerAccountEntity(scope, "1000", "Cash", "asset"),
                LocalLedgerAccountEntity(scope, "1010", "Bank", "asset"),
                LocalLedgerAccountEntity(scope, "2010", "Customer Advances", "liability"),
            ),
        )
        val businessDate = LocalDate.now(ZoneId.of("Asia/Kolkata"))
        val financialYear = if (businessDate.monthValue >= 4) {
            "${businessDate.year.toString().takeLast(2)}-${(businessDate.year + 1).toString().takeLast(2)}"
        } else {
            "${(businessDate.year - 1).toString().takeLast(2)}-${businessDate.year.toString().takeLast(2)}"
        }
        dao.insertLocalVoucherCounter(LocalVoucherCounterEntity(scope, financialYear, "RCV", 1L))
        val keyStore = OfflineDeviceKeyStore(app)
        val identity = requireNotNull(keyStore.createIdentity())
        keyStore.rememberWriterAssignment(scope, identity.deviceId, 7, "admin", "active", true)
        assertTrue(keyStore.isApprovedPrimaryWriter(scope, 7))

        val controller = Robolectric.buildActivity(ShellActivity::class.java).setup()
        try {
            val activity = controller.get()
            activity.openParties()
            activity.supportFragmentManager.executePendingTransactions()
            val fragment = activity.supportFragmentManager.fragments.filterIsInstance<PartiesFragment>().single()
            val party = PosApi.Party(
                id = 63,
                code = "CUST-63",
                name = "Split Customer",
                partyType = "customer",
                gstin = null,
                phone = null,
            )
            PartiesFragment::class.java.getDeclaredMethod("showTransaction", PosApi.Party::class.java)
                .apply { isAccessible = true }.invoke(fragment, party)
            waitForDialog("Record Receipt")
            val receiptDialog = requireNotNull(ShadowDialog.getLatestDialog()) as androidx.appcompat.app.AlertDialog
            val receiptRoot = receiptDialog.window!!.decorView
            findView<EditText>(receiptRoot, R.id.party_transaction_amount).setText("10.00")
            findView<EditText>(receiptRoot, R.id.party_transaction_date).setText(businessDate.toString())
            findView<EditText>(receiptRoot, R.id.party_transaction_narration).setText("Split on-account receipt")
            receiptRoot.findViewById<View>(R.id.party_transaction_split).performClick()
            waitForDialog("Split settlement")
            val splitDialog = requireNotNull(ShadowDialog.getLatestDialog()) as androidx.appcompat.app.AlertDialog
            val fields = allViews<EditText>(splitDialog.window!!.decorView)
            assertEquals("The split editor has cash, bank, UPI and card fields", 4, fields.size)
            fields[0].setText("4.00")
            fields[1].setText("6.00")
            splitDialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick()
            assertTrue(dialogText(receiptDialog).contains("cash: ₹ 4.00", ignoreCase = true))
            assertTrue(dialogText(receiptDialog).contains("bank: ₹ 6.00", ignoreCase = true))

            receiptDialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick()
            waitUntil { dao.localCustomerReceipts(scope, 63).size == 1 }
            waitUntil {
                val history = ShadowDialog.getLatestDialog()
                !receiptDialog.isShowing && history != null && history !== receiptDialog && history.isShowing &&
                    dialogText(history).contains("Split on-account receipt", ignoreCase = true)
            }

            val receipt = dao.localCustomerReceipts(scope, 63).single()
            val settlements = dao.localCustomerReceiptSettlements(scope, receipt.clientRef)
                .associate { it.mode to it.amountPaise }
            assertEquals("split", receipt.mode)
            assertEquals(1_000L, receipt.amountPaise)
            assertEquals("RCV/$financialYear/0001", receipt.paymentInNo)
            assertEquals(mapOf("cash" to 400L, "bank" to 600L), settlements)
            val voucher = requireNotNull(dao.localLedgerVoucher(scope, receipt.clientRef))
            val lines = dao.localLedgerLines(scope, receipt.clientRef)
            assertEquals("party_receipt", voucher.type)
            assertEquals(400L, lines.single { it.accountCode == "1000" }.debitPaise)
            assertEquals(600L, lines.single { it.accountCode == "1010" }.debitPaise)
            assertEquals(1_000L, lines.single { it.accountCode == "2010" }.creditPaise)
            assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })
            val history = requireNotNull(ShadowDialog.getLatestDialog())
            val historyText = dialogText(history)
            assertTrue(historyText.contains("Party Ledger"))
            assertTrue(historyText.contains("Cash ₹ 4.00"))
            assertTrue(historyText.contains("Bank ₹ 6.00"))
            assertTrue(historyText.contains("Split on-account receipt"))
        } finally {
            controller.pause().stop().destroy()
            PosDb.switchCatalogScope(app, null)
        }
    }

    private suspend fun waitUntil(predicate: suspend () -> Boolean) {
        repeat(150) {
            ShadowLooper.idleMainLooper()
            if (predicate()) return
            Thread.sleep(20)
        }
        assertTrue("Timed out waiting for split customer receipt", predicate())
    }

    private fun waitForDialog(title: String) {
        repeat(150) {
            ShadowLooper.idleMainLooper()
            val dialog = ShadowDialog.getLatestDialog()
            if (dialog?.isShowing == true && dialogText(dialog).contains(title, ignoreCase = true)) return
            Thread.sleep(20)
        }
        assertTrue("Timed out waiting for $title", false)
    }

    private fun dialogText(dialog: android.app.Dialog): String = dialog.window?.decorView?.let(::allText).orEmpty()

    private fun findView(root: View, id: Int): EditText {
        val found = root.findViewById<EditText>(id)
        check(found != null) { "EditText id $id not found" }
        return found
    }

    private inline fun <reified T : View> allViews(root: View): List<T> = buildList {
        fun collect(node: View) {
            if (node is T) add(node)
            if (node is ViewGroup) for (index in 0 until node.childCount) collect(node.getChildAt(index))
        }
        collect(root)
    }

    private fun allText(view: View): String = buildString {
        fun collect(node: View) {
            if (node is TextView) append(node.text?.toString().orEmpty()).append('\n')
            if (node is ViewGroup) for (index in 0 until node.childCount) collect(node.getChildAt(index))
        }
        collect(view)
    }
}
