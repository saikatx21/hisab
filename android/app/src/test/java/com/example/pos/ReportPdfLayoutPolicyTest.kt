package com.example.pos

import com.example.pos.ui.shell.ReportPdfLayoutPolicy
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
}
