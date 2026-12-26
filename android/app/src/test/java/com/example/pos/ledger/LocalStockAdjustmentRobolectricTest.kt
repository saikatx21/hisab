package com.example.pos.ledger

import com.example.pos.data.LocalBootstrapStateEntity
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.PosDb
import com.example.pos.data.ProductEntity
import com.example.pos.stock.StockAdjustPolicy
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalStockAdjustmentRobolectricTest {
    private val databases = mutableListOf<PosDb>()

    @After
    fun closeDatabases() {
        databases.forEach(PosDb::close)
    }

    @Test
    fun pendingRetryPostsOnce() = runBlocking {
        val dbName = "sa-${UUID.randomUUID()}.db"
        val db = database(dbName)
        val dao = db.dao()
        seedCompany(db, "company-a", stockMilli = 5_000)
        seedCompany(db, "company-b", stockMilli = 5_000)
        dao.upsertLocalFifoLots(
            listOf(
                lot("company-a", 1, 1_000, 1_001),
                lot("company-a", 2, 2_000, 3_000),
                lot("company-b", 1, 5_000, 9_000),
            ),
        )
        val draft = draft("company-a", "adjust-1", qtyMilli = 1_500)
        val repository = LocalLedgerRepository(db)

        assertEquals(LocalStockAdjustmentPrepareResult.READY, repository.prepareLocalStockAdjustment(draft))
        assertEquals("pending", dao.localStockAdjustment("company-a", "adjust-1")?.status)
        assertFalse(dao.replaceFifoLotSnapshotWhenPostingHasNotStarted(
            "company-a", listOf(lot("company-a", 1, 9_000, 90_000)),
        ))
        assertFalse(dao.replaceLocalLedgerAccountsWhenPostingHasNotStarted(
            "company-a",
            listOf(
                LocalLedgerAccountEntity("company-a", "1200", "Stock in Hand", "asset"),
                LocalLedgerAccountEntity("company-a", "5100", "Goods Written Off", "expense"),
            ),
        ))
        assertFalse(dao.replaceCatalogWhenSalesQueueIsClear(
            "company-a", listOf(ProductEntity("item-1", "Item 1 refreshed", 100, 9_000)),
        ))
        db.close() // Simulate process death after the retry identity is durable.
        val reopened = database(dbName)
        val reopenedRepository = LocalLedgerRepository(reopened)
        assertEquals(LocalLedgerPostResult.POSTED, reopenedRepository.postLocalStockAdjustment(draft))
        assertEquals(LocalStockAdjustmentPrepareResult.ALREADY_POSTED, reopenedRepository.prepareLocalStockAdjustment(draft))
        assertEquals(LocalLedgerPostResult.ALREADY_POSTED, reopenedRepository.postLocalStockAdjustment(draft))

        val reopenedDao = reopened.dao()
        assertEquals(3_500L, reopenedDao.product("item-1")?.stockMilli)
        val remainingLots = reopenedDao.allLocalFifoLots("company-a")
        assertEquals(0L, remainingLots.single { it.lotId == 1L }.qtyRemainingMilli)
        assertEquals(1_500L, remainingLots.single { it.lotId == 2L }.qtyRemainingMilli)
        assertEquals(2_250L, remainingLots.single { it.lotId == 2L }.costRemainingPaise)
        assertEquals(1_751L, reopenedDao.localStockAdjustment("company-a", "adjust-1")?.fifoCostPaise)
        assertEquals(1_751L, reopenedDao.localLedgerVoucher("company-a", "adjust-1")?.totalPaise)
        val lines = reopenedDao.localLedgerLines("company-a", "adjust-1")
        assertEquals(1_751L, lines.single { it.accountCode == "5100" }.debitPaise)
        assertEquals(1_751L, lines.single { it.accountCode == "1200" }.creditPaise)
        assertEquals("posted", reopenedDao.localStockAdjustments("company-a", "item-1").single().status)
        assertEquals(emptyList<com.example.pos.data.LocalStockAdjustmentEntity>(), reopenedDao.localStockAdjustments("company-b", "item-1"))

        assertThrows(LocalStockAdjustmentIdentityConflict::class.java) {
            runBlocking { reopenedRepository.prepareLocalStockAdjustment(draft.copy(quantityMilli = 1_000)) }
        }
        Unit
    }

    @Test
    fun missingAccountRollsBackStock() = runBlocking {
        val db = database()
        val dao = db.dao()
        seedCompany(db, "company-a", stockMilli = 2_000, includeWriteOff = false)
        dao.upsertLocalFifoLots(listOf(lot("company-a", 1, 2_000, 4_000)))
        val draft = draft("company-a", "adjust-rollback", qtyMilli = 1_000)
        val repository = LocalLedgerRepository(db)
        repository.prepareLocalStockAdjustment(draft)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.postLocalStockAdjustment(draft) }
        }

        assertEquals(2_000L, dao.product("item-1")?.stockMilli)
        assertEquals(2_000L, dao.allLocalFifoLots("company-a").single().qtyRemainingMilli)
        assertEquals("pending", dao.localStockAdjustment("company-a", "adjust-rollback")?.status)
        assertEquals(null, dao.localLedgerVoucher("company-a", "adjust-rollback"))
    }

    @Test
    fun physicalShrinkageIsRejectedBeforeRetryOrLedgerWrites() = runBlocking {
        val db = database()
        val dao = db.dao()
        seedCompany(db, "company-a", stockMilli = 2_000)
        dao.upsertLocalFifoLots(listOf(lot("company-a", 1, 2_000, 4_000)))
        val draft = draft("company-a", "adjust-physical-loss", qtyMilli = 1_000).copy(reason = "shrinkage")

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { LocalLedgerRepository(db).prepareLocalStockAdjustment(draft) }
        }
        assertEquals(null, dao.localStockAdjustment("company-a", draft.clientRef))
        assertEquals(null, dao.localLedgerVoucher("company-a", draft.clientRef))
        assertEquals(2_000L, dao.product("item-1")?.stockMilli)
        assertEquals(2_000L, dao.fifoLots("company-a", "item-1").single().qtyRemainingMilli)
    }

    @Test
    fun inboundRetryPostsExactCostLotAndStockOnceWithinCompanyScope() = runBlocking {
        val db = database()
        val dao = db.dao()
        seedCompany(db, "company-a", stockMilli = 5_000)
        seedCompany(db, "company-b", stockMilli = 5_000)
        dao.upsertLocalFifoLots(listOf(lot("company-b", 1, 5_000, 9_000)))
        val draft = draft("company-a", "stock-in-1", qtyMilli = 1_500).copy(
            direction = StockAdjustPolicy.Direction.IN,
            reason = "found",
            inputCostPaise = 2_501,
        )
        val repository = LocalLedgerRepository(db)

        assertEquals(LocalStockAdjustmentPrepareResult.READY, repository.prepareLocalStockAdjustment(draft))
        assertEquals(LocalLedgerPostResult.POSTED, repository.postLocalStockAdjustment(draft))
        assertEquals(LocalStockAdjustmentPrepareResult.ALREADY_POSTED, repository.prepareLocalStockAdjustment(draft))
        assertEquals(LocalLedgerPostResult.ALREADY_POSTED, repository.postLocalStockAdjustment(draft))
        assertEquals(6_500L, dao.product("item-1")?.stockMilli)
        val companyALots = dao.fifoLots("company-a", "item-1")
        assertEquals(1, companyALots.size)
        assertEquals(1_500L, companyALots.single().qtyRemainingMilli)
        assertEquals(2_501L, companyALots.single().costRemainingPaise)
        assertEquals(5_000L, dao.fifoLots("company-b", "item-1").single().qtyRemainingMilli)
        assertEquals(null, dao.localStockAdjustment("company-b", "stock-in-1"))

        val source = dao.localStockAdjustment("company-a", "stock-in-1")!!
        assertEquals("in", source.direction)
        assertEquals(2_501L, source.inputCostPaise)
        assertEquals(null, source.fifoCostPaise)
        assertEquals(2_501L, dao.localLedgerVoucher("company-a", "stock-in-1")?.totalPaise)
        assertEquals(
            listOf(LocalJournalLine("1200", 2_501, 0), LocalJournalLine("3100", 0, 2_501)),
            dao.localLedgerLines("company-a", "stock-in-1").map { LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise) },
        )
        assertThrows(LocalStockAdjustmentIdentityConflict::class.java) {
            runBlocking { repository.prepareLocalStockAdjustment(draft.copy(inputCostPaise = 2_502)) }
        }
        Unit
    }

    @Test
    fun inboundVoucherConflictRollsBackStockAndLotMutation() = runBlocking {
        val db = database()
        val dao = db.dao()
        seedCompany(db, "company-a", stockMilli = 2_000)
        val draft = draft("company-a", "stock-in-rollback", qtyMilli = 1_000).copy(
            direction = StockAdjustPolicy.Direction.IN,
            reason = "recount_up",
            inputCostPaise = 500,
        )
        val repository = LocalLedgerRepository(db)
        repository.prepareLocalStockAdjustment(draft)
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_stock_adjustment_close BEFORE UPDATE ON local_stock_adjustments " +
                "WHEN NEW.client_ref = 'stock-in-rollback' BEGIN SELECT RAISE(ABORT, 'test rollback'); END",
        )

        assertThrows(RuntimeException::class.java) {
            runBlocking { repository.postLocalStockAdjustment(draft) }
        }
        assertEquals(2_000L, dao.product("item-1")?.stockMilli)
        assertEquals(emptyList<LocalFifoLotEntity>(), dao.fifoLots("company-a", "item-1"))
        assertEquals("pending", dao.localStockAdjustment("company-a", "stock-in-rollback")?.status)
        assertEquals(null, dao.localLedgerVoucher("company-a", "stock-in-rollback"))
    }

    private fun database(name: String = "sa-${UUID.randomUUID()}.db"): PosDb = PosDb.open(
        RuntimeEnvironment.getApplication(),
        name,
    ).also(databases::add)

    private suspend fun seedCompany(
        db: PosDb,
        scope: String,
        stockMilli: Long,
        includeWriteOff: Boolean = true,
        includeOpeningAdjustment: Boolean = true,
    ) {
        val dao = db.dao()
        dao.upsertLocalBootstrapState(LocalBootstrapStateEntity(scope, ready = true, completedAtMillis = 1))
        dao.upsertProducts(listOf(ProductEntity("item-1", "Item 1", 100, stockMilli)))
        dao.insertLocalLedgerAccounts(
            buildList {
                add(LocalLedgerAccountEntity(scope, "1200", "Stock in Hand", "asset"))
                if (includeWriteOff) add(LocalLedgerAccountEntity(scope, "5100", "Goods Written Off", "expense"))
                if (includeOpeningAdjustment) add(LocalLedgerAccountEntity(scope, "3100", "Opening Stock Adjustment", "equity"))
            },
        )
    }

    private fun draft(scope: String, ref: String, qtyMilli: Long) = LocalStockAdjustmentDraft(
        scope = scope,
        clientRef = ref,
        productId = "item-1",
        quantityMilli = qtyMilli,
        reason = "recount_down",
        date = "2026-12-20",
        narration = "count correction",
        actorUserId = 7,
        postedAtMillis = 10,
    )

    private fun lot(scope: String, id: Long, qty: Long, cost: Long) = LocalFifoLotEntity(
        scope = scope,
        lotId = id,
        productId = "item-1",
        locationId = null,
        qtyRemainingMilli = qty,
        costRemainingPaise = cost,
        receivedAt = "2026-01-0$id",
    )
}
