package com.example.pos.ui.shell

import com.example.pos.net.PosApi
import org.junit.Assert.assertEquals
import org.junit.Test

class OtherIncomeCsvTest {
    @Test
    fun renderQuotesTextAndKeepsIntegerPaiseExact() {
        val rows = listOf(
            PosApi.OtherIncomeTransaction(
                id = 1,
                amountPaise = 12345,
                mode = "UPI",
                date = "2026-12-07",
                narration = "Cafe, \"West\"",
                clientRef = "ref-1",
            ),
        )

        assertEquals(
            "\"Date\",\"Mode\",\"Narration\",\"Transaction Number\",\"Amount (INR)\"\n" +
                "\"2026-12-07\",\"UPI\",\"Cafe, \"\"West\"\"\",\"ref-1\",\"123.45\"\n",
            OtherIncomeCsv.render(rows),
        )
    }

    @Test
    fun renderNeutralizesSpreadsheetFormulasInNarration() {
        val rows = listOf(
            PosApi.OtherIncomeTransaction(
                id = 2,
                amountPaise = 100,
                mode = "cash",
                date = "2026-12-07",
                narration = "  =HYPERLINK(\"https://example.test\")",
                clientRef = "ref-2",
            ),
        )

        assertEquals(
            "\"Date\",\"Mode\",\"Narration\",\"Transaction Number\",\"Amount (INR)\"\n" +
                "\"2026-12-07\",\"cash\",\"'  =HYPERLINK(\"\"https://example.test\"\")\",\"ref-2\",\"1.00\"\n",
            OtherIncomeCsv.render(rows),
        )
    }
}
