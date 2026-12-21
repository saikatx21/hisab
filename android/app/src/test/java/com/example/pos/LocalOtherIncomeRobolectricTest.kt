package com.example.pos

import android.app.Dialog
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.work.Configuration
import androidx.work.WorkManager
import com.google.android.material.textfield.TextInputLayout
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.data.LocalBootstrapStateEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.PosDb
import com.example.pos.net.PosApi
import com.example.pos.sync.OfflineDeviceKeyStore
import com.example.pos.sync.MemoryAndroidKeyStoreEntries
import com.example.pos.sync.MemoryAndroidKeyStoreProvider
import com.example.pos.ui.shell.AddTransactionMenuPolicy
import com.example.pos.ui.shell.ShellActivity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.security.KeyPairGenerator
import java.security.Provider
import java.security.Security

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalOtherIncomeRobolectricTest {
    private var previousKeyStoreProvider: Provider? = null
    private var installedKeyStoreProvider = false

    @After
    fun clearSession() {
        if (installedKeyStoreProvider) {
            Security.removeProvider("AndroidKeyStore")
            MemoryAndroidKeyStoreEntries.entries.clear()
            previousKeyStoreProvider?.let { Security.insertProviderAt(it, 1) }
        }
        listOf("sessionToken", "session", "persistenceContext").forEach { name ->
            runCatching {
                PosApi::class.java.getDeclaredField(name).apply { isAccessible = true; set(PosApi, null) }
            }
        }
    }

    @Test
    fun approvedPrimaryWriterPostsOtherIncomeOfflineAndShowsLocalHistory() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        ensureWorkManager(app)
        val testKeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        previousKeyStoreProvider = Security.getProvider("AndroidKeyStore")
        Security.removeProvider("AndroidKeyStore")
        MemoryAndroidKeyStoreEntries.entries.clear()
        MemoryAndroidKeyStoreEntries.provision(testKeyPair)
        Security.insertProviderAt(MemoryAndroidKeyStoreProvider(), 1)
        installedKeyStoreProvider = true
        val scope = "other-income-${UUID.randomUUID()}"
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }
            .invoke(
                PosApi,
                SessionAuthPolicy.Session(
                    token = "other-income-test-token",
                    userId = 7,
                    username = "other-income-test",
                    role = "admin",
                    displayName = "Other Income Test",
                    companyId = scope,
                ),
            )
        PosDb.switchCatalogScope(app, scope)
        val dao = PosDb.get(app).dao()
        dao.upsertLocalBootstrapState(LocalBootstrapStateEntity(scope, true, System.currentTimeMillis()))
        dao.insertLocalLedgerAccounts(
            listOf(
                LocalLedgerAccountEntity(scope, "1000", "Cash", "asset"),
                LocalLedgerAccountEntity(scope, "1010", "Bank", "asset"),
                LocalLedgerAccountEntity(scope, "1020", "Cheques In Hand", "asset"),
                LocalLedgerAccountEntity(scope, "4200", "Other Income", "income"),
            ),
        )
        val keyStore = OfflineDeviceKeyStore(app)
        val identity = requireNotNull(keyStore.createIdentity())
        keyStore.rememberWriterAssignment(scope, identity.deviceId, 7, "admin", "active", true)
        assertTrue(keyStore.isApprovedPrimaryWriter(scope, 7))

        val controller = Robolectric.buildActivity(ShellActivity::class.java).setup()
        try {
            val activity = controller.get()
            activity.openHomeTransactionShortcut(AddTransactionMenuPolicy.Action.OTHER_INCOME)
            activity.supportFragmentManager.executePendingTransactions()
            val register = waitForDialogContaining("Other Income")
            requireNotNull(register as? androidx.appcompat.app.AlertDialog)
                .getButton(android.content.DialogInterface.BUTTON_NEUTRAL).performClick()
            val form = waitForDialogContaining("Record Other Income")
            requireNotNull(inputForHint(form, app.getString(R.string.business_other_income_amount))).setText("12.50")
            requireNotNull(inputForHint(form, app.getString(R.string.business_other_income_date))).setText("2026-12-20")
            requireNotNull(inputForHint(form, app.getString(R.string.business_other_income_category))).setText("Interest")
            requireNotNull(inputForHint(form, app.getString(R.string.business_other_income_entry_narration)))
                .setText("Interest received")
            requireNotNull(form as? androidx.appcompat.app.AlertDialog)
                .getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            val stored = waitForLocalIncome(dao, scope)
            repeat(100) {
                ShadowLooper.idleMainLooper()
                if (!form.isShowing) return@repeat
                Thread.sleep(20)
            }
            assertTrue(
                "successful local posting should dismiss the record form; visible form text=${allText(form)}",
                !form.isShowing,
            )
            waitForText(register, "Interest received")
            assertTrue("local register should display the saved Other Income row", register.isShowing)

            assertEquals(1, stored.size)
            assertEquals(1_250L, stored.single().amountPaise)
            assertEquals("bank", stored.single().mode)
            assertEquals("Interest", stored.single().categoryName)
            assertEquals("Interest received", dao.localLedgerVoucher(scope, stored.single().clientRef)?.narration)
            val lines = dao.localLedgerLines(scope, stored.single().clientRef)
            assertEquals(2, lines.size)
            assertEquals(1_250L, lines.single { it.accountCode == "1010" }.debitPaise)
            assertEquals(1_250L, lines.single { it.accountCode == "4200" }.creditPaise)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun waitForDialogContaining(expected: String): Dialog {
        repeat(200) {
            ShadowLooper.idleMainLooper()
            val dialog = ShadowDialog.getLatestDialog()
            if (dialog?.isShowing == true && findText(dialog, expected) != null) return dialog
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for dialog containing: $expected")
    }

    private suspend fun waitForLocalIncome(
        dao: com.example.pos.data.PosDao,
        scope: String,
    ): List<com.example.pos.data.LocalOtherIncomeEntity> {
        repeat(200) {
            ShadowLooper.idleMainLooper()
            val rows = dao.localOtherIncomeDocuments(scope, limit = 10)
            if (rows.isNotEmpty()) return rows
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for local Other Income source data")
    }

    private fun waitForText(dialog: Dialog, expected: String) {
        repeat(200) {
            ShadowLooper.idleMainLooper()
            if (dialog.isShowing && findText(dialog, expected) != null) return
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for local register text: $expected; visible=${allText(dialog)}")
    }

    private fun inputForHint(dialog: Dialog, hint: String): EditText? =
        dialog.window?.decorView?.let { inputForHint(it, hint) }

    private fun inputForHint(view: View, hint: String): EditText? {
        if (view is TextInputLayout && view.hint?.toString() == hint) return view.editText
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) inputForHint(view.getChildAt(index), hint)?.let { return it }
        }
        return null
    }

    private fun findText(dialog: Dialog, expected: String): Boolean =
        dialog.window?.decorView?.let { findText(it, expected) } == true

    private fun findText(view: View, expected: String): Boolean {
        if (view is android.widget.TextView && view.text?.toString()?.contains(expected) == true) return true
        return view is ViewGroup && (0 until view.childCount).any { findText(view.getChildAt(it), expected) }
    }

    private fun allText(dialog: Dialog): List<String> = dialog.window?.decorView?.let(::allText).orEmpty()

    private fun allText(view: View): List<String> = when (view) {
        is android.widget.TextView -> listOf(view.text?.toString().orEmpty())
        is ViewGroup -> (0 until view.childCount).flatMap { allText(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun ensureWorkManager(context: android.content.Context) {
        runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
    }
}
