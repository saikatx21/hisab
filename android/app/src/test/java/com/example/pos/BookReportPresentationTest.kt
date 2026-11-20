package com.example.pos

import com.example.pos.ui.shell.BookReportKind
import com.example.pos.ui.shell.BookReportPresentation
import com.example.pos.ui.shell.ReportPeriod
import com.example.pos.ui.shell.ReportValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class BookReportPresentationTest {
    private val period = mapOf("from" to "2026-04-01", "to" to "2026-04-30")
    private val ledgerLine = mapOf(
        "code" to "1000", "name" to "Cash", "type" to "asset",
        "debit_paise" to 10005, "credit_paise" to 20010, "balance_paise" to -10005,
    )
    private val taxAmounts = mapOf("txval" to "123.45", "iamt" to 2.5, "camt" to 0, "samt" to 0, "csamt" to 0)

    @Test
    fun reportFiltersMatchEachExistingEndpoint() {
        val range = ReportPeriod.Range("2026-04-01", "2026-04-30")
        assertEquals("/reports/trial-balance?from=2026-04-01&to=2026-04-30", BookReportKind.TRIAL_BALANCE.path(range))
        assertEquals("/reports/balance-sheet?as_of=2026-04-30", BookReportKind.BALANCE_SHEET.path(ReportPeriod.AsOf("2026-04-30")))
        assertEquals("/reports/gstr1?period=042026&preflight=1", BookReportKind.GSTR1.path(ReportPeriod.FilingMonth(2026, 4), preflight = true))
        assertEquals("/reports/cash-book", BookReportKind.CASH_BOOK.path(null))
    }

    @Test
    fun dateValidationRejectsInvalidCalendarsAndReversedRanges() {
        assertFalse(ReportPeriod.Range("2026-02-29", "2026-04-30").isValid())
        assertFalse(ReportPeriod.Range("2026-05-01", "2026-04-30").isValid())
        assertTrue(ReportPeriod.Range("2028-02-29", "2028-02-29").isValid())
        assertFalse(ReportPeriod.FilingMonth(2026, 13).isValid())
    }

    @Test
    fun trialBalancePreservesPaiseAndServerBalanceStatus() {
        val report = build(BookReportKind.TRIAL_BALANCE, mapOf(
            "accounts" to listOf(ledgerLine), "totalDebit" to 10005L,
            "totalCredit" to 20010L, "net" to -10005L, "balanced" to false,
        ))
        assertNull(report.period)
        assertEquals(R.string.report_out_of_balance, report.notice)
        assertEquals(rupees("100.05"), report.metrics.first().value)
        assertEquals(rupees("-100.05"), report.sections.single().rows.single().fields.last().value)
    }

    @Test
    fun dayBookRetainsVoucherAndPostingHierarchy() {
        val report = build(BookReportKind.DAY_BOOK, mapOf(
            "period" to period, "count" to 1,
            "totals" to mapOf("debit_paise" to 105, "credit_paise" to 105),
            "vouchers" to listOf(mapOf(
                "type" to "sale", "ref" to "INV/1", "date" to "2026-04-30 20:00:00",
                "debit_paise" to 105, "credit_paise" to 105,
                "lines" to listOf(mapOf(
                    "account_code" to "1000", "account_name" to "Cash", "debit_paise" to 105, "credit_paise" to 0,
                )),
            )),
        ))
        val voucher = report.sections.single().rows.single()
        assertEquals(ReportValue.Text("INV/1"), voucher.title)
        assertEquals(ReportValue.Text("Cash"), voucher.details.single().title)
        assertEquals(ReportValue.Date("2026-05-01"), voucher.metadata.first())
    }

    @Test
    fun cashBookPreservesOpeningClosingAndServerRunningBalance() {
        val report = build(BookReportKind.CASH_BOOK, mapOf(
            "period" to period, "opening_paise" to 5000, "closing_paise" to 7000,
            "totals" to mapOf("receipts_paise" to 3000, "payments_paise" to 1000),
            "entries" to listOf(mapOf(
                "date" to "2026-04-04", "ref" to "R-1", "receipt_paise" to 3000, "payment_paise" to 1000,
                "running_balance_paise" to 7000,
            )),
        ))
        assertEquals(ReportPeriod.Range("2026-04-01", "2026-04-30"), report.period)
        assertEquals(rupees("70.00"), report.metrics.first().value)
        assertEquals(rupees("50.00"), report.metrics[1].value)
        assertEquals(rupees("70.00"), report.sections.single().rows.single().fields.first().value)
    }

    @Test
    fun profitAndLossUsesPostedAmountsAndSurfacesTheOpeningStockCaveat() {
        val report = build(BookReportKind.PROFIT_LOSS, mapOf(
            "period" to period,
            "revenue" to mapOf("goods_paise" to 1000, "services_paise" to 2000, "other_paise" to 0, "total_paise" to 3000),
            "cost_of_goods_sold_paise" to 1000, "gross_profit_paise" to 2000,
            "expenses" to listOf(mapOf("code" to "5900", "name" to "Bank charges", "amount_paise" to 2100)),
            "total_other_expenses_paise" to 2100, "net_profit_paise" to -100,
            "zero_cost_opening_stock_caveat" to true,
        ))
        assertEquals(rupees("-1.00"), report.metrics.first().value)
        assertEquals(R.string.report_opening_stock_caveat, report.notice)
        assertEquals(ReportValue.Text("Bank charges"), report.sections.last().rows.last().title)
    }

    @Test
    fun balanceSheetShowsAsOfDateAndClosingAmounts() {
        val report = build(BookReportKind.BALANCE_SHEET, mapOf(
            "period" to period, "as_of" to "2026-04-30", "balanced" to true,
            "assets" to mapOf("accounts" to listOf(ledgerLine + ("closing_paise" to 12345))),
            "liabilities" to mapOf("accounts" to emptyList<Any>()),
            "equity" to mapOf("accounts" to emptyList<Any>()),
            "earnings_to_date_paise" to 12345,
            "totals" to mapOf("assets_paise" to 12345, "liabilities_and_equity_paise" to 12345),
        ))
        assertEquals(ReportPeriod.AsOf("2026-04-30"), report.period)
        assertEquals(R.string.report_balanced, report.notice)
        assertEquals(rupees("123.45"), report.sections.first().rows.single().fields.single().value)
    }

    @Test
    fun salesRegisterDistinguishesCreditNotesAndPreservesNegativeAmounts() {
        val totals = mapOf("taxable_paise" to -1005, "cgst_paise" to -50, "sgst_paise" to -50, "igst_paise" to 0, "total_paise" to -1105)
        val report = build(BookReportKind.SALES_REGISTER, mapOf(
            "period" to period, "totals" to totals, "count" to 1,
            "documents" to listOf(totals + mapOf("document_type" to "credit_note", "document_no" to "CN/1", "document_date" to "2026-04-28")),
        ))
        val row = report.sections.single().rows.single()
        assertEquals(ReportValue.Label(R.string.report_credit_note), row.metadata[1])
        assertEquals(rupees("-11.05"), row.fields.first().value)
    }

    @Test
    fun purchaseRegisterShowsSupplierAndInvoiceNumber() {
        val totals = mapOf("taxable_paise" to 1000, "cgst_paise" to 0, "sgst_paise" to 0, "igst_paise" to 180, "total_paise" to 1180)
        val report = build(BookReportKind.PURCHASE_REGISTER, mapOf(
            "period" to period, "totals" to totals, "count" to 1,
            "purchases" to listOf(totals + mapOf("supplier_inv_no" to "B/2", "supplier_name" to "Vendor", "invoice_date" to "2026-04-28")),
        ))
        val row = report.sections.single().rows.single()
        assertEquals(ReportValue.Text("B/2"), row.title)
        assertEquals(ReportValue.Text("Vendor"), row.metadata[1])
    }

    @Test
    fun gstr1DistinguishesTaxSectionsAndParsesAmountsAlreadyInRupees() {
        val report = build(BookReportKind.GSTR1, mapOf(
            "fp" to "042026", "gstin" to "29ABCDE1234F1Z5",
            "validation" to mapOf("ok" to true, "errors" to emptyList<Any>()),
            "data" to mapOf(
                "b2b" to emptyList<Any>(), "b2cs" to listOf(taxAmounts + mapOf("pos" to "29", "rt" to 5)),
                "hsn_b2c" to emptyList<Any>(), "doc_issue" to emptyList<Any>(), "cdnr" to emptyList<Any>(),
            ),
        ))
        assertEquals(ReportPeriod.FilingMonth(2026, 4), report.period)
        assertEquals(R.string.report_gstr_retail_supplies, report.sections.single().title)
        assertEquals(rupees("123.45"), report.sections.single().rows.single().fields.first().value)
    }

    @Test
    fun gstr3bUsesOutwardAndNetItcFromTheServer() {
        val report = build(BookReportKind.GSTR3B, mapOf(
            "fp" to "042026", "validation" to mapOf("ok" to true, "errors" to emptyList<Any>()),
            "data" to mapOf("osup_det" to taxAmounts, "itc_elg" to mapOf("net_itc" to taxAmounts)),
        ))
        assertEquals(rupees("123.45"), report.metrics.first().value)
        assertEquals(rupees("2.50"), report.sections.last().rows.last().fields.first().value)
    }

    @Test
    fun failedGstPreflightShowsValidationWithoutTreatingItAsAnEmptyReport() {
        val report = build(BookReportKind.GSTR1, mapOf(
            "fp" to "042026", "data" to null, "validation" to mapOf(
                "ok" to false, "errors" to listOf(mapOf("message" to "Correct the invoice number", "client_refs" to listOf("sale-a"))),
            ),
        ))
        assertEquals(R.string.report_gstr_validation_failed, report.notice)
        assertEquals("Correct the invoice number", report.validationIssues.single().message)
        assertEquals(listOf("sale-a"), report.validationIssues.single().references)
        assertFalse(report.isEmpty)
    }

    @Test
    fun emptyReportIsDistinctFromMalformedOrFractionalPaise() {
        val empty = mapOf("accounts" to emptyList<Any>(), "totalDebit" to 0, "totalCredit" to 0, "net" to 0, "balanced" to true)
        assertTrue(build(BookReportKind.TRIAL_BALANCE, empty).isEmpty)
        assertNull(BookReportPresentation.fromResponse(BookReportKind.TRIAL_BALANCE, empty - "accounts"))
        assertNull(BookReportPresentation.fromResponse(BookReportKind.TRIAL_BALANCE, empty + ("totalDebit" to "0.5")))
    }

    private fun build(kind: BookReportKind, payload: Map<String, Any?>): BookReportPresentation =
        requireNotNull(BookReportPresentation.fromResponse(kind, payload))

    private fun rupees(amount: String) = ReportValue.Rupees(BigDecimal(amount))
}
