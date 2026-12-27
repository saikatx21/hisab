package com.example.pos

import android.app.Dialog
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.EditText
import android.widget.ListView
import androidx.appcompat.app.AlertDialog
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.PosDb
import com.example.pos.ledger.LocalJournalLine
import com.example.pos.ledger.LocalJournalVoucherDraft
import com.example.pos.ledger.LocalLedgerRepository
import com.example.pos.net.PosApi
import com.example.pos.ui.shell.JournalEntryActivity
import kotlinx.coroutines.runBlocking
import org.junit.After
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
class LocalJournalHistoryRobolectricTest {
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
    fun journalHistoryOpensFromRoomWithoutWorkerConfiguration() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        ensureWorkManager(app)
        val scope = "journal-history-${UUID.randomUUID()}"
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }
            .invoke(
                PosApi,
                SessionAuthPolicy.Session(
                    token = "journal-history-test-token",
                    userId = 1,
                    username = "journal-history-test",
                    role = "admin",
                    displayName = "Journal History Test",
                    companyId = scope,
                ),
            )
        val dao = PosDb.get(app).dao()
        dao.refreshLocalVoucherCounter(scope, "26-27", "JV", 1L, postedType = "journal")
        dao.insertLocalLedgerAccounts(
            listOf(
                LocalLedgerAccountEntity(scope, "1050", "Cash", "asset"),
                LocalLedgerAccountEntity(scope, "4000", "Sales", "income"),
            ),
        )
        LocalLedgerRepository(PosDb.get(app)).post(
            LocalJournalVoucherDraft(scope, "saved-journal", "journal", null, "Offline history entry", "2026-12-20", 2_000L),
            listOf(LocalJournalLine("1050", 1_000L, 0L), LocalJournalLine("4000", 0L, 1_000L)),
        )

        val controller = Robolectric.buildActivity(JournalEntryActivity::class.java).setup()
        try {
            val editor = controller.get().window.decorView
            var loaded = false
            repeat(150) {
                ShadowLooper.idleMainLooper()
                if (findTextView(editor, "Add debit line") != null) loaded = true
                if (!loaded) Thread.sleep(20)
            }
            check(loaded) { "Journal Activity did not load cached chart" }
            check(findTextView(editor, "Add credit line") != null)
            check(findTextView(editor, "Add chart account") != null)
            val searchButton = requireNotNull(findTextView(editor, "Search ledger"))
            searchButton.performClick()
            val picker = waitForDialogContaining("Search ledger")
            val searchInput = requireNotNull(findView<EditText>(picker.window?.decorView, EditText::class.java))
            searchInput.setText("sales")
            ShadowLooper.idleMainLooper()
            val list = requireNotNull(findView<ListView>(picker.window?.decorView, ListView::class.java))
            check(list.adapter.count == 1) { "Ledger search did not filter chart accounts" }
            list.performItemClick(list.getChildAt(0), 0, list.adapter.getItemId(0))
            check(findTextView(editor, "Sales") != null)
            requireNotNull(findTextView(editor, "History")).performClick()
            val history = waitForDialogContaining("Offline history entry") as AlertDialog
            history.listView.performItemClick(history.listView.getChildAt(0), 0, history.listView.adapter.getItemId(0))
            val voucher = waitForDialogContaining("Offline history entry")
            check(findTextView(voucher, "10.00") != null)
        } finally {
            controller.pause().stop().destroy()
        }
    }
    private fun waitForDialogContaining(expected: String): Dialog {
        repeat(150) {
            ShadowLooper.idleMainLooper()
            val dialog = ShadowDialog.getLatestDialog()
            if (dialog?.isShowing == true && findTextView(dialog, expected) != null) return dialog
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for journal dialog containing: $expected")
    }

    private fun findTextView(dialog: Dialog, expected: String): TextView? =
        dialog.window?.decorView?.let { findTextView(it, expected) }

    private fun findTextView(view: View, expected: String): TextView? {
        if (view is TextView && view.text?.toString()?.contains(expected) == true) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findTextView(view.getChildAt(index), expected)?.let { return it }
            }
        }
        return null
    }

    private fun <T : View> findView(view: View?, type: Class<T>): T? {
        if (view == null) return null
        if (type.isInstance(view)) return type.cast(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) findView(view.getChildAt(index), type)?.let { return it }
        }
        return null
    }

    private fun ensureWorkManager(context: android.content.Context) {
        runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
    }
}
