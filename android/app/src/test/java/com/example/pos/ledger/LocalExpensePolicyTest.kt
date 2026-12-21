package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalExpensePolicyTest {
    private val accounts = setOf("1000", "1010", "2040", "exp:company-a:rent")

    @Test fun expenseDebitsCategoryAndCreditsSettlementAccount() {
        val lines = LocalExpensePolicy.build(
            LocalExpenseDraft("company-a", "expense-1", 1250, "2026-12-20", "bank", "Rent", 7, 4L, "exp:company-a:rent", "Rent", postedAtMillis = 1),
            accounts,
        )
        assertEquals(listOf(
            LocalJournalLine("exp:company-a:rent", 1250, 0),
            LocalJournalLine("1010", 0, 1250),
        ), lines)
    }

    @Test fun cashExpenseMatchesWorkerRentVoucherInExactPaise() {
        val lines = LocalExpensePolicy.build(
            LocalExpenseDraft(
                "default", "rent1", 50000, "2026-04-10", "cash", "", 7,
                4L, "exp:default:rent", "Rent", postedAtMillis = 1,
            ),
            accounts + "exp:default:rent",
        )

        assertEquals(
            listOf(
                LocalJournalLine("exp:default:rent", 50000, 0),
                LocalJournalLine("1000", 0, 50000),
            ),
            lines,
        )
    }

    @Test fun rejectsMissingCategoryAccountAndInvalidMoneyOrMode() {
        val valid = LocalExpenseDraft("company-a", "expense-1", 1250, "2026-12-20", "cash", "", 7, 4L, "exp:company-a:rent", "Rent", postedAtMillis = 1)
        assertThrows(IllegalArgumentException::class.java) {
            LocalExpensePolicy.build(valid.copy(categoryAccountCode = "exp:other:rent"), accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalExpensePolicy.build(valid.copy(amountPaise = 0), accounts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalExpensePolicy.build(valid.copy(mode = "credit"), accounts)
        }
    }

    @Test fun outgoingChequeCreditsChequesIssued() {
        val lines = LocalExpensePolicy.build(
            LocalExpenseDraft(
                "company-a", "expense-cheque", 1250, "2026-12-20", "cheque", "Rent", 7,
                4L, "exp:company-a:rent", "Rent",
                cheque = com.example.pos.party.PartyTransactionPolicy.ChequeDetails("1234", "2026-12-20", "Sample Bank"),
                postedAtMillis = 1,
            ),
            accounts,
        )
        assertEquals(LocalJournalLine("2040", 0, 1250), lines.last())
    }
}
