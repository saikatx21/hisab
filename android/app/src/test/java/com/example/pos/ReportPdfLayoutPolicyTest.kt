package com.example.pos

import com.example.pos.ui.shell.ReportPdfLayoutPolicy
import com.example.pos.ui.shell.BookReportKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportPdfLayoutPolicyTest {
    @Test
    fun pageBodyAndFooterStayInsideThePrintablePage() {
        assertTrue(ReportPdfLayoutPolicy.BODY_BOTTOM < ReportPdfLayoutPolicy.FOOTER_RULE_Y)
        assertTrue(ReportPdfLayoutPolicy.FOOTER_RULE_Y < ReportPdfLayoutPolicy.FOOTER_BASELINE)
        assertTrue(ReportPdfLayoutPolicy.FOOTER_BASELINE < ReportPdfLayoutPolicy.PAGE_HEIGHT)
    }

    @Test
    fun twoMetricCardsFillTheAvailableRowWithoutOverlapping() {
        val contentWidth = ReportPdfLayoutPolicy.PAGE_WIDTH - ReportPdfLayoutPolicy.MARGIN * 2
        val gap = 8f
        val columnWidth = ReportPdfLayoutPolicy.metricColumnWidth(contentWidth.toFloat(), gap)

        assertEquals(contentWidth.toFloat(), columnWidth * 2 + gap, 0.01f)
    }

    @Test
    fun cardAndFieldHeightsGrowToFitWrappedLines() {
        assertTrue(
            ReportPdfLayoutPolicy.metricCardHeight(labelLines = 2, valueLines = 3) >
                ReportPdfLayoutPolicy.metricCardHeight(labelLines = 1, valueLines = 1),
        )
        assertEquals(
            ReportPdfLayoutPolicy.FIELD_LINE_HEIGHT * 3 + 8f,
            ReportPdfLayoutPolicy.fieldRowHeight(labelLines = 3, valueLines = 2),
            0.01f,
        )
    }

    @Test
    fun reportFamiliesHaveDistinctVisualIdentitiesAndDenseReportsUseTables() {
        assertEquals(ReportPdfLayoutPolicy.Family.REGISTER, ReportPdfLayoutPolicy.family(BookReportKind.SALES_REGISTER))
        assertEquals(ReportPdfLayoutPolicy.Family.REGISTER, ReportPdfLayoutPolicy.family(BookReportKind.BILL_WISE_PROFIT))
        assertEquals(ReportPdfLayoutPolicy.Family.REGISTER, ReportPdfLayoutPolicy.family(BookReportKind.PARTY_TRADE_SUMMARY))
        assertEquals(ReportPdfLayoutPolicy.Family.REGISTER, ReportPdfLayoutPolicy.family(BookReportKind.PARTY_PROFITABILITY))
        assertEquals(ReportPdfLayoutPolicy.Family.STATEMENT, ReportPdfLayoutPolicy.family(BookReportKind.BALANCE_SHEET))
        assertEquals(ReportPdfLayoutPolicy.Family.TAX, ReportPdfLayoutPolicy.family(BookReportKind.GSTR1))
        assertEquals(ReportPdfLayoutPolicy.Family.INVENTORY, ReportPdfLayoutPolicy.family(BookReportKind.STOCK_SUMMARY))
        assertTrue(ReportPdfLayoutPolicy.usesTable(BookReportKind.TRIAL_BALANCE))
        assertTrue(ReportPdfLayoutPolicy.usesTable(BookReportKind.SALES_REGISTER))
        assertTrue(ReportPdfLayoutPolicy.usesTable(BookReportKind.BILL_WISE_PROFIT))
        assertTrue(ReportPdfLayoutPolicy.usesTable(BookReportKind.PARTY_TRADE_SUMMARY))
        assertTrue(ReportPdfLayoutPolicy.usesTable(BookReportKind.PARTY_PROFITABILITY))
        assertTrue(ReportPdfLayoutPolicy.usesTable(BookReportKind.STOCK_SUMMARY))
        assertTrue(ReportPdfLayoutPolicy.usesTable(BookReportKind.CASH_BOOK))
        assertTrue(ReportPdfLayoutPolicy.usesTable(BookReportKind.BANK_REGISTER))
        assertTrue(ReportPdfLayoutPolicy.usesTable(BookReportKind.EXPENSE_SUMMARY))
        assertTrue(ReportPdfLayoutPolicy.usesTable(BookReportKind.EXPENSE_TRANSACTIONS))
        assertTrue(ReportPdfLayoutPolicy.usesTable(BookReportKind.LOAN_SUMMARY))
        assertTrue(ReportPdfLayoutPolicy.usesTable(BookReportKind.FIXED_ASSET_REGISTER))
        assertEquals(ReportPdfLayoutPolicy.Family.REGISTER, ReportPdfLayoutPolicy.family(BookReportKind.FIXED_ASSET_REGISTER))
        assertEquals(ReportPdfLayoutPolicy.Family.REGISTER, ReportPdfLayoutPolicy.family(BookReportKind.EXPENSE_TRANSACTIONS))
        assertTrue(!ReportPdfLayoutPolicy.usesTable(BookReportKind.PROFIT_LOSS))
        assertTrue(!ReportPdfLayoutPolicy.usesTable(BookReportKind.STOCK_DETAIL))
    }
}
