package com.example.pos.ledger

import com.example.pos.data.LocalBootstrapStateEntity
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalVoucherCounterEntity
import com.example.pos.data.PosDb
import com.example.pos.data.ProductEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LocalSalePostingRepositoryTest {
    @Test fun offlineSaleCommitsInvoiceLedgerFifoAndOutboxAtomicallyAndRetryIsIdempotent() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        var db = PosDb.open(app, "local-sale-atomic.db")
        val scope = "company-a"
        val deviceId = "a".repeat(64)
        val draft = LocalSalePostingDraft(
            scope = scope,
            deviceId = deviceId,
            clientRef = "sale-offline-1",
            businessDate = "2026-12-18",
            financialYear = "26-27",
            invoiceSeries = "INV",
            createdAtMillis = 2_000L,
            totalPaise = 10_000L,
            paymentMode = "cash",
            goodsTaxablePaise = 8_475L,
            serviceTaxablePaise = 0L,
            cgstPaise = 762L,
            sgstPaise = 763L,
            igstPaise = 0L,
            roundOffPaise = 0L,
            sourceJson = "{\"id\":\"sale-offline-1\"}",
            calculationJson = "{\"total_paise\":10000}",
            lines = listOf(LocalSalePostingLine("tea", "good", 1_000L)),
        )
        try {
            val dao = db.dao()
            dao.upsertLocalBootstrapState(LocalBootstrapStateEntity(scope, true, 1_000L))
            dao.replaceCatalogWhenLocalSalesAreClear(scope, listOf(ProductEntity("tea", "Tea", 12_000, 1_000L, "good")))
            dao.insertLocalLedgerAccounts(
                listOf(
                    "1000" to "asset", "1200" to "asset", "2100" to "liability", "2110" to "liability",
                    "2120" to "liability", "4000" to "income", "4100" to "income", "5000" to "expense",
                    "5900" to "expense",
                ).map { (code, type) -> LocalLedgerAccountEntity(scope, code, "Account $code", type) },
            )
            dao.upsertLocalFifoLots(
                listOf(LocalFifoLotEntity(scope, 1L, "tea", null, 1_000L, 3_000L, "2026-12-01T00:00:00Z")),
            )
            dao.insertLocalVoucherCounter(LocalVoucherCounterEntity(scope, "26-27", "INV", 1L))

            assertEquals(LocalSalePostResult.POSTED, LocalSalePostingRepository(db).post(draft))
            assertEquals(LocalSalePostResult.ALREADY_POSTED, LocalSalePostingRepository(db).post(draft))
            assertThrows(LocalSaleIdentityConflict::class.java) {
                runBlocking { LocalSalePostingRepository(db).post(draft.copy(totalPaise = 10_001L)) }
            }
            assertEquals(0L, dao.product("tea")?.stockMilli)
            assertEquals(0L, dao.allLocalFifoLots(scope).single().qtyRemainingMilli)
            assertEquals(0L, dao.allLocalFifoLots(scope).single().costRemainingPaise)
            assertEquals(3_000L, dao.localSaleFifoAllocations(scope, draft.clientRef).single().costPaise)
            assertEquals(1, dao.localSaleVerificationDay(scope, draft.businessDate, 3_000L).size)
            assertEquals(2L, dao.localVoucherCounters(scope).single().nextNumber)
            val voucher = requireNotNull(dao.localLedgerVoucher(scope, draft.clientRef))
            assertEquals("INV/26-27/0001", voucher.reference)
            assertEquals(6, voucher.lineCount)
            assertEquals(13_000L, voucher.totalPaise)
        } finally {
            db.close()
        }

        db = PosDb.open(app, "local-sale-atomic.db")
        try {
            assertEquals(10_000L, db.dao().localSaleDocument(scope, draft.clientRef)?.totalPaise)
            assertEquals(1, db.dao().localSaleVerificationDay(scope, draft.businessDate, 3_000L).size)
            assertEquals(0L, db.dao().product("tea")?.stockMilli)
        } finally {
            db.close()
        }
    }
}
