package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalSaleVoucherPolicyTest {
    @Test fun cashIntraStateSaleMatchesWorkerAccountSides() {
        val lines = LocalSaleVoucherPolicy.build(
            totalPaise = 1_180,
            goodsTaxablePaise = 1_000,
            serviceTaxablePaise = 0,
            cgstPaise = 90,
            sgstPaise = 90,
            igstPaise = 0,
            roundOffPaise = 0,
            cogsPaise = 600,
            paymentMode = "cash",
        )
        assertEquals(
            listOf(
                LocalJournalLine("1000", 1_180, 0),
                LocalJournalLine("4000", 0, 1_000),
                LocalJournalLine("2100", 0, 90),
                LocalJournalLine("2110", 0, 90),
                LocalJournalLine("5000", 600, 0),
                LocalJournalLine("1200", 0, 600),
            ),
            lines,
        )
        assertEquals(1_780L, LocalLedgerPostingPolicy.validate(lines).totalPaise)
    }

    @Test fun splitChequeAndRoundOffAreRepresentedExactly() {
        val lines = LocalSaleVoucherPolicy.build(
            totalPaise = 1_001,
            goodsTaxablePaise = 900,
            serviceTaxablePaise = 0,
            cgstPaise = 50,
            sgstPaise = 50,
            igstPaise = 0,
            roundOffPaise = 1,
            cogsPaise = 0,
            paymentMode = "split",
            settlements = listOf("cash" to 500, "cheque" to 501),
        )
        assertEquals(500L, lines.single { it.accountCode == "1000" }.debitPaise)
        assertEquals(501L, lines.single { it.accountCode == "1020" }.debitPaise)
        assertEquals(1L, lines.single { it.accountCode == "5900" }.creditPaise)
        assertEquals(1_001L, LocalLedgerPostingPolicy.validate(lines).totalPaise)
    }

    @Test fun creditSaleUsesDebtorsAndIgnoresCallerSuppliedSettlement() {
        val lines = LocalSaleVoucherPolicy.build(
            totalPaise = 100,
            goodsTaxablePaise = 100,
            serviceTaxablePaise = 0,
            cgstPaise = 0,
            sgstPaise = 0,
            igstPaise = 0,
            roundOffPaise = 0,
            cogsPaise = 0,
            paymentMode = "credit",
        )
        assertEquals(
            listOf(
                LocalJournalLine("1100", 100, 0),
                LocalJournalLine("4000", 0, 100),
            ),
            lines,
        )
        assertEquals(100L, LocalLedgerPostingPolicy.validate(lines).totalPaise)
    }
}
