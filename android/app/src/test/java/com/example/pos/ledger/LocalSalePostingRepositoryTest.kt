package com.example.pos.ledger

import com.example.pos.data.LocalBootstrapStateEntity
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.LocalGrnEntity
import com.example.pos.data.LocalGrnLineEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalSaleDocumentEntity
import com.example.pos.data.LocalSaleVerificationOutboxEntity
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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LocalSalePostingRepositoryTest {
    @Test fun verifierOutboxIncludesEverySaleWhenDayExceedsOneHundredRows() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val scope = "company-large-day-" + UUID.randomUUID()
        val db = PosDb.open(app, "local-sale-large-day.db")
        try {
            val dao = db.dao()
            suspend fun insertSale(rowScope: String, clientRef: String, sequence: Long, createdAtMillis: Long) {
                dao.insertLocalSaleDocument(
                    LocalSaleDocumentEntity(
                        scope = rowScope,
                        clientRef = clientRef,
                        businessDate = "2026-12-18",
                        documentNumber = "INV/26-27/" + sequence.toString().padStart(4, '0'),
                        totalPaise = 10_000L,
                        paymentMode = "cash",
                        partyId = null,
                        sourceJson = "{}",
                        calculationJson = "{}",
                        createdAtMillis = createdAtMillis,
                        deviceId = "a".repeat(64),
                        deviceSequence = sequence,
                    ),
                )
                dao.insertLocalSaleOutbox(
                    LocalSaleVerificationOutboxEntity(
                        scope = rowScope,
                        clientRef = clientRef,
                        businessDate = "2026-12-18",
                        createdAtMillis = createdAtMillis,
                    ),
                )
            }
            repeat(101) { index ->
                val sequence = index + 1L
                val clientRef = "large-day-sale-" + sequence
                insertSale(scope, clientRef, sequence, 2_000L + sequence)
            }
            insertSale("company-other", "foreign-sale", 1L, 3_000L)
            insertSale(scope, "after-cutoff-sale", 102L, 10_001L)

            val rows = dao.localSaleVerificationDay(scope, "2026-12-18", 10_000L)
            assertEquals(101, rows.size)
            assertEquals("large-day-sale-1", rows.first().clientRef)
            assertEquals("large-day-sale-101", rows.last().clientRef)
            assertEquals(false, rows.any { it.clientRef == "foreign-sale" || it.clientRef == "after-cutoff-sale" })
        } finally {
            db.close()
        }
    }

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

    @Test fun costPendingFifoLotBlocksSaleBeforeAnyPostingWrites() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val db = PosDb.open(app, "local-sale-cost-pending-block.db")
        val scope = "company-cost-pending"
        val draft = LocalSalePostingDraft(
            scope = scope,
            deviceId = "b".repeat(64),
            clientRef = "sale-cost-pending-blocked",
            businessDate = "2026-12-18",
            financialYear = "26-27",
            invoiceSeries = "INV",
            createdAtMillis = 3_000L,
            totalPaise = 10_000L,
            paymentMode = "cash",
            goodsTaxablePaise = 8_475L,
            serviceTaxablePaise = 0L,
            cgstPaise = 762L,
            sgstPaise = 763L,
            igstPaise = 0L,
            roundOffPaise = 0L,
            sourceJson = "{}",
            calculationJson = "{}",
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
                listOf(LocalFifoLotEntity(scope, 41L, "tea", null, 1_000L, 0L, "2026-12-01T00:00:00Z", costPending = true)),
            )
            dao.insertLocalVoucherCounter(LocalVoucherCounterEntity(scope, "26-27", "INV", 1L))

            assertThrows(IllegalStateException::class.java) {
                runBlocking { LocalSalePostingRepository(db).post(draft) }
            }
            assertEquals(1_000L, dao.product("tea")?.stockMilli)
            assertEquals(1_000L, dao.allLocalFifoLots(scope).single().qtyRemainingMilli)
            assertEquals(null, dao.localSaleDocument(scope, draft.clientRef))
            assertEquals(null, dao.localLedgerVoucher(scope, draft.clientRef))
            assertEquals(1L, dao.localVoucherCounters(scope).single().nextNumber)
        } finally {
            db.close()
        }
    }

    @Test fun onlyPersistedOwnerApprovedPendingCostOverrideAllowsSale() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val db = PosDb.open(app, "local-sale-cost-pending-approved.db")
        val scope = "company-cost-pending-approved"
        val draft = LocalSalePostingDraft(
            scope = scope,
            deviceId = "c".repeat(64),
            clientRef = "sale-cost-pending-approved",
            businessDate = "2026-12-18",
            financialYear = "26-27",
            invoiceSeries = "INV",
            createdAtMillis = 4_000L,
            totalPaise = 10_000L,
            paymentMode = "cash",
            goodsTaxablePaise = 8_475L,
            serviceTaxablePaise = 0L,
            cgstPaise = 762L,
            sgstPaise = 763L,
            igstPaise = 0L,
            roundOffPaise = 0L,
            sourceJson = "{}",
            calculationJson = "{}",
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
                listOf(LocalFifoLotEntity(scope, 42L, "tea", null, 1_000L, 0L, "2026-12-01T00:00:00Z", costPending = true)),
            )
            dao.insertLocalGrn(
                LocalGrnEntity(scope, "grn-cost-pending", 4, "2026-12-01", "GRN-cost-pending", "{}", 0, 1, 2_000L),
            )
            dao.insertLocalGrnLines(
                listOf(
                    LocalGrnLineEntity(
                        scope = scope,
                        grnClientRef = "grn-cost-pending",
                        lineNumber = 1,
                        productId = "tea",
                        quantityMilli = 1_000L,
                        unitCostPaise = 0L,
                        totalCostPaise = 0L,
                        costSource = "cost_pending",
                        costPending = true,
                        lotId = 42L,
                        ownerApproved = true,
                        ownerApprovalReason = "Sale before invoice approved",
                        allowPendingSale = true,
                    ),
                ),
            )
            dao.insertLocalVoucherCounter(LocalVoucherCounterEntity(scope, "26-27", "INV", 1L))

            assertEquals(LocalSalePostResult.POSTED, LocalSalePostingRepository(db).post(draft))
            assertEquals(0L, dao.product("tea")?.stockMilli)
            assertEquals(0L, dao.allLocalFifoLots(scope).single().qtyRemainingMilli)
            assertEquals(0L, dao.localSaleFifoAllocations(scope, draft.clientRef).single().costPaise)
            assertEquals(2L, dao.localVoucherCounters(scope).single().nextNumber)
        } finally {
            db.close()
        }
    }
}
