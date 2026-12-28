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
import com.example.pos.data.CachedPartyEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.PosDb
import com.example.pos.ledger.LocalJournalLine
import com.example.pos.ledger.LocalJournalVoucherDraft
import com.example.pos.ledger.LocalLedgerRepository
import com.example.pos.net.PosApi
import com.example.pos.ui.shell.JournalEntryActivity
import com.google.android.material.textfield.TextInputLayout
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
    fun selectingSundryCreditorsOpensSupplierPickerAndKeepsSelectedPartyVisible() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        ensureWorkManager(app)
        val scope = "journal-party-${UUID.randomUUID()}"
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }
            .invoke(
                PosApi,
                SessionAuthPolicy.Session("journal-party-token", 1, "journal-party", "admin", "Journal Party", companyId = scope),
            )
        val dao = PosDb.get(app).dao()
        dao.refreshLocalVoucherCounter(scope, "26-27", "JV", 1L, postedType = "journal")
        dao.insertLocalLedgerAccounts(
            listOf(
                LocalLedgerAccountEntity(scope, "1050", "Cash", "asset"),
                LocalLedgerAccountEntity(scope, "2000", "Sundry Creditors", "liability"),
                LocalLedgerAccountEntity(scope, "4000", "Sales", "income"),
            ),
        )
        dao.upsertCompanyParties(
            listOf(CachedPartyEntity(scope, 7, "SUP-007", "North Star Supplies", "supplier", null, null, null, null)),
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
            check(loaded) { "Journal Activity did not load the cached supplier" }

            val searchButton = requireNotNull(findTextView(editor, "Search ledger"))
            searchButton.performClick()
            val ledgerPicker = waitForDialogContaining("Search ledger")
            val searchInput = requireNotNull(findView<EditText>(ledgerPicker.window?.decorView, EditText::class.java))
            searchInput.setText("sundry creditors")
            ShadowLooper.idleMainLooper()
            val ledgerList = requireNotNull(findView<ListView>(ledgerPicker.window?.decorView, ListView::class.java))
            check(ledgerList.adapter.count == 1) { "Sundry Creditors was not found by the journal ledger search" }
            ledgerList.performItemClick(ledgerList.getChildAt(0), 0, ledgerList.adapter.getItemId(0))

            val partyPicker = waitForDialogContaining("Select Supplier")
            val supplierList = requireNotNull(findView<ListView>(partyPicker.window?.decorView, ListView::class.java))
            check(supplierList.adapter.count == 1) { "Supplier party did not appear after selecting Sundry Creditors" }
            check(supplierList.adapter.getItem(0).toString().contains("North Star Supplies"))
            supplierList.performItemClick(supplierList.getChildAt(0), 0, supplierList.adapter.getItemId(0))
            check(findTextView(editor, "Party · North Star Supplies") != null) {
                "Selected supplier was not shown on the creditor journal line"
            }
        } finally {
            controller.pause().stop().destroy()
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
            val searchField = requireNotNull(findView<TextInputLayout>(picker.window?.decorView, TextInputLayout::class.java))
            check(searchField.endIconMode == TextInputLayout.END_ICON_CLEAR_TEXT) {
                "Journal ledger search should show a clear action"
            }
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

    @Test
    fun enteredJournalNarrationPassesFormValidation() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        ensureWorkManager(app)
        val scope = "journal-narration-${UUID.randomUUID()}"
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }
            .invoke(
                PosApi,
                SessionAuthPolicy.Session("journal-narration-token", 1, "journal-narration", "admin", "Journal Narration", companyId = scope),
            )
        val dao = PosDb.get(app).dao()
        dao.refreshLocalVoucherCounter(scope, "26-27", "JV", 1L, postedType = "journal")
        dao.insertLocalLedgerAccounts(listOf(
            LocalLedgerAccountEntity(scope, "1050", "Petty Cash", "asset"),
            LocalLedgerAccountEntity(scope, "4000", "Sales", "income"),
        ))

        val controller = Robolectric.buildActivity(JournalEntryActivity::class.java).setup()
        try {
            val editor = controller.get().window.decorView
            repeat(150) {
                ShadowLooper.idleMainLooper()
                if (findTextView(editor, "Add journal") != null) return@repeat
                Thread.sleep(20)
            }
            requireNotNull(findView<TextInputLayout>(editor, TextInputLayout::class.java) { it.hint?.toString() == "Reason / narration" })
                .editText?.setText("Owner funding used for inventory")
            val amountFields = findViews<TextInputLayout>(editor, TextInputLayout::class.java)
                .filter { it.hint?.toString() == "Amount (₹)" }
                .mapNotNull { it.editText }
            check(amountFields.size == 2)
            amountFields.forEach { it.setText("100.00") }
            requireNotNull(findTextView(editor, "Add journal")).performClick()
            repeat(150) {
                ShadowLooper.idleMainLooper()
                val rendered = allText(editor)
                if (rendered.contains("primary writer") || rendered.contains("company setup") || rendered.contains("Journal entry saved")) return@repeat
                Thread.sleep(20)
            }
            val rendered = allText(editor)
            check(!rendered.contains("Enter a reason for this journal")) { "Entered narration was not read by save: $rendered" }
            check(!rendered.contains("Check the date and ledger lines")) { "Form rejected the valid journal lines: $rendered" }
            check(!rendered.contains("Complete company setup before posting.")) {
                "Manual journal was blocked by unrelated company bootstrap state: $rendered"
            }
            check(
                rendered.contains("primary writer") || rendered.contains("company setup") ||
                    rendered.contains("numbering") || rendered.contains("settings") || rendered.contains("Journal entry saved"),
            ) { "Save did not reach the posting preconditions after reading narration: $rendered" }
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

    private fun allText(view: View): String = buildString {
        fun collect(node: View) {
            if (node is TextView) append(node.text?.toString().orEmpty()).append('\n')
            if (node is ViewGroup) repeat(node.childCount) { collect(node.getChildAt(it)) }
        }
        collect(view)
    }

    private fun <T : View> findView(view: View?, type: Class<T>): T? {
        if (view == null) return null
        if (type.isInstance(view)) return type.cast(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) findView(view.getChildAt(index), type)?.let { return it }
        }
        return null
    }

    private fun <T : View> findView(view: View?, type: Class<T>, predicate: (T) -> Boolean): T? {
        if (view == null) return null
        if (type.isInstance(view)) {
            val value = type.cast(view)
            if (predicate(value)) return value
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) findView(view.getChildAt(index), type, predicate)?.let { return it }
        }
        return null
    }

    private fun <T : View> findViews(view: View?, type: Class<T>): List<T> {
        if (view == null) return emptyList()
        val values = mutableListOf<T>()
        if (type.isInstance(view)) values += type.cast(view)
        if (view is ViewGroup) repeat(view.childCount) { values += findViews(view.getChildAt(it), type) }
        return values
    }

    private fun ensureWorkManager(context: android.content.Context) {
        runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
    }
}
