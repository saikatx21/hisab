package com.example.pos.data

import com.example.pos.ledger.LocalJournalLine
import com.example.pos.ledger.LocalJournalVoucherDraft
import com.example.pos.ledger.LocalJournalIdentityConflict
import com.example.pos.ledger.LocalLedgerPostResult
import com.example.pos.ledger.LocalLedgerRepository
import com.example.pos.ledger.LocalOtherIncomeDraft
import com.example.pos.ledger.LocalOtherIncomeIdentityConflict
import com.example.pos.ledger.LocalExpenseDraft
import com.example.pos.ledger.LocalExpenseIdentityConflict
import com.example.pos.ledger.LocalSupplierAdvanceDraft
import com.example.pos.ledger.LocalSupplierAdvanceIdentityConflict
import com.example.pos.ledger.LocalCustomerReceiptDraft
import com.example.pos.ledger.LocalCustomerReceiptIdentityConflict
import com.example.pos.data.LocalVoucherCounterEntity
import com.example.pos.payment.ChequePayloadProtector
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LocalCompanyBookTest {
    @Test fun customerOnAccountReceiptPersistsPaymentInAndBalancedAdvanceOnce() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "local-customer-receipt.db")
        try {
            val dao = db.dao()
            dao.upsertCompanyParties(listOf(CachedPartyEntity("receipt-a", 51, "CUST-51", "Customer A", "customer", null, null, null, null)))
            dao.insertLocalLedgerAccounts(listOf(
                LocalLedgerAccountEntity("receipt-a", "1000", "Cash", "asset"),
                LocalLedgerAccountEntity("receipt-a", "1010", "Bank", "asset"),
                LocalLedgerAccountEntity("receipt-a", "1020", "Cheques In Hand", "asset"),
                LocalLedgerAccountEntity("receipt-a", "2010", "Advance from Customer", "liability"),
            ))
            dao.insertLocalVoucherCounter(LocalVoucherCounterEntity("receipt-a", "26-27", "RCV", 9L))
            val protector = object : ChequePayloadProtector {
                override fun encrypt(plaintext: String) = "test-encrypted:$plaintext"
                override fun decrypt(payload: String) = payload.removePrefix("test-encrypted:")
            }
            val repository = LocalLedgerRepository(db, protector)
            val draft = LocalCustomerReceiptDraft(
                scope = "receipt-a", clientRef = "receipt-cheque-1", amountPaise = 75_250L,
                date = "2026-12-20", mode = "cheque", narration = "Advance received", actorUserId = 12,
                partyId = 51, partyName = "Customer A", paymentInSeries = "RCV", financialYearStart = "04-01",
                linkPaymentsToInvoicesEnabled = false,
                cheque = com.example.pos.party.PartyTransactionPolicy.ChequeDetails("00123456", "2026-12-21", "Sample Bank"),
                postedAtMillis = 300L,
            )
            val first = repository.postCustomerReceipt(draft)
            assertEquals(LocalLedgerPostResult.POSTED, first.ledgerResult)
            assertEquals("RCV/26-27/0009", first.paymentInNo)
            val retry = repository.postCustomerReceipt(draft)
            assertEquals(LocalLedgerPostResult.ALREADY_POSTED, retry.ledgerResult)
            assertEquals(first.paymentInNo, retry.paymentInNo)
            assertEquals(
                listOf(LocalJournalLine("1020", 75_250L, 0L), LocalJournalLine("2010", 0L, 75_250L)),
                dao.localLedgerLines("receipt-a", draft.clientRef).map { LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise) },
            )
            val source = requireNotNull(dao.localCustomerReceipt("receipt-a", draft.clientRef))
            assertEquals("3456", source.chequeLast4)
            assertEquals("test-encrypted:00123456", source.encryptedChequeNumber)
            assertEquals("RCV/26-27/0009", source.paymentInNo)
            assertEquals(10L, dao.nextLocalVoucherNumber("receipt-a", "26-27", "RCV"))
            assertNull(dao.localCustomerReceipt("another-company", draft.clientRef))
            assertThrows(LocalCustomerReceiptIdentityConflict::class.java) {
                runBlocking { repository.postCustomerReceipt(draft.copy(amountPaise = 75_300L)) }
            }
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { repository.postCustomerReceipt(draft.copy(scope = "another-company")) }
            }
            assertEquals(1, dao.localCustomerReceipts("receipt-a", 51).size)
        } finally {
            db.close()
        }
    }

    @Test fun supplierAdvancePersistsBalancedOnAccountPaymentIdempotentlyPerCompany() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "local-supplier-advance.db")
        try {
            val dao = db.dao()
            dao.upsertCompanyParties(listOf(CachedPartyEntity("supplier-a", 44, "SUP-44", "Supplier A", "supplier", null, null, null, null)))
            dao.insertLocalLedgerAccounts(listOf(
                LocalLedgerAccountEntity("supplier-a", "1120", "Supplier Advances", "asset"),
                LocalLedgerAccountEntity("supplier-a", "1010", "Bank", "asset"),
                LocalLedgerAccountEntity("supplier-a", "2040", "Cheques Issued", "liability"),
            ))
            val protector = object : ChequePayloadProtector {
                override fun encrypt(plaintext: String) = "test-encrypted:$plaintext"
                override fun decrypt(payload: String) = payload.removePrefix("test-encrypted:")
            }
            val repository = LocalLedgerRepository(db, protector)
            val draft = LocalSupplierAdvanceDraft(
                scope = "supplier-a", clientRef = "supplier-cheque-1", amountPaise = 825_000L,
                date = "2026-12-20", mode = "cheque", narration = "Advance for next order", actorUserId = 17,
                partyId = 44, partyName = "Supplier A",
                linkPaymentsToInvoicesEnabled = false,
                cheque = com.example.pos.party.PartyTransactionPolicy.ChequeDetails("00123456", "2026-12-21", "Sample Bank"),
                postedAtMillis = 1_234L,
            )
            assertEquals(LocalLedgerPostResult.POSTED, repository.postSupplierAdvancePayment(draft))
            assertEquals(LocalLedgerPostResult.ALREADY_POSTED, repository.postSupplierAdvancePayment(draft))
            assertEquals(
                listOf(LocalJournalLine("1120", 825_000L, 0L), LocalJournalLine("2040", 0L, 825_000L)),
                dao.localLedgerLines("supplier-a", draft.clientRef).map { LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise) },
            )
            val source = requireNotNull(dao.localSupplierAdvancePayment("supplier-a", draft.clientRef))
            assertEquals("3456", source.chequeLast4)
            assertEquals("test-encrypted:00123456", source.encryptedChequeNumber)
            assertEquals(17, dao.localLedgerVoucher("supplier-a", draft.clientRef)?.actorUserId)
            assertNull(dao.localSupplierAdvancePayment("another-company", draft.clientRef))
            assertThrows(LocalSupplierAdvanceIdentityConflict::class.java) {
                runBlocking { repository.postSupplierAdvancePayment(draft.copy(amountPaise = 825_100L)) }
            }
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { repository.postSupplierAdvancePayment(draft.copy(scope = "another-company")) }
            }
            assertEquals(1, dao.localSupplierAdvancePayments("supplier-a", 44).size)
        } finally {
            db.close()
        }
    }

    @Test fun expensePersistsSourceAndBalancedVoucherIdempotentlyPerCompany() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "local-expense.db")
        try {
            val dao = db.dao()
            dao.insertLocalLedgerAccounts(
                listOf(
                    LocalLedgerAccountEntity("expense-a", "1000", "Cash", "asset"),
                    LocalLedgerAccountEntity("expense-a", "1010", "Bank", "asset"),
                    LocalLedgerAccountEntity("expense-a", "2040", "Cheques Issued", "liability"),
                    LocalLedgerAccountEntity("expense-a", "exp:expense-a:rent", "Rent", "expense"),
                ),
            )
            val draft = LocalExpenseDraft(
                scope = "expense-a", clientRef = "expense-cheque-1", amountPaise = 52_500L,
                date = "2026-12-20", mode = "cheque", narration = "Office rent", actorUserId = 17,
                categoryId = 4L, categoryAccountCode = "exp:expense-a:rent", categoryName = "Rent",
                itemId = "office", itemName = "Office", cheque = com.example.pos.party.PartyTransactionPolicy.ChequeDetails("00123456", "2026-12-20", "Sample Bank"),
                postedAtMillis = 1_234L,
            )
            val protector = object : ChequePayloadProtector {
                override fun encrypt(plaintext: String) = "test-encrypted:$plaintext"
                override fun decrypt(payload: String) = payload.removePrefix("test-encrypted:")
            }
            val repository = LocalLedgerRepository(db, protector)
            assertEquals(LocalLedgerPostResult.POSTED, repository.postExpense(draft))
            assertEquals(LocalLedgerPostResult.ALREADY_POSTED, repository.postExpense(draft))
            assertEquals(
                listOf(LocalJournalLine("exp:expense-a:rent", 52_500L, 0L), LocalJournalLine("2040", 0L, 52_500L)),
                dao.localLedgerLines("expense-a", draft.clientRef).map { LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise) },
            )
            val source = requireNotNull(dao.localExpenseDocument("expense-a", draft.clientRef))
            assertEquals("Rent", source.categoryName)
            assertEquals("office", source.itemId)
            assertEquals("3456", source.chequeLast4)
            assertEquals("test-encrypted:00123456", source.encryptedChequeNumber)
            assertEquals(17, dao.localLedgerVoucher("expense-a", draft.clientRef)?.actorUserId)
            assertNull(dao.localExpenseDocument("expense-b", draft.clientRef))
            assertThrows(LocalExpenseIdentityConflict::class.java) {
                runBlocking { repository.postExpense(draft.copy(amountPaise = 52_600L)) }
            }
            assertEquals(1, dao.localExpenseDocuments("expense-a", 4L).size)
        } finally {
            db.close()
        }
    }

    @Test fun otherIncomePersistsSourceAndBalancedVoucherIdempotentlyPerCompany() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "local-other-income.db")
        try {
            val dao = db.dao()
            dao.insertLocalLedgerAccounts(
                listOf(
                    LocalLedgerAccountEntity("income-a", "1000", "Cash", "asset"),
                    LocalLedgerAccountEntity("income-a", "1010", "Bank", "asset"),
                    LocalLedgerAccountEntity("income-a", "1020", "Cheques In Hand", "asset"),
                    LocalLedgerAccountEntity("income-a", "4200", "Other Income", "income"),
                ),
            )
            val draft = LocalOtherIncomeDraft(
                scope = "income-a",
                clientRef = "income-cheque-1",
                amountPaise = 52_500L,
                date = "2026-12-20",
                mode = "cheque",
                narration = "Interest received",
                actorUserId = 17,
                itemId = "deposit",
                itemName = "Security deposit",
                categoryName = "Interest",
                cheque = com.example.pos.party.PartyTransactionPolicy.ChequeDetails("00123456", "2026-12-20", "Sample Bank"),
                postedAtMillis = 1_234L,
            )
            val testChequeProtector = object : ChequePayloadProtector {
                override fun encrypt(plaintext: String) = "test-encrypted:$plaintext"
                override fun decrypt(payload: String) = payload.removePrefix("test-encrypted:")
            }
            val repository = LocalLedgerRepository(db, testChequeProtector)
            assertEquals(LocalLedgerPostResult.POSTED, repository.postOtherIncome(draft))
            assertEquals(LocalLedgerPostResult.ALREADY_POSTED, repository.postOtherIncome(draft))
            assertEquals(
                listOf(LocalJournalLine("1020", 52_500L, 0L), LocalJournalLine("4200", 0L, 52_500L)),
                dao.localLedgerLines("income-a", draft.clientRef).map { LocalJournalLine(it.accountCode, it.debitPaise, it.creditPaise) },
            )
            val source = requireNotNull(dao.localOtherIncomeDocument("income-a", draft.clientRef))
            assertEquals("Interest", source.categoryName)
            assertEquals("deposit", source.itemId)
            assertEquals("Security deposit", source.itemName)
            assertEquals("3456", source.chequeLast4)
            assertEquals("Sample Bank", source.chequeBankName)
            assertEquals("test-encrypted:00123456", source.encryptedChequeNumber)
            assertEquals("00123456", testChequeProtector.decrypt(requireNotNull(source.encryptedChequeNumber)))
            assertEquals(17, dao.localLedgerVoucher("income-a", draft.clientRef)?.actorUserId)
            assertNull(dao.localOtherIncomeDocument("income-b", draft.clientRef))
            assertThrows(LocalOtherIncomeIdentityConflict::class.java) {
                runBlocking { repository.postOtherIncome(draft.copy(amountPaise = 52_600L)) }
            }
            assertEquals(1, dao.localOtherIncomeDocuments("income-a").size)
        } finally {
            db.close()
        }
    }

    @Test fun numberedJournalUsesCachedCounterTracksActorAndKeepsRetriesGapFree() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "journal-counter.db")
        try {
            val dao = db.dao()
            dao.insertLocalLedgerAccounts(
                listOf(
                    LocalLedgerAccountEntity("company-numbered", "3000", "Capital", "equity"),
                    LocalLedgerAccountEntity("company-numbered", "5200", "Depreciation", "expense"),
                ),
            )
            dao.insertLocalVoucherCounter(LocalVoucherCounterEntity("company-numbered", "26-27", "JV", 1L))
            val draft = LocalJournalVoucherDraft(
                "company-numbered", "journal-numbered", "journal", null, "Depreciation adjustment",
                "2026-12-14", 2_000L, actorUserId = 7,
            )
            val lines = listOf(
                LocalJournalLine("5200", 12_500L, 0L),
                LocalJournalLine("3000", 0L, 12_500L),
            )
            val repository = LocalLedgerRepository(db)
            assertEquals(LocalLedgerPostResult.POSTED, repository.postNumberedJournal(draft, lines, "26-27"))
            assertEquals("JV/26-27/000001", dao.localLedgerVoucher("company-numbered", "journal-numbered")?.reference)
            assertEquals(7, dao.localLedgerVoucher("company-numbered", "journal-numbered")?.actorUserId)
            assertEquals(LocalLedgerPostResult.ALREADY_POSTED, repository.postNumberedJournal(draft, lines, "26-27"))
            assertEquals(2L, dao.nextLocalVoucherNumber("company-numbered", "26-27", "JV"))
            dao.refreshLocalVoucherCounter("company-numbered", "26-27", "JV", 2L, "journal", isLocked = true)
            assertThrows(IllegalStateException::class.java) {
                runBlocking { repository.postNumberedJournal(draft.copy(clientRef = "locked-journal"), lines, "26-27") }
            }
            assertEquals(2L, dao.nextLocalVoucherNumber("company-numbered", "26-27", "JV"))
        } finally {
            db.close()
        }
    }

    @Test fun numberedCreditorJournalPersistsSupplierLinkForPartyLedgerReads() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "journal-party-link.db")
        try {
            val dao = db.dao()
            dao.upsertCompanyParties(
                listOf(CachedPartyEntity("journal-party-link", 73, "SUP-073", "North Star Supplies", "supplier", null, null, null, null)),
            )
            dao.insertLocalLedgerAccounts(
                listOf(
                    LocalLedgerAccountEntity("journal-party-link", "2000", "Sundry Creditors", "liability"),
                    LocalLedgerAccountEntity("journal-party-link", "5200", "Purchases", "expense"),
                ),
            )
            dao.insertLocalVoucherCounter(LocalVoucherCounterEntity("journal-party-link", "26-27", "JV", 1L))
            val draft = LocalJournalVoucherDraft(
                "journal-party-link", "supplier-journal-1", "journal", null, "Supplier opening amount",
                "2026-12-14", 2_000L, actorUserId = 7,
            )
            val lines = listOf(
                LocalJournalLine("5200", 25_000L, 0L),
                LocalJournalLine("2000", 0L, 25_000L, partyId = 73),
            )

            assertEquals(LocalLedgerPostResult.POSTED, LocalLedgerRepository(db).postNumberedJournal(draft, lines, "26-27"))
            val creditorLine = dao.localLedgerLines("journal-party-link", draft.clientRef).single { it.accountCode == "2000" }
            assertEquals(73, creditorLine.partyId)
            val movement = dao.localPartyJournalMovements("journal-party-link", 73).single()
            assertEquals("supplier", movement.partyType)
            assertEquals(25_000L, movement.creditPaise)
            assertEquals("Sundry Creditors", dao.localLedgerAccounts("journal-party-link").single { it.accountCode == "2000" }.name)
        } finally {
            db.close()
        }
    }

    @Test fun journalPostingIsBalancedImmutableAndIdempotentPerCompany() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "journal-posting.db")
        try {
            val dao = db.dao()
            dao.insertLocalLedgerAccounts(
                listOf(
                    LocalLedgerAccountEntity("company-a", "1000", "Cash", "asset"),
                    LocalLedgerAccountEntity("company-a", "4000", "Sales", "income"),
                ),
            )
            val draft = LocalJournalVoucherDraft(
                "company-a", "journal-1", "journal", null, "Correction", "2026-12-20", 2_000L,
            )
            val lines = listOf(
                LocalJournalLine("1000", 12_500L, 0L),
                LocalJournalLine("4000", 0L, 12_500L),
            )
            val repository = LocalLedgerRepository(db)
            assertEquals(LocalLedgerPostResult.POSTED, repository.post(draft, lines))
            assertEquals(LocalLedgerPostResult.ALREADY_POSTED, repository.post(draft, lines))
            assertEquals(12_500L, dao.localLedgerVoucher("company-a", "journal-1")?.totalPaise)
            assertEquals(2, dao.localLedgerLines("company-a", "journal-1").size)
            assertNull(dao.localLedgerVoucher("company-b", "journal-1"))
            assertThrows(LocalJournalIdentityConflict::class.java) {
                runBlocking { repository.post(draft.copy(narration = "Changed"), lines) }
            }
            assertEquals("Correction", dao.localLedgerVoucher("company-a", "journal-1")?.narration)
        } finally {
            db.close()
        }
    }

    @Test fun localPostingProtectsCatalogAndCompanyLedgerSurvivesReopen() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        var db = PosDb.open(app, "catalog.db")
        try {
            val dao = db.dao()
            val item = ProductEntity("tea", "Tea", 12000, 2000L, "good")
            assertTrue(dao.replaceCatalogWhenSalesQueueIsClear("a", listOf(item)))
            assertEquals(1, dao.decrementStockIfAvailable("tea", 1000L))
            for (code in listOf("1000", "1200")) {
                dao.insertLocalLedgerAccount(LocalLedgerAccountEntity("a", code, code, "asset"))
            }
            LocalLedgerRepository(db).post(
                LocalJournalVoucherDraft("a", "j1", "journal", null, "Fixture", "2026-12-15", 1000L),
                listOf(LocalJournalLine("1000", 100L, 0L), LocalJournalLine("1200", 0L, 100L)),
            )
            assertFalse(dao.replaceCatalogWhenSalesQueueIsClear("a", listOf(item)))
            assertNull(dao.localLedgerVoucher("b", "j1"))
            assertTrue(dao.localLedgerLines("b", "j1").isEmpty())
            dao.upsertReportSnapshot(ReportSnapshotEntity("a", "local_party_tax_states", "[]", 100L))
            repeat(42) { dao.upsertReportSnapshot(ReportSnapshotEntity("a", "/reports/$it", "{}", 2L + it)) }
            dao.trimReportSnapshots("a")
            db.close()
            db = PosDb.open(app, "catalog.db")
            assertEquals("[]", db.dao().reportSnapshot("a", "local_party_tax_states")?.payload)
            assertNull(db.dao().reportSnapshot("b", "local_party_tax_states"))
            assertEquals(1000L, db.dao().product("tea")?.stockMilli)
            assertEquals(1, db.dao().products().size)
            assertEquals(2, db.dao().localLedgerLines("a", "j1").size)
        } finally {
            db.close()
        }
    }

    @Test fun verificationOutboxAttemptsRemainBoundToCompanyAndSaleAfterReopen() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "runs.db")
        try {
            val dao = db.dao()
            dao.insertLocalSaleDocument(
                LocalSaleDocumentEntity(
                    scope = "a",
                    clientRef = "sale-1",
                    businessDate = "2026-12-15",
                    documentNumber = "INV-1",
                    totalPaise = 5000L,
                    paymentMode = "cash",
                    partyId = null,
                    sourceJson = "{}",
                    calculationJson = "{}",
                    createdAtMillis = 5000L,
                    deviceId = "device",
                    deviceSequence = 1L,
                ),
            )
            dao.insertLocalSaleOutbox(
                LocalSaleVerificationOutboxEntity("a", "sale-1", "2026-12-15", 5000L),
            )
            assertEquals(1, dao.localSaleVerificationDay("a", "2026-12-15", 6000L).size)
            assertTrue(dao.localSaleVerificationDay("b", "2026-12-15", 6000L).isEmpty())
            assertEquals(1, dao.recordLocalSaleVerificationAttempt("a", "sale-1", 6000L, "transport"))
            assertEquals(0, dao.recordLocalSaleVerificationAttempt("b", "sale-1", 7000L, "transport"))
            dao.finishLocalSaleVerification("a", "sale-1", "verified", 8000L, null)
            val saved = dao.localSaleVerificationDay("a", "2026-12-15", 9000L).single()
            assertEquals("verified", saved.status)
            assertEquals(1, saved.attemptCount)
            assertEquals(6000L, saved.lastAttemptAtMillis)
            assertEquals(8000L, saved.verifiedAtMillis)
        } finally {
            db.close()
        }
    }

    @Test fun chartRefreshReplacesStaleAccountsBeforePostingAndPreservesPostedChart() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "chart-refresh.db")
        try {
            val dao = db.dao()
            dao.insertLocalLedgerAccounts(
                listOf(
                    LocalLedgerAccountEntity("a", "1000", "Old cash name", "asset"),
                    LocalLedgerAccountEntity("a", "obsolete", "Removed account", "asset"),
                    LocalLedgerAccountEntity("b", "1000", "Other company cash", "asset"),
                ),
            )

            assertTrue(
                dao.replaceLocalLedgerAccountsWhenPostingHasNotStarted(
                    "a",
                    listOf(
                        LocalLedgerAccountEntity("a", "1000", "Cash", "asset"),
                        LocalLedgerAccountEntity("a", "1200", "Stock", "asset"),
                    ),
                ),
            )
            assertEquals(setOf("1000", "1200"), dao.localLedgerAccounts("a").map { it.accountCode }.toSet())
            assertEquals("Cash", dao.localLedgerAccounts("a").single { it.accountCode == "1000" }.name)

            LocalLedgerRepository(db).post(
                LocalJournalVoucherDraft("a", "chart-post", "journal", null, "Fixture", "2026-12-17", 1000L),
                listOf(LocalJournalLine("1000", 100L, 0L), LocalJournalLine("1200", 0L, 100L)),
            )
            assertFalse(
                dao.replaceLocalLedgerAccountsWhenPostingHasNotStarted(
                    "a",
                    listOf(LocalLedgerAccountEntity("a", "1000", "Changed cash", "income")),
                ),
            )

            assertEquals("Cash", dao.localLedgerAccounts("a").single { it.accountCode == "1000" }.name)
            assertEquals("asset", dao.localLedgerAccounts("a").single { it.accountCode == "1000" }.type)
            assertEquals("Other company cash", dao.localLedgerAccounts("b").single().name)
        } finally {
            db.close()
        }
    }
}
