package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalPurchaseDebitNotePolicyTest {
    @Test fun workerPartialDebitNoteUsesFrozenRemainingAmountsAndFifoCost() {
        val source = LocalPurchaseDebitNoteSourceAmounts(
            remainingQty = 3,
            taxableRemainingPaise = 1_000,
            cgstRemainingPaise = 90,
            sgstRemainingPaise = 90,
            igstRemainingPaise = 0,
            stockCostRemainingPaise = 1_000,
        )

        assertEquals(
            LocalPurchaseDebitNoteLineAmounts(1, 333, 30, 30, 0, 333),
            LocalPurchaseDebitNotePolicy.lineAmounts(source, quantity = 1, fifoCostPaise = 333),
        )
    }

    @Test fun workerPartialDebitNotesConserveTaxAndFifoRemaindersExactly() {
        val sources = listOf(
            LocalPurchaseDebitNoteSourceAmounts(3, 1_000, 90, 90, 0, 1_000),
            LocalPurchaseDebitNoteSourceAmounts(2, 667, 60, 60, 0, 667),
            LocalPurchaseDebitNoteSourceAmounts(1, 333, 30, 30, 0, 333),
        )
        val expected = listOf(
            LocalPurchaseDebitNoteLineAmounts(1, 333, 30, 30, 0, 333),
            LocalPurchaseDebitNoteLineAmounts(1, 334, 30, 30, 0, 334),
            LocalPurchaseDebitNoteLineAmounts(1, 333, 30, 30, 0, 333),
        )

        assertEquals(
            expected,
            sources.mapIndexed { index, source ->
                LocalPurchaseDebitNotePolicy.lineAmounts(source, quantity = 1, fifoCostPaise = expected[index].stockCostPaise)
            },
        )
    }

    @Test fun finalPartialDebitNoteConsumesExactTaxRemainders() {
        val source = LocalPurchaseDebitNoteSourceAmounts(1, 333, 30, 30, 0, 333)
        assertEquals(
            LocalPurchaseDebitNoteLineAmounts(1, 333, 30, 30, 0, 333),
            LocalPurchaseDebitNotePolicy.lineAmounts(source, quantity = 1, fifoCostPaise = 333),
        )
    }

    @Test fun workerVoucherCreditsInputGstAccountsAndBalances() {
        val lines = LocalPurchaseDebitNotePolicy.voucherLines(
            listOf(LocalPurchaseDebitNoteLineAmounts(1, 333, 30, 30, 0, 333)),
            availableAccounts = setOf("2000", "1200", "1300", "1310", "1320"),
        )
        assertEquals(
            listOf(
                LocalJournalLine("1200", 0, 333),
                LocalJournalLine("1300", 0, 30),
                LocalJournalLine("1310", 0, 30),
                LocalJournalLine("2000", 393, 0),
            ),
            lines.sortedBy { it.accountCode },
        )
    }

    @Test fun interStateAndNonCreditableDebitNoteMatchWorkerAccounts() {
        assertEquals(
            listOf(
                LocalJournalLine("1200", 0, 333),
                LocalJournalLine("1320", 0, 60),
                LocalJournalLine("2000", 393, 0),
            ),
            LocalPurchaseDebitNotePolicy.voucherLines(
                listOf(LocalPurchaseDebitNoteLineAmounts(1, 333, 0, 0, 60, 333)),
                setOf("2000", "1200", "1300", "1310", "1320"),
            ).sortedBy { it.accountCode },
        )
        assertEquals(
            listOf(
                LocalJournalLine("1200", 0, 393),
                LocalJournalLine("2000", 393, 0),
            ),
            LocalPurchaseDebitNotePolicy.voucherLines(
                listOf(LocalPurchaseDebitNoteLineAmounts(1, 333, 0, 0, 0, 393)),
                setOf("2000", "1200", "1300", "1310", "1320"),
            ).sortedBy { it.accountCode },
        )
    }

    @Test fun rejectsInvalidQuantitiesMoneyAndUnsafeTotals() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalPurchaseDebitNotePolicy.lineAmounts(
                LocalPurchaseDebitNoteSourceAmounts(0, 100, 0, 0, 0, 100), 1, 100,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalPurchaseDebitNotePolicy.lineAmounts(
                LocalPurchaseDebitNoteSourceAmounts(1, 100, 0, 0, 0, 100), 2, 100,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalPurchaseDebitNotePolicy.voucherLines(
                listOf(LocalPurchaseDebitNoteLineAmounts(1, Long.MAX_VALUE, 0, 0, 0, Long.MAX_VALUE)),
                setOf("2000", "1200", "1300", "1310", "1320"),
            )
        }
    }

    @Test fun workerSafeIntegerPortionBoundsMatchFinalRemainderBehavior() {
        val maxSafeInteger = 9_007_199_254_740_991L
        assertEquals(maxSafeInteger, LocalPurchaseDebitNotePolicy.portion(maxSafeInteger, 1, 1))
        assertThrows(IllegalArgumentException::class.java) {
            LocalPurchaseDebitNotePolicy.portion(maxSafeInteger, 1, 2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalPurchaseDebitNotePolicy.portion(maxSafeInteger + 1, 1, 1)
        }
    }
}
