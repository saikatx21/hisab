package com.example.pos.ledger

import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.PosDb
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LocalExpenseRobolectricTest {
    @Test
    fun postsCompanyScopedBankExpenseAndEnforcesRetryIdentity() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "expense-${UUID.randomUUID()}.db")
        try {
            val dao = db.dao()
            val companyA = "expense-a-${UUID.randomUUID()}"
            val companyB = "expense-b-${UUID.randomUUID()}"
            seedCompany(dao, companyA)
            seedCompany(dao, companyB)
            val repository = LocalLedgerRepository(db)
            val draft = expenseDraft(companyA, "expense-1")

            assertEquals(LocalLedgerPostResult.POSTED, repository.postExpense(draft))
            val lines = dao.localLedgerLines(companyA, draft.clientRef)
            assertEquals(2, lines.size)
            assertEquals(12_500L, lines.single { it.accountCode == "exp:$companyA:rent" }.debitPaise)
            assertEquals(0L, lines.single { it.accountCode == "exp:$companyA:rent" }.creditPaise)
            assertEquals(0L, lines.single { it.accountCode == "1010" }.debitPaise)
            assertEquals(12_500L, lines.single { it.accountCode == "1010" }.creditPaise)
            assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })

            assertEquals(LocalLedgerPostResult.ALREADY_POSTED, repository.postExpense(draft))
            assertThrows(LocalExpenseIdentityConflict::class.java) {
                runBlocking { repository.postExpense(draft.copy(amountPaise = 12_501L)) }
            }

            val otherCompanyDraft = expenseDraft(companyB, draft.clientRef)
            assertEquals(LocalLedgerPostResult.POSTED, repository.postExpense(otherCompanyDraft))

            assertEquals(1, dao.localLedgerVoucherCountForType(companyA, "expense"))
            assertEquals(1, dao.localLedgerVoucherCountForType(companyB, "expense"))
            assertNotNull(dao.localLedgerVoucher(companyA, draft.clientRef))
            assertNotNull(dao.localLedgerVoucher(companyB, otherCompanyDraft.clientRef))
            assertEquals(1, dao.localExpenseDocuments(companyA, draft.categoryId).size)
            assertEquals(1, dao.localExpenseDocuments(companyB, otherCompanyDraft.categoryId).size)
            assertEquals(2, dao.localLedgerLines(companyB, otherCompanyDraft.clientRef).size)
        } finally {
            db.close()
        }
    }

    private suspend fun seedCompany(dao: com.example.pos.data.PosDao, scope: String) {
        dao.insertLocalLedgerAccounts(
            listOf(
                LocalLedgerAccountEntity(scope, "1010", "Bank", "asset"),
                LocalLedgerAccountEntity(scope, "exp:$scope:rent", "Rent", "expense"),
            ),
        )
    }

    private fun expenseDraft(scope: String, clientRef: String) = LocalExpenseDraft(
        scope = scope,
        clientRef = clientRef,
        amountPaise = 12_500L,
        date = "2026-12-20",
        mode = "bank",
        narration = "Office rent",
        actorUserId = 7,
        categoryId = 4L,
        categoryAccountCode = "exp:$scope:rent",
        categoryName = "Rent",
        postedAtMillis = 1_000L,
    )
}
