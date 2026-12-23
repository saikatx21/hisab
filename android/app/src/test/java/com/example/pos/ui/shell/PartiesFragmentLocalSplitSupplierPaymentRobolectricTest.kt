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
class PartiesFragmentLocalSplitSupplierPaymentRobolectricTest {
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
    fun postsSplitCashAndBankSupplierAdvanceOfflineAndShowsLocalHistory() = runBlocking {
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

        val scope = "local-split-supplier-${UUID.randomUUID()}"
        val session = SessionAuthPolicy.Session("local-split-supplier-token", 7, "local-split-supplier", "admin", "Split Supplier", scope)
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
            listOf(CachedPartyEntity(scope, 64, "SUP-64", "Split Supplier", "supplier", null, null, null, null)),
        )
        dao.upsertLocalBootstrapState(LocalBootstrapStateEntity(scope, true, System.currentTimeMillis()))
        dao.upsertLocalShopSnapshot(
            LocalShopSnapshotEntity(
                scope,
                scope,
                """{"company_id":"$scope","link_payments_to_invoices_enabled":false}""",
                System.currentTimeMillis(),
            ),
        )
        PosApi.restoreShopSnapshot(scope, requireNotNull(dao.localShopSnapshot(scope)))
        assertEquals(false, PosApi.cachedShopForCurrentScope()?.linkPaymentsToInvoicesEnabled)
        dao.insertLocalLedgerAccounts(
            listOf(
                LocalLedgerAccountEntity(scope, "1000", "Cash", "asset"),
                LocalLedgerAccountEntity(scope, "1010", "Bank", "asset"),
                LocalLedgerAccountEntity(scope, "1120", "Supplier Advances", "asset"),
            ),
        )
        val keyStore = OfflineDeviceKeyStore(app)
        val identity = requireNotNull(keyStore.createIdentity())
        keyStore.rememberWriterAssignment(scope, identity.deviceId, 7, "admin", "active", true)
        assertTrue(keyStore.isApprovedPrimaryWriter(scope, 7))

        val businessDate = LocalDate.now(ZoneId.of("Asia/Kolkata"))
        val controller = Robolectric.buildActivity(ShellActivity::class.java).setup()
        try {
            val activity = controller.get()
            activity.openParties()
            activity.supportFragmentManager.executePendingTransactions()
            val fragment = activity.supportFragmentManager.fragments.filterIsInstance<PartiesFragment>().single()
            val party = PosApi.Party(
                id = 64,
                code = "SUP-64",
                name = "Split Supplier",
                partyType = "supplier",
                gstin = null,
                phone = null,
            )
            PartiesFragment::class.java.getDeclaredMethod("showTransaction", PosApi.Party::class.java)
                .apply { isAccessible = true }.invoke(fragment, party)
            waitForDialog("Record Payment")
            val paymentDialog = requireNotNull(ShadowDialog.getLatestDialog()) as androidx.appcompat.app.AlertDialog
            val paymentRoot = paymentDialog.window!!.decorView
            findView<EditText>(paymentRoot, R.id.party_transaction_amount).setText("11.20")
            findView<EditText>(paymentRoot, R.id.party_transaction_date).setText(businessDate.toString())
            findView<EditText>(paymentRoot, R.id.party_transaction_narration).setText("Split on-account supplier payment")
            paymentRoot.findViewById<View>(R.id.party_transaction_split).performClick()
            waitForDialog("Split settlement")
            val splitDialog = requireNotNull(ShadowDialog.getLatestDialog()) as androidx.appcompat.app.AlertDialog
            val settlementFields = allViews<EditText>(splitDialog.window!!.decorView)
            assertEquals("The split editor has cash, bank, UPI and card fields", 4, settlementFields.size)
            settlementFields[0].setText("5.00")
            settlementFields[1].setText("6.20")
            splitDialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick()
            assertTrue(dialogText(paymentDialog).contains("cash: ₹ 5.00", ignoreCase = true))
            assertTrue(dialogText(paymentDialog).contains("bank: ₹ 6.20", ignoreCase = true))

            paymentDialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick()
            waitUntil { dao.localSupplierAdvancePayments(scope, 64).size == 1 }
            waitUntil {
                val history = ShadowDialog.getLatestDialog()
                !paymentDialog.isShowing && history != null && history !== paymentDialog && history.isShowing &&
                    dialogText(history).contains("Split on-account supplier payment", ignoreCase = true)
            }

            val payment = dao.localSupplierAdvancePayments(scope, 64).single()
            val settlements = dao.localSupplierAdvanceSettlements(scope, payment.clientRef)
                .associate { it.mode to it.amountPaise }
            assertEquals("split", payment.mode)
            assertEquals(1_120L, payment.amountPaise)
            assertEquals(mapOf("cash" to 500L, "bank" to 620L), settlements)
            val voucher = requireNotNull(dao.localLedgerVoucher(scope, payment.clientRef))
            val lines = dao.localLedgerLines(scope, payment.clientRef)
            assertEquals("party_payment", voucher.type)
            assertEquals(1_120L, lines.single { it.accountCode == "1120" }.debitPaise)
            assertEquals(500L, lines.single { it.accountCode == "1000" }.creditPaise)
            assertEquals(620L, lines.single { it.accountCode == "1010" }.creditPaise)
            assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })
            val history = requireNotNull(ShadowDialog.getLatestDialog())
            val historyText = dialogText(history)
            assertTrue(historyText.contains("Party Ledger"))
            assertTrue(historyText.contains("Cash ₹ 5.00"))
            assertTrue(historyText.contains("Bank ₹ 6.20"))
            assertTrue(historyText.contains("Split on-account supplier payment"))
            assertTrue(historyText.contains("11.20"))
        } finally {
            controller.pause().stop().destroy()
            PosDb.switchCatalogScope(app, null)
        }
    }

    private fun waitForDialog(text: String) {
        repeat(150) {
            ShadowLooper.idleMainLooper()
            val dialog = ShadowDialog.getLatestDialog()
            if (dialog?.isShowing == true && dialogText(dialog).contains(text, ignoreCase = true)) return
            Thread.sleep(20)
        }
        val latest = ShadowDialog.getLatestDialog()
        assertTrue(
            "Timed out waiting for dialog containing $text; visible=${latest?.let(::dialogText)}",
            latest?.let(::dialogText)?.contains(text, ignoreCase = true) == true,
        )
    }

    private suspend fun waitUntil(predicate: suspend () -> Boolean) {
        repeat(150) {
            ShadowLooper.idleMainLooper()
            if (predicate()) return
            Thread.sleep(20)
        }
        assertTrue("Timed out waiting for local split supplier payment", predicate())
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
