package com.example.pos.ui.shell

import android.view.View
import android.view.ViewGroup
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.pos.R
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.data.LocalBootstrapStateEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.PosDb
import com.example.pos.data.ProductEntity
import com.example.pos.net.PosApi
import com.example.pos.stock.StockAdjustPolicy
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
class StockFragmentLocalStockInRobolectricTest {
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
                PosApi::class.java.getDeclaredField(name).apply { isAccessible = true }.set(PosApi, null)
            }
        }
    }

    @Test
    fun stockInPostsOfflineAndItemHistoryShowsDirectionAndInputValue() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        previousKeyStoreProvider = Security.getProvider("AndroidKeyStore")
        Security.removeProvider("AndroidKeyStore")
        MemoryAndroidKeyStoreEntries.entries.clear()
        MemoryAndroidKeyStoreEntries.provision(KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair())
        Security.insertProviderAt(MemoryAndroidKeyStoreProvider(), 1)
        installedKeyStoreProvider = true
        runCatching { WorkManager.getInstance(app) }.getOrElse { WorkManager.initialize(app, Configuration.Builder().build()) }

        val scope = "local-stock-in-ui-${UUID.randomUUID()}"
        val session = SessionAuthPolicy.Session("local-stock-in-token", 7, "local-stock-in", "admin", "Stock In UI", scope)
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }.invoke(PosApi, session)
        PosApi::class.java.getDeclaredField("persistenceContext").apply { isAccessible = true }.set(PosApi, app)
        assertTrue(!PosApi.configured)
        PosDb.switchCatalogScope(app, scope)
        val dao = PosDb.get(app).dao()
        dao.upsertLocalBootstrapState(LocalBootstrapStateEntity(scope, ready = true, completedAtMillis = 1))
        dao.upsertProducts(listOf(ProductEntity("stock-in-item", "Offline Stock Item", 100, 5_000)))
        dao.insertLocalLedgerAccounts(
            listOf(
                LocalLedgerAccountEntity(scope, "1200", "Stock in Hand", "asset"),
                LocalLedgerAccountEntity(scope, "3100", "Opening Stock Adjustment", "equity"),
            ),
        )
        val keys = OfflineDeviceKeyStore(app)
        val identity = requireNotNull(keys.createIdentity())
        keys.rememberWriterAssignment(scope, identity.deviceId, 7, "admin", "active", true)
        assertTrue(keys.isApprovedPrimaryWriter(scope, 7))

        val controller = Robolectric.buildActivity(ShellActivity::class.java).setup()
        try {
            val activity = controller.get()
            activity.navigateTo(ShellDestination.STOCK)
            ShadowLooper.idleMainLooper()
            val stock = activity.supportFragmentManager.findFragmentByTag(ShellDestination.STOCK.name) as StockFragment
            val catalogue = findView<RecyclerView>(stock.requireView(), R.id.catalogue_list)
            waitUntil("one item in the stock catalogue") { catalogue.adapter?.itemCount == 1 }
            // Bind the row explicitly when Robolectric has not laid out the RecyclerView yet.
            val adapter = catalogue.adapter as CatalogAdapter
            val holder = adapter.createViewHolder(catalogue, adapter.getItemViewType(0))
            adapter.bindViewHolder(holder, 0)
            assertEquals("Offline Stock Item", holder.binding.name.text.toString())
            findView<View>(stock.requireView(), R.id.stock_quick_actions).performClick()
            waitForDialog(activity.getString(R.string.stock_adjust_action))
            val actions = requireNotNull(ShadowDialog.getLatestDialog()).window!!.decorView
            val labels = arrayListOf<View>()
            actions.findViewsWithText(labels, activity.getString(R.string.stock_adjust_action), View.FIND_VIEWS_WITH_TEXT)
            val tile = generateSequence(labels.single()) { it.parent as? View }.first { it.isClickable }
            tile.performClick()
            waitForDialog("Offline Stock Item")
            clickListItem(0)
            waitForDialog("Adjust Stock")
            val adjustment = requireNotNull(ShadowDialog.getLatestDialog()) as androidx.appcompat.app.AlertDialog
            val form = adjustment.window!!.decorView
            val inbound = findView<com.google.android.material.button.MaterialButton>(form, R.id.adjust_in)
            val costLayout = findView<View>(form, R.id.adjust_cost_layout)
            assertEquals(View.GONE, costLayout.visibility)
            inbound.performClick()
            assertTrue("Stock In must stay selected for an approved writer", inbound.isChecked)
            assertEquals(View.VISIBLE, costLayout.visibility)
            findView<EditText>(adjustment.window!!.decorView, R.id.adjust_qty).setText("1.5")
            val reason = findView<AutoCompleteTextView>(adjustment.window!!.decorView, R.id.adjust_reason)
            val found = activity.getString(R.string.adjust_reason_found)
            val index = (0 until reason.adapter.count).single { reason.adapter.getItem(it) == found }
            val choices = android.widget.ListView(activity)
            reason.setText(found, false)
            requireNotNull(reason.onItemClickListener).onItemClick(
                choices, reason.adapter.getView(index, null, choices), index, reason.adapter.getItemId(index),
            )
            assertEquals("found", reason.tag)
            findView<EditText>(adjustment.window!!.decorView, R.id.adjust_cost).setText("45000000.00")
            adjustment.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick()
            waitUntil("a posted stock-in adjustment") {
                dao.localStockAdjustments(scope, "stock-in-item", 10).singleOrNull()?.status == "posted"
            }

            val source = dao.localStockAdjustments(scope, "stock-in-item", 10).single()
            assertEquals("in", source.direction)
            assertEquals(4_500_000_000L, source.inputCostPaise)
            assertEquals(6_500L, dao.product("stock-in-item")?.stockMilli)
            assertEquals(1_500L, dao.fifoLots(scope, "stock-in-item").single().qtyRemainingMilli)
            assertEquals(4_500_000_000L, dao.fifoLots(scope, "stock-in-item").single().costRemainingPaise)
            val lines = dao.localLedgerLines(scope, source.clientRef)
            assertEquals(4_500_000_000L, lines.single { it.accountCode == "1200" }.debitPaise)
            assertEquals(4_500_000_000L, lines.single { it.accountCode == "3100" }.creditPaise)

            activity.openItemDetails(dao.product("stock-in-item")!!)
            waitUntil("the item history entry") { allText(activity.window.decorView).contains("found") }
            val visible = allText(activity.window.decorView)
            assertTrue(visible.contains("Stock In"))
            assertTrue(visible.contains("found"))
            assertTrue(visible.contains("₹45000000.00"))
            assertTrue(!visible.contains("₹₹"))
        } finally {
            controller.pause().stop().destroy()
            PosDb.switchCatalogScope(app, null)
        }
    }

    private fun clickListItem(index: Int) {
        val dialog = requireNotNull(ShadowDialog.getLatestDialog())
        val list = findView<android.widget.ListView>(dialog.window!!.decorView)
        list.performItemClick(list.getChildAt(index), index, list.adapter.getItemId(index))
    }

    private suspend fun waitForDialog(text: String) = waitUntil("dialog containing $text") {
        ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.let { allText(it.window!!.decorView).contains(text, true) } == true
    }

    private suspend fun waitUntil(expected: String, predicate: suspend () -> Boolean) {
        repeat(150) {
            ShadowLooper.idleMainLooper()
            if (predicate()) return
            Thread.sleep(20)
        }
        val dialog = ShadowDialog.getLatestDialog()?.window?.decorView?.let(::allText)
        assertTrue("Timed out waiting for $expected. Dialog contents: $dialog", predicate())
    }

    private inline fun <reified T : View> findView(root: View, id: Int? = null): T =
        findViewRecursive(root, T::class.java, id) ?: error("View with id $id was not found")

    private fun <T : View> findViewRecursive(root: View, type: Class<T>, id: Int?): T? {
        if ((id == null || root.id == id) && type.isInstance(root)) return type.cast(root)
        if (root is ViewGroup) for (index in 0 until root.childCount) {
            findViewRecursive(root.getChildAt(index), type, id)?.let { return it }
        }
        return null
    }

    private fun allText(view: View): String = buildString {
        fun collect(node: View) {
            if (node is TextView) append(node.text?.toString().orEmpty()).append('\n')
            if (node is ViewGroup) for (index in 0 until node.childCount) collect(node.getChildAt(index))
        }
        collect(view)
    }
}
