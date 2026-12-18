package com.example.pos.ledger

import com.example.pos.data.LocalLedgerAccountEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalLedgerAccountSnapshotPolicyTest {
    @Test
    fun acceptsUniqueAccountsForTheRequestedCompany() {
        val rows = listOf(
            LocalLedgerAccountEntity("company-a", "1000", "Cash", "asset"),
            LocalLedgerAccountEntity("company-a", "4000", "Sales", "income"),
        )

        assertEquals(rows, LocalLedgerAccountSnapshotPolicy.validate("company-a", rows))
    }

    @Test
    fun rejectsRowsFromAnotherCompany() {
        val rows = listOf(LocalLedgerAccountEntity("company-b", "1000", "Cash", "asset"))

        assertThrows(IllegalArgumentException::class.java) {
            LocalLedgerAccountSnapshotPolicy.validate("company-a", rows)
        }
    }

    @Test
    fun rejectsDuplicateAccountCodesInsteadOfChoosingOneName() {
        val rows = listOf(
            LocalLedgerAccountEntity("company-a", "1000", "Cash", "asset"),
            LocalLedgerAccountEntity("company-a", "1000", "Cash on hand", "asset"),
        )

        assertThrows(IllegalArgumentException::class.java) {
            LocalLedgerAccountSnapshotPolicy.validate("company-a", rows)
        }
    }

    @Test
    fun rejectsIncompleteAccountDefinitions() {
        val rows = listOf(LocalLedgerAccountEntity("company-a", "1000", " ", "asset"))

        assertThrows(IllegalArgumentException::class.java) {
            LocalLedgerAccountSnapshotPolicy.validate("company-a", rows)
        }
    }
}
