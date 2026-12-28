package com.example.pos

import com.example.pos.ui.shell.BookReportKind
import com.example.pos.ui.shell.BookReportPresentation
import com.example.pos.ui.shell.ReportPeriod
import com.example.pos.ui.shell.ReportValue
import com.example.pos.ui.shell.StatusTone
import com.example.pos.ui.shell.StockReportShortcutPolicy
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
        assertEquals("/reports/gstr1?period=042026", BookReportKind.SALES_HSN_SUMMARY.path(ReportPeriod.FilingMonth(2026, 4)))
        assertEquals("/reports/gst-rate-summary?from=2026-04-01&to=2026-04-30", BookReportKind.GST_RATE_SUMMARY.path(range))
        assertEquals("/reports/gst-transactions?from=2026-04-01&to=2026-04-30&limit=500", BookReportKind.GST_TRANSACTIONS.path(range))
        assertEquals("/reports/tds-receivable?from=2026-04-01&to=2026-04-30&limit=500", BookReportKind.TDS_RECEIVABLE.path(range))
        assertEquals("/reports/tds-payable?from=2026-04-01&to=2026-04-30&limit=500", BookReportKind.TDS_PAYABLE.path(range))
        assertEquals("/reports/tcs-receivable?from=2026-04-01&to=2026-04-30&limit=500", BookReportKind.TCS_RECEIVABLE.path(range))
        assertEquals("/reports/cash-book", BookReportKind.CASH_BOOK.path(null))
        assertEquals("/reports/bill-wise-profit?from=2026-04-01&to=2026-04-30", BookReportKind.BILL_WISE_PROFIT.path(range))
        assertEquals("/reports/bank-register?from=2026-04-01&to=2026-04-30", BookReportKind.BANK_REGISTER.path(range))
        assertEquals("/reports/expense-summary?from=2026-04-01&to=2026-04-30", BookReportKind.EXPENSE_SUMMARY.path(range))
        assertEquals(
            "/reports/expense-transactions?from=2026-04-01&to=2026-04-30&limit=500",
            BookReportKind.EXPENSE_TRANSACTIONS.path(range),
        )
        assertEquals(
            "/reports/expense-items?from=2026-04-01&to=2026-04-30&limit=500",
            BookReportKind.EXPENSE_ITEMS.path(range),
        )
        assertEquals(
            "/reports/other-income-transactions?from=2026-04-01&to=2026-04-30&limit=500",
            BookReportKind.OTHER_INCOME_TRANSACTIONS.path(range),
        )
        assertEquals(
            "/reports/other-income-items?from=2026-04-01&to=2026-04-30&limit=500",
            BookReportKind.OTHER_INCOME_ITEMS.path(range),
        )
        assertEquals(
            "/reports/other-income-categories?from=2026-04-01&to=2026-04-30&limit=500",
            BookReportKind.OTHER_INCOME_CATEGORIES.path(range),
        )
        assertEquals("/reports/order-transactions?from=2026-04-01&to=2026-04-30&limit=500", BookReportKind.ORDER_TRANSACTIONS.path(range))
        assertEquals("/reports/order-items?from=2026-04-01&to=2026-04-30&limit=500", BookReportKind.ORDER_ITEMS.path(range))
        assertEquals("/reports/loan-summary", BookReportKind.LOAN_SUMMARY.path(null))
        assertEquals("/reports/fixed-asset-register", BookReportKind.FIXED_ASSET_REGISTER.path(null))
        assertEquals("/reports/stock?filter=low_stock", BookReportKind.LOW_STOCK.path(null))
        assertEquals("/reports/stock?view=categories", BookReportKind.STOCK_CATEGORY_SUMMARY.path(null))
        assertEquals("/reports/item-activity?from=2026-04-01&to=2026-04-30", BookReportKind.ITEM_ACTIVITY.path(range))
        assertEquals("/reports/item-party-activity?from=2026-04-01&to=2026-04-30", BookReportKind.ITEM_PARTY_ACTIVITY.path(range))
        assertEquals("/reports/item-party-activity?from=2026-04-01&to=2026-04-30&party_id=42", BookReportKind.ITEM_PARTY_ACTIVITY.path(range, partyId = 42))
        assertEquals("/reports/item-activity?from=2026-04-01&to=2026-04-30", BookReportKind.ITEM_CATEGORY_ACTIVITY.path(range))
        assertEquals("/reports/stock-transfers?from=2026-04-01&to=2026-04-30", BookReportKind.STOCK_TRANSFERS.path(range))
        assertEquals("/reports/party-trade-summary?from=2026-04-01&to=2026-04-30", BookReportKind.PARTY_TRADE_SUMMARY.path(range))
        assertEquals("/reports/stock?as_of=2026-04-30&filter=low_stock", BookReportKind.LOW_STOCK.path(ReportPeriod.AsOf("2026-04-30")))
        assertEquals("/reports/stock?from=2026-04-01&to=2026-04-30", BookReportKind.STOCK_DETAIL.path(range))
    }

    @Test
    fun gstRateSummaryRendersSavedPaiseAndRejectsMalformedAmounts() {
        val report = BookReportPresentation.fromResponse(BookReportKind.GST_RATE_SUMMARY, mapOf(
            "scope" to "sales_and_tax_adjusted_credit_notes",
            "from" to "2026-04-01", "to" to "2026-04-30",
            "rates" to listOf(mapOf(
                "rate_bps" to 500, "taxable_paise" to 500, "cgst_paise" to 50,
                "sgst_paise" to 50, "igst_paise" to 0, "total_tax_paise" to 100,
                "sale_count" to 1, "credit_note_count" to 2,
            )),
            "totals" to mapOf("taxable_paise" to 500, "total_tax_paise" to 100),
        ))!!
        assertEquals(ReportValue.Text("5%"), report.sections.single().rows.single().title)
        assertEquals(BigDecimal("5.00"), (report.sections.single().rows.single().fields[0].value as ReportValue.Rupees).value)
        assertEquals(BigDecimal("1.00"), (report.metrics[1].value as ReportValue.Rupees).value)
        assertEquals(R.string.report_gst_rate_summary_notice, report.notice)
        assertFalse(report.isEmpty)

        val malformed = BookReportPresentation.fromResponse(BookReportKind.GST_RATE_SUMMARY, mapOf(
            "scope" to "sales_and_tax_adjusted_credit_notes",
            "from" to "2026-04-01", "to" to "2026-04-30",
            "rates" to listOf(mapOf(
                "rate_bps" to 500, "taxable_paise" to 500.5, "cgst_paise" to 0,
                "sgst_paise" to 0, "igst_paise" to 0, "total_tax_paise" to 0,
                "sale_count" to 1, "credit_note_count" to 0,
            )),
            "totals" to mapOf("taxable_paise" to 500, "total_tax_paise" to 0),
        ))
        assertNull(malformed)
    }

    @Test
    fun gstTransactionRegisterPreservesSavedDocumentAmountsAndEligibilityFlags() {
        val sale = mapOf(
            "document_type" to "sale", "document_date" to "2026-04-10 12:00:00",
            "document_ref" to "sale-a", "document_no" to "INV-A",
            "counterparty_name" to "Customer Alpha", "counterparty_gstin" to "27ABCDE1234F1Z5",
            "place_of_supply" to "27", "taxable_paise" to 10_000, "cgst_paise" to 900,
            "sgst_paise" to 900, "igst_paise" to 0, "total_paise" to 11_800,
            "tax_adjusted" to null, "input_tax_creditable" to null,
        )
        val creditNote = mapOf(
            "document_type" to "credit_note", "document_date" to "2026-04-20 12:00:00",
            "document_ref" to "cn-a", "document_no" to "CN-A", "counterparty_name" to "Customer Alpha",
            "counterparty_gstin" to "27ABCDE1234F1Z5", "place_of_supply" to "27",
            "taxable_paise" to 1_000, "cgst_paise" to 90, "sgst_paise" to 90,
            "igst_paise" to 0, "total_paise" to 1_180, "tax_adjusted" to 1,
            "input_tax_creditable" to null,
        )
        val purchase = mapOf(
            "document_type" to "purchase", "document_date" to "2026-04-15 12:00:00",
            "document_ref" to "31", "document_no" to "V-1", "counterparty_name" to "Vendor Snapshot",
            "counterparty_gstin" to "27VENDOR1234F1Z5", "place_of_supply" to "27",
            "taxable_paise" to 5_000, "cgst_paise" to 0, "sgst_paise" to 0,
            "igst_paise" to 900, "total_paise" to 5_900, "tax_adjusted" to null,
            "input_tax_creditable" to 1,
        )
        val debitNote = mapOf(
            "document_type" to "debit_note", "document_date" to "2026-04-25 12:00:00",
            "document_ref" to "dn-a", "document_no" to "DN-A", "counterparty_name" to "Vendor Snapshot",
            "counterparty_gstin" to "27VENDOR1234F1Z5", "place_of_supply" to "27",
            "taxable_paise" to 500, "cgst_paise" to 0, "sgst_paise" to 0,
            "igst_paise" to 90, "total_paise" to 590, "tax_adjusted" to null,
            "input_tax_creditable" to 1,
        )
        val report = BookReportPresentation.fromResponse(BookReportKind.GST_TRANSACTIONS, mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30",
            "transactions" to listOf(debitNote, creditNote, purchase, sale),
            "limit" to 500, "offset" to 0, "has_more" to false,
            "notice" to "Saved document values only; not a GST return or filing calculation.",
        ))!!

        assertEquals(R.string.report_gst_transactions_notice, report.notice)
        assertFalse(report.hasMore)
        assertEquals(4, report.sections.single().rows.size)
        assertEquals(ReportValue.Text("Customer Alpha"), report.sections.single().rows.last().fields[0].value)
        assertEquals(rupees("100.00"), report.sections.single().rows.last().fields[3].value)
        assertEquals(ReportValue.Label(R.string.report_saved_yes), report.sections.single().rows.first().fields.last().value)
        assertEquals(ReportValue.Label(R.string.report_saved_yes), report.sections.single().rows[1].fields.last().value)

        val malformed = BookReportPresentation.fromResponse(BookReportKind.GST_TRANSACTIONS, mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30",
            "transactions" to listOf(sale + ("igst_paise" to 0.5)),
            "limit" to 500, "offset" to 0, "has_more" to false,
        ))
        assertNull(malformed)
    }

    @Test
    fun tdsReceivableRendersSavedAllocationValuesAndRejectsMalformedPaise() {
        val allocation = mapOf(
            "tds_event_date" to "2026-04-15", "receipt_ref" to "receipt-1", "invoice_ref" to "invoice-1",
            "tds_section_code" to "194J_b", "reconciliation_status" to "PENDING",
            "tds_base_paise" to 100000, "tds_deducted_paise" to 10000, "matched_paise" to 0,
        )
        val payload = mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30", "allocations" to listOf(allocation),
            "limit" to 500, "offset" to 0, "has_more" to false,
        )
        val report = build(BookReportKind.TDS_RECEIVABLE, payload)
        val fields = report.sections.single().rows.single().fields
        assertEquals(rupees("1000.00"), fields[1].value)
        assertEquals(rupees("100.00"), fields[2].value)
        assertEquals(rupees("0.00"), fields[3].value)
        assertNull(BookReportPresentation.fromResponse(
            BookReportKind.TDS_RECEIVABLE,
            payload + ("allocations" to listOf(allocation + ("tds_deducted_paise" to "10000.5"))),
        ))
    }

    @Test
    fun otherIncomeReportUsesSavedPaiseAndCarriesPagingState() {
        val report = BookReportPresentation.fromResponse(BookReportKind.OTHER_INCOME_TRANSACTIONS, mapOf(
            "period" to mapOf("from" to "2026-04-01", "to" to "2026-04-30"),
            "transactions" to listOf(mapOf(
                "id" to 7, "amount_paise" to 1250, "mode" to "bank", "txn_date" to "2026-04-21",
                "narration" to "deposit refund", "client_ref" to "income-7",
            )),
            "limit" to 500, "offset" to 0, "has_more" to true,
        ))!!

        assertTrue(report.hasMore)
        assertEquals(ReportValue.Date("2026-04-21"), report.sections.single().rows.single().title)
        assertEquals(ReportValue.Text("Bank"), report.sections.single().rows.single().metadata.single())
        assertEquals("deposit refund", (report.sections.single().rows.single().fields[0].value as ReportValue.Text).value)
        assertEquals(BigDecimal("12.50"), (report.sections.single().rows.single().fields.last().value as ReportValue.Rupees).value)
        assertFalse(report.isEmpty)

        val malformed = BookReportPresentation.fromResponse(BookReportKind.OTHER_INCOME_TRANSACTIONS, mapOf(
            "transactions" to listOf(mapOf(
                "amount_paise" to 1250.5, "mode" to "bank", "txn_date" to "2026-04-21",
                "narration" to "deposit refund", "client_ref" to "income-7",
            )),
            "limit" to 500, "offset" to 0, "has_more" to false,
        ))
        assertNull(malformed)
    }

    @Test
    fun tdsPayableRendersSavedVendorDeductionAmountsAndRejectsMalformedPaise() {
        val deduction = mapOf(
            "payment_date" to "2026-04-15", "client_ref" to "payment-1", "party_name" to "miXeD vendor",
            "section_code" to "194J_b", "gross_paise" to 100000, "tds_paise" to 10000, "net_paise" to 90000,
        )
        val payload = mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30", "deductions" to listOf(deduction),
            "limit" to 500, "offset" to 0, "has_more" to false,
        )
        val report = build(BookReportKind.TDS_PAYABLE, payload)
        val row = report.sections.single().rows.single()
        assertEquals(ReportValue.Date("2026-04-15"), row.title)
        assertEquals(ReportValue.Text("miXeD vendor"), row.fields[0].value)
        assertEquals(BigDecimal("1000.00"), (row.fields[2].value as ReportValue.Rupees).value)
        assertEquals(BigDecimal("100.00"), (row.fields[3].value as ReportValue.Rupees).value)
        assertEquals(BigDecimal("900.00"), (row.fields[4].value as ReportValue.Rupees).value)
        assertFalse(report.isEmpty)

        val malformed = BookReportPresentation.fromResponse(BookReportKind.TDS_PAYABLE, mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30",
            "deductions" to listOf(deduction + ("tds_paise" to 10000.5)),
            "limit" to 500, "offset" to 0, "has_more" to false,
        ))
        assertNull(malformed)
    }

    @Test
    fun tcsReceivableRendersSavedCollectionAmountsAndRejectsMalformedPaise() {
        val collection = mapOf(
            "invoice_date" to "2026-04-15", "sale_ref" to "sale-1", "party_name" to "miXeD buyer",
            "section_code" to "TEST_TCS", "financial_year" to "2026-27",
            "gross_paise" to 100000, "tcs_paise" to 100,
        )
        val payload = mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30", "collections" to listOf(collection),
            "limit" to 500, "offset" to 0, "has_more" to false,
        )
        val report = build(BookReportKind.TCS_RECEIVABLE, payload)
        val row = report.sections.single().rows.single()
        assertEquals(ReportValue.Date("2026-04-15"), row.title)
        assertEquals(ReportValue.Text("miXeD buyer"), row.fields[0].value)
        assertEquals(BigDecimal("1000.00"), (row.fields[2].value as ReportValue.Rupees).value)
        assertEquals(BigDecimal("1.00"), (row.fields[3].value as ReportValue.Rupees).value)
        assertFalse(report.isEmpty)

        val malformed = BookReportPresentation.fromResponse(BookReportKind.TCS_RECEIVABLE, mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30",
            "collections" to listOf(collection + ("tcs_paise" to 100.5)),
            "limit" to 500, "offset" to 0, "has_more" to false,
        ))
        assertNull(malformed)
    }

    @Test
    fun stockQuickReportShortcutsUseOnlyImplementedItemAndStockReports() {
        val shortcuts = StockReportShortcutPolicy.entries()
        assertEquals(
            listOf(
                BookReportKind.STOCK_DETAIL,
                BookReportKind.STOCK_SUMMARY,
                BookReportKind.ITEM_ACTIVITY,
                BookReportKind.LOW_STOCK,
                BookReportKind.STOCK_CATEGORY_SUMMARY,
                BookReportKind.ITEM_PARTY_ACTIVITY,
                BookReportKind.STOCK_TRANSFERS,
            ),
            shortcuts.map { it.report },
        )
        assertEquals(R.string.stock_report_movement, shortcuts[0].title)
        assertEquals(R.string.stock_report_summary_item, shortcuts[1].title)
        assertEquals(R.string.stock_report_item_activity, shortcuts[2].title)
        assertEquals(
            listOf(
                "/reports/stock",
                "/reports/stock",
                "/reports/item-activity",
                "/reports/stock?filter=low_stock",
                "/reports/stock?view=categories",
                "/reports/item-party-activity",
                "/reports/stock-transfers",
            ),
            shortcuts.map { it.report.path(null) },
        )
    }

    @Test
    fun orderReportsUseServerPaiseAndExposeNonPostingStatusAndPaging() {
        val orders = BookReportPresentation.fromResponse(
            BookReportKind.ORDER_TRANSACTIONS,
            mapOf("orders" to listOf(mapOf(
                "id" to "order-1", "client_ref" to "ORDER-1", "order_type" to "sale",
                "order_date" to "2026-12-08", "party_name" to "acme stores", "status" to "open",
                "subtotal_paise" to 101,
            )), "has_more" to true),
        )!!
        assertTrue(orders.hasMore)
        assertEquals(BigDecimal("1.01"), (orders.sections.single().rows.single().fields.single().value as ReportValue.Rupees).value)
        assertEquals(ReportValue.Status(R.string.report_status_open, StatusTone.WARNING), orders.sections.single().rows.single().metadata.last())
        assertEquals(R.string.report_order_non_posting_notice, orders.notice)

        val items = BookReportPresentation.fromResponse(
            BookReportKind.ORDER_ITEMS,
            mapOf("items" to listOf(mapOf(
                "order_id" to "order-1", "order_ref" to "ORDER-1", "order_type" to "sale",
                "order_date" to "2026-12-08", "status" to "open", "party_name" to "acme stores",
                "product_name" to "bolt", "quantity" to 1.333, "unit" to "PCS",
                "unit_price_paise" to 101, "line_subtotal_paise" to 135,
            )), "has_more" to false),
        )!!
        assertFalse(items.hasMore)
        assertEquals(3, items.sections.single().rows.single().fields.size)
        assertEquals(BigDecimal("1.35"), (items.sections.single().rows.single().fields.last().value as ReportValue.Rupees).value)
    }

    @Test
    fun itemPartyReportShowsPartyAndNetMovement() {
        val report = build(BookReportKind.ITEM_PARTY_ACTIVITY, mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30",
            "items" to listOf(mapOf(
                "product_id" to "item-1", "item_name" to "Tea", "party_id" to 3,
                "party_name" to "Corner Shop", "sale_qty" to 2, "sales_return_qty" to 1,
                "net_sales_qty" to 1, "sales_paise" to 5000, "sales_returns_paise" to 1000,
                "net_sales_paise" to 4000, "purchase_qty" to 0, "purchase_return_qty" to 0,
                "net_purchase_qty" to 0, "purchases_paise" to 0, "purchase_returns_paise" to 0,
                "net_purchase_paise" to 0,
            )),
        ))
        assertEquals(ReportValue.Text("Tea"), report.sections.single().rows.single().title)
        assertEquals(ReportValue.Text("Corner Shop"), report.sections.single().rows.single().metadata.single())
        assertFalse(report.isEmpty)
    }

    @Test
    fun partyTradeSummaryShowsLinkedAndUnlinkedSalesAndPurchases() {
        val report = build(BookReportKind.PARTY_TRADE_SUMMARY, mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30",
            "sales" to mapOf(
                "parties" to listOf(
                    mapOf("party_id" to 4, "party_name" to "Corner Shop", "gross_paise" to 10000,
                        "returns_paise" to 1000, "net_paise" to 9000, "document_count" to 1, "return_count" to 1),
                    mapOf("party_id" to null, "party_name" to null, "gross_paise" to 2000,
                        "returns_paise" to 0, "net_paise" to 2000, "document_count" to 1, "return_count" to 0),
                ),
                "groups" to listOf(mapOf("party_group_id" to null, "party_group_name" to null, "gross_paise" to 2000, "returns_paise" to 0, "net_paise" to 2000, "document_count" to 1, "return_count" to 0)),
                "totals" to mapOf("gross_paise" to 12000, "returns_paise" to 1000, "net_paise" to 11000),
            ),
            "purchases" to mapOf(
                "parties" to listOf(mapOf("party_id" to 8, "party_name" to "Tea Supplier", "gross_paise" to 8000,
                    "returns_paise" to 500, "net_paise" to 7500, "document_count" to 1, "return_count" to 1)),
                "groups" to listOf(mapOf("party_group_id" to null, "party_group_name" to null, "gross_paise" to 8000, "returns_paise" to 500, "net_paise" to 7500, "document_count" to 1, "return_count" to 1)),
                "totals" to mapOf("gross_paise" to 8000, "returns_paise" to 500, "net_paise" to 7500),
            ),
        ))

        assertEquals(2, report.sections[0].rows.size)
        assertEquals(ReportValue.Text("Corner Shop"), report.sections[0].rows[0].title)
        assertEquals(ReportValue.Label(R.string.report_unlinked_sales), report.sections[0].rows[1].title)
        assertEquals(ReportValue.Rupees(BigDecimal("90.00")), report.sections[0].rows[0].fields[2].value)
        assertEquals(ReportValue.Text("Tea Supplier"), report.sections[1].rows.single().title)
        assertEquals(ReportValue.Rupees(BigDecimal("75.00")), report.sections[1].rows.single().fields[2].value)
        assertEquals(ReportValue.Label(R.string.report_no_party_group), report.sections[2].rows.single().title)
        assertEquals(ReportValue.ofPaise(2_000), report.sections[2].rows.single().fields.last().value)
        assertEquals(R.string.report_party_trade_basis, report.notice)
        assertFalse(report.isEmpty)
    }

    @Test
    fun partyProfitabilityShowsRecordedGrossMarginAndSupplierVolumeWithDisclosure() {
        val report = build(BookReportKind.PARTY_PROFITABILITY, mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30",
            "sales" to mapOf(
                "parties" to listOf(mapOf(
                    "party_name" to "Corner Shop", "net_revenue_paise" to 9000,
                    "net_cogs_paise" to 4500, "gross_profit_paise" to 4500,
                )),
                "totals" to mapOf("gross_profit_paise" to 4500),
            ),
            "purchases" to mapOf(
                "parties" to listOf(mapOf("party_name" to "Tea Supplier", "net_paise" to 7500)),
                "totals" to mapOf("net_paise" to 7500),
            ),
        ))
        assertEquals(ReportValue.ofPaise(4500), report.metrics[0].value)
        assertEquals(ReportValue.Text("Corner Shop"), report.sections[0].rows.single().title)
        assertEquals(ReportValue.ofPaise(4500), report.sections[0].rows.single().fields.last().value)
        assertEquals(ReportValue.Text("Tea Supplier"), report.sections[1].rows.single().title)
        assertEquals(ReportValue.ofPaise(7500), report.sections[1].rows.single().fields.single().value)
        assertEquals(R.string.report_party_profitability_basis, report.notice)
    }

    @Test
    fun expenseSummaryUsesServerCategoryTotalsWithoutRecalculatingAmounts() {
        val report = build(BookReportKind.EXPENSE_SUMMARY, mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30",
            "categories" to listOf(mapOf("name" to "Rent", "total_paise" to 125_000, "transaction_count" to 2)),
            "total_expense_paise" to 125_000,
            "other_income_paise" to 50_000,
        ))

        assertEquals(2, report.metrics.size)
        assertEquals(1, report.sections.single().rows.size)
        assertEquals(ReportValue.ofPaise(125_000), report.sections.single().rows.single().fields.single().value)
    }

    @Test
    fun expenseTransactionReportShowsServerRowsAndDisclosesTruncation() {
        val report = build(BookReportKind.EXPENSE_TRANSACTIONS, mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30",
            "transactions" to listOf(mapOf(
                "id" to 7, "expense_category_id" to 2, "category_name" to "Rent",
                "amount_paise" to 12_345, "mode" to "cash", "txn_date" to "2026-04-10",
                "narration" to "Shop rent", "client_ref" to "rent-7",
            )),
            "limit" to 500, "offset" to 0, "has_more" to true,
        ))
        val row = report.sections.single().rows.single()

        assertEquals(ReportValue.Date("2026-04-10"), row.title)
        assertEquals(listOf(ReportValue.Text("Rent"), ReportValue.Text("Cash")), row.metadata)
        assertEquals(ReportValue.ofPaise(12_345), row.fields.last().value)
        assertEquals(R.string.report_expense_transactions_more_notice, report.notice)
        assertTrue(report.hasMore)
    }

    @Test
    fun expenseItemReportUsesSavedItemSnapshotsAndIncludesUnassignedTotal() {
        val report = build(BookReportKind.EXPENSE_ITEMS, mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30",
            "items" to listOf(
                mapOf("item_id" to "mixer-1", "item_name" to "Mixer", "total_paise" to 30_000, "transaction_count" to 2),
                mapOf("item_id" to null, "item_name" to "Unassigned", "total_paise" to 5_000, "transaction_count" to 1),
            ),
            "total_expense_paise" to 35_000, "limit" to 500, "offset" to 0, "has_more" to false,
        ))

        assertEquals(ReportValue.ofPaise(35_000), report.metrics.single().value)
        assertEquals(listOf(ReportValue.Text("Mixer"), ReportValue.Text("Unassigned")), report.sections.single().rows.map { it.title })
        assertEquals(ReportValue.ofPaise(30_000), report.sections.single().rows.first().fields.first().value)
        assertEquals(ReportValue.Text("2"), report.sections.single().rows.first().fields.last().value)
        assertFalse(report.hasMore)
    }

    @Test
    fun otherIncomeItemReportUsesSavedSnapshotsAndExactTotals() {
        val report = build(BookReportKind.OTHER_INCOME_ITEMS, mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30",
            "items" to listOf(
                mapOf("item_id" to "pump-1", "item_name" to "Pump", "total_paise" to 3_000, "transaction_count" to 2),
                mapOf("item_id" to null, "item_name" to "Unassigned", "total_paise" to 500, "transaction_count" to 1),
            ),
            "total_income_paise" to 3_500, "limit" to 500, "offset" to 0, "has_more" to false,
        ))

        assertEquals(ReportValue.ofPaise(3_500), report.metrics.single().value)
        assertEquals(listOf(ReportValue.Text("Pump"), ReportValue.Text("Unassigned")), report.sections.single().rows.map { it.title })
        assertEquals(ReportValue.ofPaise(3_000), report.sections.single().rows.first().fields.first().value)
        assertFalse(report.hasMore)
    }

    @Test
    fun otherIncomeCategoryReportShowsSavedCategoryTotalsAndUnassigned() {
        val report = build(BookReportKind.OTHER_INCOME_CATEGORIES, mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30",
            "categories" to listOf(
                mapOf("category_name" to "Asset Sale", "total_paise" to 2_000, "transaction_count" to 2),
                mapOf("category_name" to "Unassigned", "total_paise" to 300, "transaction_count" to 1),
            ),
            "total_income_paise" to 2_300, "limit" to 500, "offset" to 0, "has_more" to false,
        ))

        assertEquals(ReportValue.ofPaise(2_300), report.metrics.single().value)
        assertEquals(listOf(ReportValue.Text("Asset Sale"), ReportValue.Text("Unassigned")), report.sections.single().rows.map { it.title })
        assertEquals(ReportValue.ofPaise(2_000), report.sections.single().rows.first().fields.first().value)
        assertFalse(report.hasMore)
    }

    @Test
    fun bankRegisterLabelsNetMovementInsteadOfCallingItAccountBalance() {
        val report = build(BookReportKind.BANK_REGISTER, mapOf(
            "from" to "2026-04-01", "to" to "2026-04-30",
            "accounts" to listOf(mapOf(
                "account_name" to "Current Account", "bank_name" to "Example Bank",
                "net_movement_paise" to 20_000, "transaction_count" to 3,
            )),
            "total_net_movement_paise" to 20_000,
        ))

        assertEquals(ReportValue.ofPaise(20_000), report.metrics.single().value)
        assertEquals(ReportValue.Text("Current Account"), report.sections.single().rows.single().title)
        assertEquals(ReportValue.ofPaise(20_000), report.sections.single().rows.single().fields.first().value)
    }

    @Test
    fun loanSummaryPresentsCurrentServerOutstandingAndPrincipal() {
        val report = build(BookReportKind.LOAN_SUMMARY, mapOf(
            "loans" to listOf(mapOf(
                "lender_name" to "Local Bank", "principal_paise" to 500_000,
                "outstanding_principal_paise" to 300_000, "tenure_months" to 24,
                "is_active" to true,
            )),
            "total_outstanding_paise" to 300_000,
        ))

        assertNull(report.period)
        assertEquals(ReportValue.ofPaise(300_000), report.metrics.single().value)
        assertEquals(3, report.sections.single().rows.single().fields.size)
        assertEquals(ReportValue.ofPaise(300_000), report.sections.single().rows.single().fields[1].value)
    }

    @Test
    fun fixedAssetRegisterPresentsSavedBookValueWithoutRecomputingIt() {
        val report = build(BookReportKind.FIXED_ASSET_REGISTER, mapOf(
            "assets" to listOf(mapOf(
                "asset_name" to "Counter", "category" to "Equipment", "cost_paise" to 100_000,
                "accumulated_depreciation_paise" to 20_000, "net_book_value_paise" to 80_000,
                "purchased_on" to "2026-04-02", "is_active" to true,
            )),
            "total_cost_paise" to 100_000,
            "total_net_book_value_paise" to 80_000,
        ))

        assertNull(report.period)
        assertEquals(ReportValue.ofPaise(80_000), report.metrics[1].value)
        assertEquals(3, report.sections.single().rows.single().fields.size)
        assertEquals(ReportValue.ofPaise(80_000), report.sections.single().rows.single().fields[2].value)
    }

    @Test
    fun dateValidationRejectsInvalidCalendarsAndReversedRanges() {
        assertFalse(ReportPeriod.Range("2026-02-29", "2026-04-30").isValid())
        assertFalse(ReportPeriod.Range("2026-05-01", "2026-04-30").isValid())
        assertTrue(ReportPeriod.Range("2028-02-29", "2028-02-29").isValid())
        assertFalse(ReportPeriod.FilingMonth(2026, 13).isValid())
    }

    @Test
    fun stockReportsExposeLowStockPricesAndPeriodMovements() {
        val payload = mapOf(
            "period" to period,
            "totals" to mapOf("qty" to 7, "value_paise" to 1275, "closing_qty" to 7),
            "items" to listOf(mapOf(
                "name" to "iPhone case", "code" to "H-1", "category" to "Beverages",
                "qty" to 2.375, "value_paise" to 400, "low_stock" to true,
                "minimum_stock_qty" to 3, "price" to 800, "purchase_price_paise" to 200,
                "opening_qty" to 5.125, "received_qty" to 4.25, "sold_qty" to 3.875,
                "returned_qty" to 2, "written_off_qty" to 0, "closing_qty" to 7.5,
                "movements" to listOf(mapOf(
                    "event_type" to "return_to_stock", "occurred_at" to "2026-04-16 10:30:00",
                    "qty_delta" to 1.125, "value_delta_paise" to 200,
                )),
            )),
        )
        val summaryRows = build(BookReportKind.STOCK_SUMMARY, payload).sections.single().rows
        val summary = summaryRows.first()
        assertEquals(ReportValue.Text("iPhone case"), summary.title)
        assertEquals(R.string.report_total, (summaryRows.last().title as ReportValue.Label).value)
        assertTrue(summary.fields.any { it.label == R.string.report_quantity && it.value == ReportValue.Text("2.375") })
        assertTrue(summary.fields.any { it.label == R.string.report_sale_price && it.value == rupees("8.00") })
        assertTrue(summary.fields.any { it.label == R.string.report_purchase_price && it.value == rupees("2.00") })
        assertTrue(summary.metadata.any { it == ReportValue.Status(R.string.report_low_stock, com.example.pos.ui.shell.StatusTone.WARNING) })
        val lowStock = build(BookReportKind.LOW_STOCK, payload).sections.single().rows.single()
        assertEquals(ReportValue.Text("iPhone case"), lowStock.title)
        assertTrue(lowStock.fields.any { it.label == R.string.report_minimum_stock_qty && it.value == ReportValue.Text("3") })
        val detailReport = build(BookReportKind.STOCK_DETAIL, payload)
        assertTrue(detailReport.metrics.any {
            it.label == R.string.report_closing_quantity && it.value == ReportValue.Text("7")
        })
        val detail = detailReport.sections.single().rows.single()
        assertEquals(ReportValue.Text("iPhone case"), detail.title)
        assertTrue(detail.fields.any { it.label == R.string.report_stock_in && it.value == ReportValue.Text("4.25") })
        assertTrue(detail.fields.any { it.label == R.string.report_stock_out && it.value == ReportValue.Text("3.875") })
        assertEquals(ReportValue.Text("Return To Stock"), detail.details.single().title)
        assertEquals(ReportValue.Text("1.125"), detail.details.single().fields.first().value)
        assertEquals(rupees("2.00"), detail.details.single().fields.last().value)
    }

    @Test
    fun categoryStockSummaryUsesServerTotals() {
        val report = build(BookReportKind.STOCK_CATEGORY_SUMMARY, mapOf(
            "period" to period,
            "categories" to listOf(mapOf(
                "category" to "Beverages", "item_count" to 2, "qty" to "3.25", "value_paise" to 12345,
            )),
            "totals" to mapOf("qty" to "3.25", "value_paise" to 12345),
        ))
        assertEquals(ReportValue.Text("Beverages"), report.sections.single().rows.single().title)
        assertEquals(ReportValue.Text("3.25"), report.sections.single().rows.single().fields[0].value)
        assertEquals(ReportValue.ofPaise(12345), report.sections.single().rows.single().fields[2].value)
    }

    @Test
    fun stockTransferReportShowsLocationsQuantityAndCarriedValue() {
        val report = build(BookReportKind.STOCK_TRANSFERS, mapOf(
            "period" to period,
            "totals" to mapOf("qty" to "2", "cost_paise" to 667),
            "transfers" to listOf(mapOf(
                "product_name" to "Tea", "txn_date" to "2026-04-18", "qty" to "2",
                "cost_paise" to 667, "from_location" to "North shop", "to_location" to "South shop",
                "narration" to "Restock",
            )),
        ))
        val row = report.sections.single().rows.single()
        assertEquals(ReportValue.Text("Tea"), row.title)
        assertTrue(row.fields.any { it.label == R.string.report_stock_transfer_from && it.value == ReportValue.Text("North Shop") })
        assertTrue(row.fields.any { it.label == R.string.report_stock_transfer_to && it.value == ReportValue.Text("South Shop") })
        assertTrue(row.fields.any { it.label == R.string.report_quantity && it.value == ReportValue.Text("2") })
        assertTrue(row.fields.any { it.label == R.string.report_stock_transfer_value && it.value == rupees("6.67") })
    }

    @Test
    fun itemActivityShowsReturnsAndServerRecordedGrossProfit() {
        val values = mapOf(
            "sale_qty" to 4, "sales_return_qty" to 1, "net_sales_qty" to 3,
            "sales_gross_paise" to 10000, "sales_returns_paise" to 2500, "net_sales_paise" to 7500,
            "cogs_paise" to 4000, "cogs_reversed_paise" to 1000, "net_cogs_paise" to 3000,
            "gross_profit_paise" to 4500, "purchase_qty" to 8, "purchase_return_qty" to 2,
            "net_purchase_qty" to 6, "purchases_gross_paise" to 6000,
            "purchase_returns_paise" to 1500, "net_purchase_paise" to 4500,
        )
        val report = build(BookReportKind.ITEM_ACTIVITY, mapOf(
            "period" to period, "totals" to values,
            "items" to listOf(values + mapOf("product_id" to "item-1", "name" to "Tea", "category" to "Beverages")),
        ))
        val row = report.sections.single().rows.single()
        assertEquals(ReportValue.Text("Tea"), row.title)
        assertEquals(ReportValue.Text("Beverages"), row.metadata.single())
        assertTrue(row.fields.any { it.label == R.string.report_item_sales_return_qty && it.value == ReportValue.Text("1") })
        assertTrue(row.fields.any { it.label == R.string.report_item_gross_profit && it.value == rupees("45.00") })
    }

    @Test
    fun itemCategoryActivityAddsItemRowsByCategoryWithoutLosingFractionalQuantities() {
        val report = build(BookReportKind.ITEM_CATEGORY_ACTIVITY, mapOf(
            "period" to period,
            "totals" to mapOf("net_sales_paise" to 9000, "gross_profit_paise" to 4500, "net_purchase_paise" to 5000),
            "items" to listOf(
                mapOf(
                    "name" to "Tea", "category" to "Beverages", "sale_qty" to 2.125,
                    "sales_return_qty" to 0.125, "net_sales_qty" to 2,
                    "sales_gross_paise" to 6000, "sales_returns_paise" to 500,
                    "net_sales_paise" to 5500, "cogs_paise" to 3000,
                    "cogs_reversed_paise" to 250, "net_cogs_paise" to 2750,
                    "gross_profit_paise" to 2750, "purchase_qty" to 4.5,
                    "purchase_return_qty" to 0.5, "net_purchase_qty" to 4,
                    "purchases_gross_paise" to 3500, "purchase_returns_paise" to 500,
                    "net_purchase_paise" to 3000,
                ),
                mapOf(
                    "name" to "Coffee", "category" to "Beverages", "sale_qty" to 1.375,
                    "sales_return_qty" to 0.125, "net_sales_qty" to 1.25,
                    "sales_gross_paise" to 4000, "sales_returns_paise" to 500,
                    "net_sales_paise" to 3500, "cogs_paise" to 2000,
                    "cogs_reversed_paise" to 250, "net_cogs_paise" to 1750,
                    "gross_profit_paise" to 1750, "purchase_qty" to 2.5,
                    "purchase_return_qty" to 0.5, "net_purchase_qty" to 2,
                    "purchases_gross_paise" to 2500, "purchase_returns_paise" to 500,
                    "net_purchase_paise" to 2000,
                ),
                mapOf("name" to "Gift wrap", "sale_qty" to 1, "sales_return_qty" to 0,
                    "net_sales_qty" to 1, "sales_gross_paise" to 100, "sales_returns_paise" to 0,
                    "net_sales_paise" to 100, "cogs_paise" to 0, "cogs_reversed_paise" to 0,
                    "net_cogs_paise" to 0, "gross_profit_paise" to 100, "purchase_qty" to 0,
                    "purchase_return_qty" to 0, "net_purchase_qty" to 0, "purchases_gross_paise" to 0,
                    "purchase_returns_paise" to 0, "net_purchase_paise" to 0),
            ),
        ))
        val rows = report.sections.single().rows
        assertEquals(R.string.report_item_category_activity_notice, report.notice)
        assertEquals(listOf("Beverages", "General"), rows.map { (it.title as ReportValue.Text).value })
        assertTrue(rows[0].fields.any { it.label == R.string.report_item_sale_qty && it.value == ReportValue.Text("3.5") })
        assertTrue(rows[0].fields.any { it.label == R.string.report_item_net_sales && it.value == rupees("90.00") })
        assertTrue(rows[0].fields.any { it.label == R.string.report_item_gross_profit && it.value == rupees("45.00") })
    }

    @Test
    fun itemCategoryActivityKeepsCategoriesDistinctWhenOnlyCaseDiffers() {
        val report = build(BookReportKind.ITEM_CATEGORY_ACTIVITY, mapOf(
            "items" to listOf(
                mapOf("name" to "A", "category" to "Food", "sale_qty" to 1),
                mapOf("name" to "B", "category" to "food", "sale_qty" to 2),
            ),
        ))
        assertEquals(2, report.sections.single().rows.size)
        assertEquals(
            listOf("Food", "Food"),
            report.sections.single().rows.map { (it.title as ReportValue.Text).value },
        )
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
    fun dayBookHidesInternalOpeningStockReferenceAndProductId() {
        val report = build(BookReportKind.DAY_BOOK, mapOf(
            "period" to period, "count" to 1,
            "totals" to mapOf("debit_paise" to 105, "credit_paise" to 105),
            "vouchers" to listOf(mapOf(
                "type" to "journal", "ref" to "opening:private-product-id:1760000000000",
                "narration" to "Opening stock private-product-id", "date" to "2026-04-30 20:00:00",
                "debit_paise" to 105, "credit_paise" to 105,
                "lines" to emptyList<Any>(),
            )),
        ))
        val title = report.sections.single().rows.single().title as ReportValue.Text
        assertTrue(title.value.matches(Regex("TXN-[0-9A-F]{8}")))
        assertFalse(title.value.contains("private-product-id"))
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
        assertEquals(ReportValue.Text("Bank Charges"), report.sections.last().rows.last().title)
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
    fun billWiseProfitShowsGoodsMarginAndMarksDocumentsWithoutGoodsLinesUnavailable() {
        val report = build(BookReportKind.BILL_WISE_PROFIT, mapOf(
            "period" to period,
            "totals" to mapOf(
                "gross_profit_paise" to 540,
                "included_document_count" to 2,
                "unavailable_document_count" to 1,
            ),
            "documents" to listOf(
                mapOf(
                    "document_type" to "sale", "document_ref" to "sale-1", "document_no" to "INV/1",
                    "document_date" to "2026-04-10", "party_name" to "acme stores",
                    "goods_line_count" to 1, "goods_taxable_paise" to 1000,
                    "cogs_paise" to 400, "gross_profit_paise" to 600,
                ),
                mapOf(
                    "document_type" to "credit_note", "document_ref" to "cn-1", "document_no" to "CN/1",
                    "document_date" to "2026-04-11", "original_invoice_no" to "INV/1",
                    "goods_line_count" to 1, "goods_taxable_paise" to -100,
                    "cogs_paise" to -40, "gross_profit_paise" to -60,
                ),
                mapOf(
                    "document_type" to "sale", "document_ref" to "service-1", "document_no" to "INV/2",
                    "document_date" to "2026-04-12", "goods_line_count" to 0,
                    "goods_taxable_paise" to null, "cogs_paise" to null, "gross_profit_paise" to null,
                ),
            ),
        ))
        assertEquals(rupees("5.40"), report.metrics.first().value)
        assertEquals(ReportValue.Text("2"), report.metrics[1].value)
        assertEquals(ReportValue.Text("1"), report.metrics[2].value)
        assertEquals(rupees("6.00"), report.sections.single().rows.first().fields.last().value)
        assertEquals(rupees("-0.60"), report.sections.single().rows[1].fields.last().value)
        assertEquals(ReportValue.Label(R.string.report_profit_unavailable), report.sections.single().rows.last().fields.last().value)
        assertEquals(R.string.report_bill_wise_profit_notice, report.notice)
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
    fun gstr1ShowsSavedRegisteredCreditNoteAndTaxDetails() {
        val report = build(BookReportKind.GSTR1, mapOf(
            "fp" to "042026",
            "data" to mapOf("cdnr" to listOf(mapOf(
                "ctin" to "27AAAAA0000A1Z5",
                "nt" to listOf(mapOf(
                    "nt_num" to "CN/26-27/0001", "nt_dt" to "15-04-2026", "inum" to "A/25-26/0009",
                    "idt" to "01-03-2026", "val" to 118.0,
                    "itms" to listOf(mapOf("num" to 1, "itm_det" to mapOf(
                        "rt" to 8.75, "txval" to 100.01, "iamt" to 7.77, "camt" to 1.23,
                        "samt" to 1.24, "csamt" to 0.56,
                    ))),
                )),
            ))),
        ))
        val note = report.sections.single().rows.single()
        assertEquals(ReportValue.Text("CN/26-27/0001"), note.title)
        assertEquals(listOf(ReportValue.Text("27AAAAA0000A1Z5"), ReportValue.Date("2026-04-15")), note.metadata)
        assertEquals(ReportValue.Text("A/25-26/0009"), note.fields[0].value)
        assertEquals(ReportValue.Date("2026-03-01"), note.fields[1].value)
        assertEquals(rupees("118.00"), note.fields[2].value)
        assertEquals(ReportValue.Text("8.75%"), note.details.single().title)
        assertEquals(
            listOf(rupees("100.01"), rupees("7.77"), rupees("1.23"), rupees("1.24"), rupees("0.56")),
            note.details.single().fields.map { it.value },
        )
    }

    @Test
    fun gstr1RejectsMalformedRegisteredCreditNoteAmountsAndDates() {
        val detail = mapOf(
            "rt" to 18, "txval" to "100.00", "iamt" to "0.00", "camt" to "9.00",
            "samt" to "9.00", "csamt" to "0.00",
        )
        val note = mapOf(
            "nt_num" to "CN/1", "nt_dt" to "20-04-2026", "inum" to "INV/1",
            "idt" to "10-04-2026", "val" to "118.00", "itms" to listOf(mapOf("itm_det" to detail)),
        )
        fun payload(savedNote: Map<String, Any?>) = mapOf(
            "fp" to "042026", "data" to mapOf("cdnr" to listOf(mapOf("ctin" to "27GSTIN", "nt" to listOf(savedNote)))),
        )
        assertNull(BookReportPresentation.fromResponse(BookReportKind.GSTR1, payload(note + ("val" to "bad"))))
        assertNull(BookReportPresentation.fromResponse(BookReportKind.GSTR1, payload(note + ("nt_dt" to "31-02-2026"))))
        assertNull(BookReportPresentation.fromResponse(BookReportKind.GSTR1, payload(note + ("idt" to "2026-04-10"))))
        val badTax = note + ("itms" to listOf(mapOf("itm_det" to (detail + ("iamt" to "0.001")))))
        assertNull(BookReportPresentation.fromResponse(BookReportKind.GSTR1, payload(badTax)))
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
    fun salesHsnSummaryShowsSavedQuantitiesRatesAndTaxComponents() {
        val report = build(BookReportKind.SALES_HSN_SUMMARY, mapOf(
            "fp" to "042026", "gstin" to "29ABCDE1234F1Z5",
            "data" to mapOf("hsn_b2c" to listOf(mapOf(
                "hsn_sc" to "2202", "desc" to "Bottled Water", "uqc" to "PCS",
                "qty" to "2.500", "rt" to 18, "txval" to "100.00",
                "iamt" to "18.00", "camt" to "0.00", "samt" to "0.00", "csamt" to "0.00",
            ))),
            "validation" to mapOf("ok" to true, "errors" to emptyList<Any>()),
        ))
        assertEquals(ReportPeriod.FilingMonth(2026, 4), report.period)
        assertEquals("2202", (report.sections.single().rows.single().title as ReportValue.Text).value)
        assertEquals("2.5", (report.sections.single().rows.single().fields[0].value as ReportValue.Text).value)
        assertEquals("PCS", (report.sections.single().rows.single().fields[1].value as ReportValue.Text).value)
        assertEquals("18%", (report.sections.single().rows.single().fields[2].value as ReportValue.Text).value)
        assertEquals(rupees("100.00"), report.sections.single().rows.single().fields[3].value)
        assertEquals(rupees("18.00"), report.sections.single().rows.single().fields[4].value)
    }

    @Test
    fun salesHsnSummaryRejectsMalformedMoneyInsteadOfDroppingIt() {
        val report = BookReportPresentation.fromResponse(BookReportKind.SALES_HSN_SUMMARY, mapOf(
            "fp" to "042026",
            "data" to mapOf("hsn_b2c" to listOf(mapOf(
                "hsn_sc" to "2202", "uqc" to "PCS", "qty" to "1", "rt" to 18,
                "txval" to "100.001", "iamt" to "18.00", "camt" to "0.00",
                "samt" to "0.00", "csamt" to "0.00",
            ))),
            "validation" to mapOf("ok" to true, "errors" to emptyList<Any>()),
        ))
        assertNull(report)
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
