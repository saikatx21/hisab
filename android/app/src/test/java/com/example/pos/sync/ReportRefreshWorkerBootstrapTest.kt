package com.example.pos.sync

import androidx.work.Data
import androidx.work.ForegroundUpdater
import androidx.work.ProgressUpdater
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.utils.taskexecutor.SerialExecutor
import androidx.work.impl.utils.taskexecutor.TaskExecutor
import com.example.pos.BuildConfig
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.data.PosDb
import com.example.pos.net.PosApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.net.ServerSocket
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executor
import org.json.JSONArray
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
class ReportRefreshWorkerBootstrapTest {
    @Test
    fun freshCompanyDownloadsMastersAndIsReadyForOfflineReads() = runBlocking {
        val apiBase = "http://127.0.0.1:18765"
        assumeTrue("Run this integration test with -PapiBase=$apiBase", BuildConfig.API_BASE == apiBase)

        val companyId = "bootstrap-${UUID.randomUUID()}"
        val requests = mutableListOf<String>()
        val server = ServerSocket(18765)
        val serverThread = Thread {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: Exception) { break }
                socket.use { client ->
                    val input = client.getInputStream().bufferedReader()
                    val requestLine = input.readLine().orEmpty()
                    var header = input.readLine()
                    while (!header.isNullOrEmpty()) header = input.readLine()
                    val requestPath = requestLine.split(' ').getOrNull(1).orEmpty()
                    val path = requestPath.substringBefore('?')
                    synchronized(requests) { requests += requestPath }
                    val body = when {
                path == "/shop" -> shop(companyId)
                path == "/items" -> items()
                path == "/offline/gst-rates" -> gstRates(companyId)
                path == "/journal-accounts" -> accounts()
                 path == "/offline/opening-vouchers" -> openingVouchers(companyId)
                path == "/offline/stock-lots" -> fifoLots()
                path == "/offline/invoice-counter" -> invoiceCounter(companyId, requestPath.substringAfter('?', ""))
                 path == "/parties" -> parties()
                 path == "/expense-categories" -> "[{\"id\":7,\"name\":\"Rent\",\"account_code\":\"5100\",\"is_active\":1}]"
                 path == "/reports/order-transactions" -> purchaseOrders()
                 path == "/reports/order-items" -> purchaseOrderLines()
                 path == "/auth/logout" -> "{}"
                else -> "{}"
                    }.toByteArray(Charsets.UTF_8)
                    val output = client.getOutputStream()
                    output.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.UTF_8))
                    output.write(body)
                    output.flush()
                }
            }
        }
        serverThread.start()

        val app = RuntimeEnvironment.getApplication()
        installAdminSession(companyId)
        try {
            val result = ReportRefreshWorker(app, workerParameters()).doWork()
            assertEquals("Success", result.javaClass.simpleName)
            val retryResult = ReportRefreshWorker(app, workerParameters()).doWork()
            assertEquals("Success", retryResult.javaClass.simpleName)

            val dao = PosDb.get(app).dao()
            assertTrue(dao.localBootstrapState(companyId)?.ready == true)
            assertEquals("Tea", dao.product("tea")?.name)
            assertEquals(1800, dao.product("tea")?.gstRateBps)
            assertEquals(1800, dao.localProductGstRates(companyId).single().gstRateBps)
            assertEquals(14, dao.localLedgerAccounts(companyId).size)
            assertEquals(1, dao.allLocalFifoLots(companyId).size)
            assertEquals("10", dao.openLocalPurchaseOrders(companyId).single().orderId)
            assertEquals(
                listOf("tea" to (2_500L to 8_100L)),
                dao.localPurchaseOrderLines(companyId, "10").map {
                    it.productId to (it.quantityMilli to it.unitPricePaise)
                },
            )
            assertEquals(5_000L, dao.companyParties(companyId).single().openingBalancePaise)
            assertNotNull(dao.reportSnapshot(companyId, "local_party_tax_states"))
            assertEquals(
                listOf(com.example.pos.net.PosApi.ExpenseCategory(7, "Rent", "5100", true)),
                com.example.pos.ui.shell.ExpenseCategorySnapshotPolicy.decode(
                    dao.reportSnapshot(companyId, com.example.pos.ui.shell.ExpenseCategorySnapshotPolicy.CACHE_KEY)?.payload.orEmpty(),
                ),
            )
            assertEquals(
                mapOf("INV" to 1L, "RCV" to 1L, "RMA" to 1L),
                dao.localVoucherCounters(companyId).associate { it.series to it.nextNumber },
            )
            val savedSettings = JSONObject(dao.localShopSnapshot(companyId)?.settingsJson.orEmpty())
            assertEquals("INV", savedSettings.getString("offline_invoice_series"))
            assertEquals("09-01", savedSettings.getString("financial_year_start"))
            assertEquals("RMA", savedSettings.getString("credit_note_series"))
            assertEquals("Bootstrap Test Shop", savedSettings.getString("legal_name"))
             val partyOpening = dao.localLedgerVoucher(companyId, "offline-opening-voucher:101")
             assertEquals("party_opening_balance", partyOpening?.type)
             assertEquals(5_000L, partyOpening?.totalPaise)
             assertEquals(
                 listOf("1100" to 5_000L, "3200" to -5_000L),
                 dao.localLedgerLines(companyId, "offline-opening-voucher:101").map {
                     it.accountCode to (it.debitPaise - it.creditPaise)
                 },
             )
             val stockOpening = dao.localLedgerVoucher(companyId, "offline-opening-voucher:102")
             assertEquals("Opening stock tea", stockOpening?.narration)
             assertEquals(8_000L, stockOpening?.totalPaise)
             val openingLines = dao.localLedgerLines(companyId, "offline-opening-voucher:102")
             assertEquals(listOf("1200" to 8_000L, "3100" to -8_000L), openingLines.map {
                 it.accountCode to (it.debitPaise - it.creditPaise)
             })
             assertEquals(
                 openingLines.sumOf { it.debitPaise },
                 openingLines.sumOf { it.creditPaise },
             )
            assertTrue(
                synchronized(requests) {
                      listOf("/shop", "/items", "/offline/gst-rates", "/journal-accounts", "/offline/opening-vouchers", "/offline/stock-lots", "/offline/invoice-counter", "/parties", "/expense-categories", "/reports/order-transactions?type=purchase", "/reports/order-items?type=purchase")
                         .all { required -> requests.any { it.startsWith(required) } }
                },
            )
        } finally {
            PosApi.logout()
            server.close()
            serverThread.join(2_000)
        }
    }

    private fun installAdminSession(companyId: String) {
        val session = SessionAuthPolicy.Session(
            token = "bootstrap-test-token",
            userId = 1,
            username = "bootstrap-test",
            role = "admin",
            displayName = "Bootstrap test",
            companyId = companyId,
        )
        val setter = PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
        setter.isAccessible = true
        setter.invoke(PosApi, session)
    }

    private fun workerParameters(): WorkerParameters {
        val serialExecutor = object : SerialExecutor {
            override fun execute(command: Runnable) = command.run()
            override fun hasPendingTasks(): Boolean = false
        }
        val taskExecutor = object : TaskExecutor {
            override fun getMainThreadExecutor(): Executor = Executor { it.run() }
            override fun getSerialTaskExecutor(): SerialExecutor = serialExecutor
            override fun getTaskCoroutineDispatcher() = Dispatchers.IO
        }
        val progressUpdater = ProgressUpdater { _, _, _ -> immediateFuture() }
        val foregroundUpdater = ForegroundUpdater { _, _, _ -> immediateFuture() }
        return WorkerParameters(
            UUID.randomUUID(),
            Data.EMPTY,
            emptyList(),
            WorkerParameters.RuntimeExtras(),
            0,
            0,
            Executor { it.run() },
            taskExecutor,
            WorkerFactory.getDefaultWorkerFactory(),
            progressUpdater,
            foregroundUpdater,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun immediateFuture(): ListenableFuture<Void> = Futures.immediateVoidFuture() as ListenableFuture<Void>

    private fun shop(companyId: String) = JSONObject()
        .put("company_id", companyId)
        .put("state_code", "19")
        .put("price_mode", "inclusive")
        .put("round_off_enabled", true)
        .put("gst_registration", "regular")
        .put("bill_format", "58mm")
        .put("legal_name", "Bootstrap Test Shop")
        .toString()

    private fun items() = JSONArray().put(
        JSONObject()
            .put("id", "tea")
            .put("name", "Tea")
            .put("price_paise", 12000)
            .put("stock", "2.000")
            .put("kind", "good")
            .put("tax_code", "0902")
            .put("gst_rate_bps", 1800)
            .put("unit", "KG")
            .put("purchase_price_paise", 8000),
    ).toString()

    private fun gstRates(companyId: String) = JSONObject()
        .put("company_id", companyId)
        .put("page_size", 500)
        .put("next_after_id", JSONObject.NULL)
        .put("rates", JSONArray().put(
            JSONObject()
                .put("id", 1)
                .put("product_id", "tea")
                .put("gst_rate_bps", 1800)
                .put("effective_from", "2026-01-01"),
        ))
        .toString()

    private fun accounts(): String {
        val required = listOf(
            "1000" to "asset", "1010" to "asset", "1020" to "asset", "1100" to "asset", "1200" to "asset",
            "2100" to "liability", "2110" to "liability", "2120" to "liability",
            "3100" to "equity", "3200" to "equity",
            "4000" to "income", "4100" to "income", "5000" to "expense", "5900" to "expense",
        )
        return JSONArray().apply {
            required.forEach { (code, type) ->
                put(JSONObject().put("code", code).put("name", "Account $code").put("type", type))
            }
        }.toString()
    }

    private fun fifoLots() = JSONObject()
        .put("page_size", 500)
        .put("next_after_id", JSONObject.NULL)
        .put(
            "lots",
            JSONArray().put(
                JSONObject()
                    .put("id", 1)
                    .put("product_id", "tea")
                    .put("location_id", JSONObject.NULL)
                    .put("qty_remaining_milli", 2000)
                    .put("cost_remaining_paise", 8000)
                    .put("received_at", "2026-12-01T00:00:00Z"),
            ),
        )
        .toString()

    private fun openingVouchers(companyId: String) = JSONObject()
        .put("company_id", companyId)
        .put("page_size", 250)
        .put("next_after_id", JSONObject.NULL)
        .put(
            "vouchers",
            JSONArray()
                .put(openingVoucher(101, "party_opening_balance", "OB-C007", "Opening balance customer C007", "2026-04-01", "1100", 5_000, "3200", 5_000))
                .put(openingVoucher(102, "journal", "opening:tea:1", "Opening stock tea", "1970-01-02", "1200", 8_000, "3100", 8_000)),
        )
        .toString()

    private fun openingVoucher(
        id: Long,
        type: String,
        reference: String,
        narration: String,
        date: String,
        debitAccount: String,
        debitPaise: Long,
        creditAccount: String,
        creditPaise: Long,
    ) = JSONObject()
        .put("id", id)
        .put("type", type)
        .put("ref", reference)
        .put("narration", narration)
        .put("date", date)
        .put(
            "lines",
            JSONArray()
                .put(JSONObject().put("account_code", debitAccount).put("debit_paise", debitPaise).put("credit_paise", 0))
                .put(JSONObject().put("account_code", creditAccount).put("debit_paise", 0).put("credit_paise", creditPaise)),
        )

    private fun invoiceCounter(companyId: String, query: String): String {
        val businessDate = query.substringAfter("business_date=", "")
        val date = LocalDate.parse(businessDate)
        val startYear = if (date.monthValue >= 4) date.year else date.year - 1
        val financialYear = "%02d-%02d".format(startYear % 100, (startYear + 1) % 100)
        val billSettings = JSONObject()
            .put("legal_name", "Bootstrap Test Shop")
            .put("address", "Kolkata")
            .put("phone", "9000000000")
            .put("gstin", "")
            .put("gst_registration", "regular")
            .put("bill_format", "58mm")
            .put("print_time_on_invoices", true)
            .put("print_party_name_on_invoices", true)
            .put("print_place_of_supply_enabled", true)
            .put("count_label", "Qty")
            .put("bill_footer", "")
            .put("bill_footer_enabled", true)
        return JSONObject()
            .put("company_id", companyId)
            .put("business_date", businessDate)
            .put("financial_year", financialYear)
            .put("fy_start", "09-01")
            .put("series", "INV")
            .put("credit_note_series", "RMA")
            .put("credit_note_next_number", 1)
            .put("payment_in_series", "RCV")
            .put("payment_in_next_number", 1)
            .put("next_number", 1)
            .put("bill_settings", billSettings)
            .toString()
    }

    private fun parties() = JSONArray().put(
        JSONObject()
            .put("id", 7)
            .put("code", "C007")
            .put("name", "Opening Customer")
            .put("party_type", "customer")
            .put("opening_balance_paise", 5000)
            .put("opening_balance_dir", "dr")
            .put("opening_balance_as_on", "2026-04-01")
            .put("state_code", "19"),
    ).toString()

    private fun purchaseOrders() = JSONObject()
        .put("orders", JSONArray().put(
            JSONObject()
                .put("id", 10)
                .put("order_type", "purchase")
                .put("document_kind", "order")
                .put("document_no", "PO/26-27/1")
                .put("order_date", "2026-12-26")
                .put("delivery_date", JSONObject.NULL)
                .put("status", "open")
                .put("party_id", 4)
                .put("party_name", "Supplier")
                .put("client_ref", "po-ref-1")
                .put("subtotal_paise", 20_250),
        ))
        .put("has_more", false)
        .toString()

    private fun purchaseOrderLines() = JSONObject()
        .put("items", JSONArray().put(
            JSONObject()
                .put("order_id", 10)
                .put("line_no", 1)
                .put("product_id", "tea")
                .put("product_name", "Tea")
                .put("unit", "KG")
                .put("quantity_milli", 2_500)
                .put("unit_price_paise", 8_100)
                .put("line_subtotal_paise", 20_250),
        ))
        .put("has_more", false)
        .toString()
}
