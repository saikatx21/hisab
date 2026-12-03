package com.example.pos.ui.shell

/** Page geometry shared by the print renderer and its layout tests. */
internal object ReportPdfLayoutPolicy {
    const val PAGE_WIDTH = 595
    const val PAGE_HEIGHT = 842
    const val MARGIN = 36f
    const val BODY_BOTTOM = 784f
    const val FOOTER_RULE_Y = 798f
    const val FOOTER_BASELINE = 817f
    const val METRIC_LABEL_LINE_HEIGHT = 10f
    const val METRIC_VALUE_LINE_HEIGHT = 14f
    const val FIELD_LINE_HEIGHT = 12f

    fun metricColumnWidth(availableWidth: Float, gap: Float): Float =
        ((availableWidth - gap) / 2f).coerceAtLeast(1f)

    fun metricCardHeight(labelLines: Int, valueLines: Int): Float =
        11f + labelLines.coerceAtLeast(1) * METRIC_LABEL_LINE_HEIGHT +
            valueLines.coerceAtLeast(1) * METRIC_VALUE_LINE_HEIGHT

    fun fieldRowHeight(labelLines: Int, valueLines: Int): Float =
        8f + maxOf(labelLines, valueLines, 1) * FIELD_LINE_HEIGHT
}
