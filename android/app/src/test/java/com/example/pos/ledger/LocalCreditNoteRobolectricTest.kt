package com.example.pos.ledger

import com.example.pos.data.LocalBootstrapStateEntity
import com.example.pos.data.LocalCreditNoteEntity
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalSaleDocumentEntity
import com.example.pos.data.LocalSaleFifoAllocationEntity
import com.example.pos.data.LocalVoucherCounterEntity
import com.example.pos.data.PosDb
import com.example.pos.data.ProductEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalCreditNoteRobolectricTest {
    private val databases = mutableListOf<PosDb>()

    @After
    fun closeDatabases() = databases.forEach(PosDb::close)

    @Test
    fun partialAndFinalReturnsRestoreOriginalFifoAndPostOnceOffline() = runBlocking {
        val db = database()
        val dao = db.dao()
        val scope = "company-a"
        val saleRef = "sale-local-1"
        seed(db, scope)
        dao.insertLocalSaleDocument(
            LocalSaleDocumentEntity(
                scope = scope,
                clientRef = saleRef,
                businessDate = "2026-12-20",
                documentNumber = "A/26-27/0001",
                totalPaise = 1_180L,
                paymentMode = "cash",
                partyId = null,
                sourceJson = "{\"source\":\"test\"}",
                calculationJson = """{"total_paise":1180,"round_off_paise":0,"lines":[{"product_id":"item-1","kind":"good","quantity_milli":2000,"taxable_paise":1000,"cgst_paise":0,"sgst_paise":0,"igst_paise":180}]}""",
                createdAtMillis = 100L,
            ),
        )
        dao.insertLocalSaleFifoAllocations(
            listOf(LocalSaleFifoAllocationEntity(scope, saleRef, 0, 0, 1L, 2_000L, 1_000L)),
        )
        LocalLedgerRepository(db).post(
            LocalJournalVoucherDraft(scope, saleRef, "sale", "A/26-27/0001", "Sale", "2026-12-20", 100L, 7),
            LocalSaleVoucherPolicy.build(1_180L, 1_000L, 0L, 0L, 0L, 180L, 0L, 1_000L, "cash"),
        )
        val repository = LocalCreditNotePostingRepository(db)
        val first = draft(scope, "cn-1", saleRef, quantityMilli = 1_000L)

        val firstPosted = repository.post(first)
        assertEquals(LocalLedgerPostResult.POSTED, firstPosted.ledgerResult)
        assertEquals("CN/26-27/0001", firstPosted.documentNumber)
        assertEquals(9_000L, dao.product("item-1")?.stockMilli)
        assertEquals(1_000L, dao.allLocalFifoLots(scope).single().qtyRemainingMilli)
        assertEquals(500L, dao.allLocalFifoLots(scope).single().costRemainingPaise)
        assertEquals(1_090L, dao.localLedgerVoucher(scope, first.clientRef)?.totalPaise)
        assertEquals(1_090L, dao.localLedgerLines(scope, first.clientRef).sumOf { it.debitPaise })
        assertEquals(1_090L, dao.localLedgerLines(scope, first.clientRef).sumOf { it.creditPaise })
        assertEquals(LocalLedgerPostResult.ALREADY_POSTED, repository.post(first).ledgerResult)
        assertThrows(LocalCreditNoteIdentityConflict::class.java) {
            runBlocking { repository.post(first.copy(lines = listOf(LocalCreditNoteLineRequest(0, 500L)))) }
        }
        assertThrows(LocalCreditNoteIdentityConflict::class.java) {
            runBlocking { repository.post(first.copy(actorUserId = 8)) }
        }

        val second = draft(scope, "cn-2", saleRef, quantityMilli = 1_000L)
        val secondPosted = repository.post(second)
        assertEquals(LocalLedgerPostResult.POSTED, secondPosted.ledgerResult)
        assertEquals("CN/26-27/0002", secondPosted.documentNumber)
        assertEquals(10_000L, dao.product("item-1")?.stockMilli)
        assertEquals(2_000L, dao.allLocalFifoLots(scope).single().qtyRemainingMilli)
        assertEquals(1_000L, dao.allLocalFifoLots(scope).single().costRemainingPaise)
        assertEquals(1_180L, dao.localCreditNotesForSale(scope, saleRef).sumOf(LocalCreditNoteEntity::totalPaise))
        assertEquals(3L, dao.nextLocalVoucherNumber(scope, "26-27", "CN"))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.post(draft(scope, "cn-over", saleRef, quantityMilli = 1_000L)) }
        }
        assertEquals(3L, dao.nextLocalVoucherNumber(scope, "26-27", "CN"))
    }

    @Test
    fun crossCompanySaleReferenceIsNotVisibleToPostingCompany() = runBlocking {
        val db = database()
        val dao = db.dao()
        seed(db, "company-a")
        dao.insertLocalSaleDocument(
            LocalSaleDocumentEntity(
                scope = "company-b",
                clientRef = "sale-private-to-b",
                businessDate = "2026-12-20",
                documentNumber = "B/26-27/0001",
                totalPaise = 1_180L,
                paymentMode = "cash",
                partyId = null,
                sourceJson = "{}",
                calculationJson = """{"total_paise":1180,"round_off_paise":0,"lines":[{"product_id":"item-1","kind":"good","quantity_milli":2000,"taxable_paise":1000,"cgst_paise":0,"sgst_paise":0,"igst_paise":180}]}""",
                createdAtMillis = 100L,
            ),
        )
        val repository = LocalCreditNotePostingRepository(db)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.post(draft("company-a", "cn-cross-tenant", "sale-private-to-b", 1_000L)) }
        }
        assertEquals(null, dao.localLedgerVoucher("company-a", "cn-cross-tenant"))
        assertEquals(1L, dao.nextLocalVoucherNumber("company-a", "26-27", "CN"))
    }

    @Test
    fun lockedFinancialYearLeavesStockAndLedgerUntouched() = runBlocking {
        val db = database()
        val dao = db.dao()
        seedSale(db, "company-a", "sale-locked")
        dao.updateLocalVoucherCounterLock("company-a", "26-27", "CN", true)

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                LocalCreditNotePostingRepository(db).post(
                    draft("company-a", "cn-locked", "sale-locked", 1_000L),
                )
            }
        }
        assertEquals(null, dao.localLedgerVoucher("company-a", "cn-locked"))
        assertEquals(null, dao.localCreditNote("company-a", "cn-locked"))
        assertEquals(8_000L, dao.product("item-1")?.stockMilli)
        assertEquals(0L, dao.allLocalFifoLots("company-a").single().qtyRemainingMilli)
        assertEquals(1L, dao.nextLocalVoucherNumber("company-a", "26-27", "CN"))
    }

    @Test
    fun catalogRestoreFailureRollsBackTentativeFifoRestoreAndCreditNote() = runBlocking {
        val db = database()
        val dao = db.dao()
        val scope = "company-a"
        val saleRef = "sale-catalog-rollback"
        val creditNoteRef = "cn-catalog-rollback"
        seedSale(db, scope, saleRef)
        dao.upsertProducts(listOf(ProductEntity("item-1", "Item 1", 100, null)))

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                LocalCreditNotePostingRepository(db).post(
                    draft(scope, creditNoteRef, saleRef, quantityMilli = 1_000L),
                )
            }
        }

        val lot = dao.allLocalFifoLots(scope).single()
        assertEquals(0L, lot.qtyRemainingMilli)
        assertEquals(0L, lot.costRemainingPaise)
        assertEquals(null, dao.localCreditNote(scope, creditNoteRef))
        assertEquals(null, dao.localLedgerVoucher(scope, creditNoteRef))
        assertEquals(1L, dao.nextLocalVoucherNumber(scope, "26-27", "CN"))
    }

    @Test
    fun financialYearMustMatchTheCreditNoteBusinessDate() = runBlocking {
        val db = database()
        val dao = db.dao()
        seed(db, "company-a")
        val invalid = draft("company-a", "cn-wrong-fy", "sale-missing", 1_000L)
            .copy(financialYear = "25-26")

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { LocalCreditNotePostingRepository(db).post(invalid) }
        }
        assertEquals(1L, dao.nextLocalVoucherNumber("company-a", "26-27", "CN"))
    }

    private fun database(): PosDb = PosDb.open(
        RuntimeEnvironment.getApplication(),
        "cn-${UUID.randomUUID()}.db",
    ).also(databases::add)

    private suspend fun seed(db: PosDb, scope: String) {
        val dao = db.dao()
        dao.upsertLocalBootstrapState(LocalBootstrapStateEntity(scope, ready = true, completedAtMillis = 1L))
        dao.upsertProducts(listOf(ProductEntity("item-1", "Item 1", 100, 8_000L)))
        dao.insertLocalLedgerAccounts(
            listOf(
                LocalLedgerAccountEntity(scope, "1000", "Cash", "asset"),
                LocalLedgerAccountEntity(scope, "1200", "Stock", "asset"),
                LocalLedgerAccountEntity(scope, "4000", "Sales", "income"),
                LocalLedgerAccountEntity(scope, "4100", "Service Income", "income"),
                LocalLedgerAccountEntity(scope, "5000", "Cost of Goods Sold", "expense"),
                LocalLedgerAccountEntity(scope, "2100", "Output CGST", "liability"),
                LocalLedgerAccountEntity(scope, "2110", "Output SGST", "liability"),
                LocalLedgerAccountEntity(scope, "2120", "Output IGST", "liability"),
                LocalLedgerAccountEntity(scope, "5100", "Goods Written Off", "expense"),
                LocalLedgerAccountEntity(scope, "5900", "Round Off", "income"),
                LocalLedgerAccountEntity(scope, "5910", "GST Not Recoverable", "expense"),
            ),
        )
        dao.upsertLocalFifoLots(listOf(LocalFifoLotEntity(scope, 1L, "item-1", null, 0L, 0L, "2026-12-19")))
        dao.insertLocalVoucherCounter(LocalVoucherCounterEntity(scope, "26-27", "CN", 1L))
    }

    private suspend fun seedSale(db: PosDb, scope: String, saleRef: String) {
        seed(db, scope)
        val dao = db.dao()
        dao.insertLocalSaleDocument(
            LocalSaleDocumentEntity(
                scope = scope,
                clientRef = saleRef,
                businessDate = "2026-12-20",
                documentNumber = "A/26-27/0001",
                totalPaise = 1_180L,
                paymentMode = "cash",
                partyId = null,
                sourceJson = "{}",
                calculationJson = """{"total_paise":1180,"round_off_paise":0,"lines":[{"product_id":"item-1","kind":"good","quantity_milli":2000,"taxable_paise":1000,"cgst_paise":0,"sgst_paise":0,"igst_paise":180}]}""",
                createdAtMillis = 100L,
            ),
        )
        dao.insertLocalSaleFifoAllocations(
            listOf(LocalSaleFifoAllocationEntity(scope, saleRef, 0, 0, 1L, 2_000L, 1_000L)),
        )
        LocalLedgerRepository(db).post(
            LocalJournalVoucherDraft(scope, saleRef, "sale", "A/26-27/0001", "Sale", "2026-12-20", 100L, 7),
            LocalSaleVoucherPolicy.build(1_180L, 1_000L, 0L, 0L, 0L, 180L, 0L, 1_000L, "cash"),
        )
    }

    private fun draft(scope: String, ref: String, saleRef: String, quantityMilli: Long) =
        LocalCreditNotePostingDraft(
            scope = scope,
            clientRef = ref,
            originalSaleClientRef = saleRef,
            businessDate = "2026-12-20",
            financialYear = "26-27",
            series = "CN",
            postedAtMillis = 200L,
            actorUserId = 7,
            refundMode = "cash",
            narration = "Returned item",
            lines = listOf(LocalCreditNoteLineRequest(0, quantityMilli)),
        )
}
