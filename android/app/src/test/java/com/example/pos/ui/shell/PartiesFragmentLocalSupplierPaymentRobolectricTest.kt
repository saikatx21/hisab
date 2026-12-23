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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PartiesFragmentLocalSupplierPaymentRobolectricTest {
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
    fun postsCashSupplierAdvanceOfflineAndShowsLocalHistory() = runBlocking {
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

        val scope = "local-supplier-ui-${UUID.randomUUID()}"
        val session = SessionAuthPolicy.Session("local-supplier-token", 7, "local-supplier", "admin", "Local Supplier", scope)
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }.invoke(PosApi, session)
        PosApi::class.java.getDeclaredField("persistenceContext").apply {
            isAccessible = true
            set(PosApi, app)
        }
        assertTrue("This regression must use an API-unconfigured build", !PosApi.configured)
        PosDb.switchCatalogScope(app, scope)

        val dao = PosDb.get(app).dao()
        dao.upsertCompanyParties(listOf(CachedPartyEntity(scope, 61, "SUP-61", "Offline Supplier", "supplier", null, null, null, null)))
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

        val controller = Robolectric.buildActivity(ShellActivity::class.java).setup()
        try {
            val activity = controller.get()
            activity.openParties()
            activity.supportFragmentManager.executePendingTransactions()
            val fragment = activity.supportFragmentManager.fragments.filterIsInstance<PartiesFragment>().single()
            val party = PosApi.Party(
                id = 61,
                code = "SUP-61",
                name = "Offline Supplier",
                partyType = "supplier",
                gstin = null,
                phone = null,
            )
            PartiesFragment::class.java.getDeclaredMethod("showTransaction", PosApi.Party::class.java)
                .apply { isAccessible = true }.invoke(fragment, party)
            waitForDialog("Record Payment")
            val dialog = requireNotNull(ShadowDialog.getLatestDialog()) as androidx.appcompat.app.AlertDialog
            findView<EditText>(dialog.window!!.decorView, R.id.party_transaction_amount).setText("11.20")
            findView<EditText>(dialog.window!!.decorView, R.id.party_transaction_narration).setText("On-account supplier payment")
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick()
            waitUntil { dao.localSupplierAdvancePayments(scope, 61).size == 1 }
            waitUntil {
                val history = ShadowDialog.getLatestDialog()
                !dialog.isShowing && history != null && history !== dialog && history.isShowing &&
                    dialogText(history).contains("On-account supplier payment", ignoreCase = true)
            }

            val payment = dao.localSupplierAdvancePayments(scope, 61).single()
            val voucher = requireNotNull(dao.localLedgerVoucher(scope, payment.clientRef))
            val lines = dao.localLedgerLines(scope, payment.clientRef)
            assertEquals("party_payment", voucher.type)
            assertEquals("cash", payment.mode)
            assertEquals(1_120L, lines.single { it.accountCode == "1120" }.debitPaise)
            assertEquals(1_120L, lines.single { it.accountCode == "1000" }.creditPaise)
            assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })
            val history = requireNotNull(ShadowDialog.getLatestDialog())
            assertTrue(dialogText(history).contains("On-account supplier payment"))
            assertTrue(dialogText(history).contains("11.20"))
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
        assertTrue("Timed out waiting for local supplier payment", predicate())
    }

    private fun dialogText(dialog: android.app.Dialog): String = dialog.window?.decorView?.let(::allText).orEmpty()

    private fun findView(root: View, id: Int): EditText {
        val found = root.findViewById<EditText>(id)
        check(found != null) { "EditText id $id not found" }
        return found
    }

    private fun allText(view: View): String = buildString {
        fun collect(node: View) {
            if (node is TextView) append(node.text?.toString().orEmpty()).append('\n')
            if (node is ViewGroup) for (index in 0 until node.childCount) collect(node.getChildAt(index))
        }
        collect(view)
    }
}
