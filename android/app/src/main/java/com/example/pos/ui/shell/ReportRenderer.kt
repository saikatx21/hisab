package com.example.pos.ui.shell

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import com.example.pos.R
import com.example.pos.ui.IndianDatePolicy
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.ui.displayName
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.color.MaterialColors
import java.io.File
import java.math.BigDecimal
import java.util.Date

/**
 * Renders a [BookReportPresentation] as a native, scrollable report instead of
 * a raw JSON dump. Amounts are formatted in Indian digit grouping; semantic
 * status values become colored chips. The server remains the calculator.
 */
object ReportRenderer {

    fun formatRupees(amount: BigDecimal): String = IndianNumberPolicy.currency(amount)

    fun display(context: Context, value: ReportValue?): String {
        if (value == null) return ""
        return when (value) {
            is ReportValue.Text -> value.value
            is ReportValue.Date -> formatDate(value.value)
            is ReportValue.Label -> context.getString(value.value)
            is ReportValue.Rupees -> formatRupees(value.value)
            is ReportValue.Status -> context.getString(value.label)
        }
    }

    private fun formatDate(iso: String): String = IndianDatePolicy.display(iso)

    fun buildView(context: Context, report: BookReportPresentation): View {
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 8), dp(context, 8), dp(context, 8), dp(context, 8))
        }

        if (report.notice != null) {
            body.addView(noticeView(context, context.getString(report.notice)))
        }
        if (report.isEmpty) {
            body.addView(label(context, context.getString(R.string.report_empty), 14f, secondaryTextColor(context)))
        }

        if (report.metrics.isNotEmpty()) {
            body.addView(metricRow(context, report.metrics))
        }

        report.sections.forEach { section ->
            if (section.rows.isEmpty()) return@forEach
            body.addView(sectionTitle(context, context.getString(section.title)))
            section.rows.forEach { row -> body.addView(rowView(context, row, 0)) }
        }

        if (report.validationIssues.isNotEmpty()) {
            body.addView(sectionTitle(context, context.getString(R.string.report_gstr_validation_failed)))
            report.validationIssues.forEach { issue ->
                val text = if (issue.references.isEmpty()) issue.message
                else issue.message + "  (" + issue.references.joinToString(", ") + ")"
                body.addView(label(context, text, 13f, MaterialColors.getColor(
                    context, com.google.android.material.R.attr.colorError, Color.RED,
                )))
            }
        }
        return body
    }

    private fun metricRow(context: Context, metrics: List<ReportField>): View {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(context, 8))
        }
        metrics.forEach { metric ->
            val card = MaterialCardView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(context, 6) }
                radius = dp(context, 12).toFloat()
                cardElevation = dp(context, 1).toFloat()
            }
            val inner = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
            }
            inner.addView(label(context, context.getString(metric.label), 12f, secondaryTextColor(context)))
            inner.addView(label(context, display(context, metric.value), 18f, primaryTextColor(context), bold = true))
            card.addView(inner)
            container.addView(card)
        }
        return container
    }

    private fun rowView(context: Context, row: ReportRow, depth: Int): View {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 12 + depth * 16), dp(context, 8), dp(context, 12), dp(context, 8))
        }
        val titleLine = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleLine.addView(label(context, display(context, row.title), 15f, primaryTextColor(context), bold = true))
        row.metadata.forEach { meta ->
            if (meta is ReportValue.Status) {
                titleLine.addView(chip(context, context.getString(meta.label), toneColor(meta.tone)))
            } else if (display(context, meta).isNotBlank()) {
                titleLine.addView(label(context, display(context, meta), 12f, secondaryTextColor(context)))
            }
        }
        container.addView(titleLine)

        row.fields.forEach { field ->
            val line = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(context, 2), 0, 0)
            }
            line.addView(
                label(context, context.getString(field.label), 13f, secondaryTextColor(context)),
                0,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            line.addView(label(context, display(context, field.value), 14f, primaryTextColor(context), bold = true))
            container.addView(line)
        }
        row.details.forEach { detail -> container.addView(rowView(context, detail, depth + 1)) }
        return container
    }

    private fun noticeView(context: Context, message: String): View {
        val card = MaterialCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(context, 8) }
            radius = dp(context, 12).toFloat()
            setCardBackgroundColor(Color.parseColor("#FFF4E5"))
        }
        card.addView(label(context, message, 13f, Color.parseColor("#8A4B00")).apply {
            setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
        })
        return card
    }

    private fun sectionTitle(context: Context, text: String): View =
        label(context, text, 16f, primaryTextColor(context), bold = true).apply {
            setPadding(0, dp(context, 14), 0, dp(context, 4))
        }

    private fun label(
        context: Context,
        text: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
    ): TextView = TextView(context).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setPadding(dp(context, 2), dp(context, 2), dp(context, 2), dp(context, 2))
    }

    private fun chip(context: Context, text: String, color: Int): Chip = Chip(context).apply {
        this.text = text
        isClickable = false
        isCheckable = false
        chipBackgroundColor = android.content.res.ColorStateList.valueOf(color)
        setTextColor(Color.WHITE)
        textSize = 11f
    }

    private fun toneColor(tone: StatusTone): Int = when (tone) {
        StatusTone.POSITIVE -> Color.parseColor("#1B6E3C")
        StatusTone.WARNING -> Color.parseColor("#8A4B00")
        StatusTone.NEGATIVE -> Color.parseColor("#B3261E")
        StatusTone.NEUTRAL -> Color.parseColor("#44546A")
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private fun primaryTextColor(context: Context): Int =
        MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)

    private fun secondaryTextColor(context: Context): Int =
        MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY)

    // ------------------------------------------------------------------
    // Export
    // ------------------------------------------------------------------

    fun csv(context: Context, report: BookReportPresentation): String {
        val out = StringBuilder()
        fun q(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""
        out.append(q(context.getString(report.kind.titleRes))).append('\n')
        out.append(q("Period")).append(',').append(q(report.period?.toString().orEmpty())).append('\n')
        report.metrics.forEach { metric ->
            out.append(q(context.getString(metric.label))).append(',')
                .append(q(display(context, metric.value))).append('\n')
        }
        report.sections.forEach { section ->
            out.append('\n').append(q(context.getString(section.title))).append('\n')
            section.rows.forEach { row ->
                out.append(q(display(context, row.title)))
                row.metadata.forEach { out.append(',').append(q(display(context, it))) }
                row.fields.forEach { field ->
                    out.append(',').append(q(context.getString(field.label)))
                    out.append(',').append(q(display(context, field.value)))
                }
                out.append('\n')
                row.details.forEach { detail ->
                    out.append(q("  " + display(context, detail.title)))
                    detail.fields.forEach { field ->
                        out.append(',').append(q(context.getString(field.label)))
                        out.append(',').append(q(display(context, field.value)))
                    }
                    out.append('\n')
                }
            }
        }
        return out.toString()
    }

    fun shareCsv(context: Context, report: BookReportPresentation) {
        val file = File(exportDir(context), "report-${report.kind.name.lowercase()}-${System.currentTimeMillis()}.csv")
        file.writeText(csv(context, report))
        share(context, file, "text/csv", context.getString(R.string.report_share_csv))
    }

    fun shareCsvContent(context: Context, fileName: String, title: String, content: String) {
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "report.csv" }
        val file = File(exportDir(context), "$safeName-${System.currentTimeMillis()}.csv")
        file.writeText(content)
        share(context, file, "text/csv", title)
    }

    fun shareOtherIncomePdf(
        context: Context,
        transactions: List<com.example.pos.net.PosApi.OtherIncomeTransaction>,
        period: ReportPeriod?,
        companyName: String?,
    ) {
        val rows = transactions.map { transaction ->
            ReportRow(
                title = ReportValue.Date(transaction.date),
                metadata = listOf(ReportValue.Text(displayName(transaction.mode))),
                fields = listOf(
                    ReportField(R.string.business_other_income_narration, ReportValue.Text(transaction.narration)),
                    ReportField(R.string.business_other_income_client_reference, ReportValue.Text(transaction.clientRef)),
                    ReportField(
                        R.string.report_amount,
                        ReportValue.Rupees(BigDecimal.valueOf(transaction.amountPaise, 2)),
                    ),
                ),
            )
        }
        sharePdf(
            context,
            BookReportPresentation(
                kind = BookReportKind.ALL_TRANSACTIONS,
                period = period,
                notice = null,
                metrics = emptyList(),
                sections = listOf(ReportSection(R.string.report_other_income, rows)),
                validationIssues = emptyList(),
                isEmpty = rows.isEmpty(),
            ),
            companyName,
            context.getString(R.string.report_other_income),
            "other-income",
        )
    }

    fun shareStockItemsCsv(context: Context, csv: String) {
        val file = File(exportDir(context), "hisab-stock-items-${System.currentTimeMillis()}.csv")
        file.writeText(csv)
        share(context, file, "text/csv", context.getString(R.string.item_export_stock))
    }

    fun sharePdf(
        context: Context,
        report: BookReportPresentation,
        companyName: String? = null,
        titleOverride: String? = null,
        fileNameOverride: String? = null,
    ) {
        val fileName = fileNameOverride
            ?.replace(Regex("[^A-Za-z0-9._-]"), "_")
            ?.takeUnless { it.isBlank() }
            ?: "report-${report.kind.name.lowercase()}"
        val file = File(exportDir(context), "$fileName-${System.currentTimeMillis()}.pdf")
        val document = PdfDocument()
        val pageWidth = ReportPdfLayoutPolicy.PAGE_WIDTH
        val pageHeight = ReportPdfLayoutPolicy.PAGE_HEIGHT
        val margin = ReportPdfLayoutPolicy.MARGIN
        val contentWidth = pageWidth - margin * 2
        val ink = Color.rgb(24, 43, 56)
        val muted = Color.rgb(76, 96, 108)
        val family = ReportPdfLayoutPolicy.family(report.kind)
        val accent = when (family) {
            ReportPdfLayoutPolicy.Family.LEDGER -> Color.rgb(22, 111, 119)
            ReportPdfLayoutPolicy.Family.STATEMENT -> Color.rgb(37, 79, 120)
            ReportPdfLayoutPolicy.Family.REGISTER -> Color.rgb(145, 82, 28)
            ReportPdfLayoutPolicy.Family.TAX -> Color.rgb(103, 71, 145)
            ReportPdfLayoutPolicy.Family.INVENTORY -> Color.rgb(43, 111, 73)
            ReportPdfLayoutPolicy.Family.OPERATIONS -> Color.rgb(74, 94, 111)
        }
        val accentSurface = when (family) {
            ReportPdfLayoutPolicy.Family.LEDGER -> Color.rgb(235, 246, 247)
            ReportPdfLayoutPolicy.Family.STATEMENT -> Color.rgb(237, 243, 249)
            ReportPdfLayoutPolicy.Family.REGISTER -> Color.rgb(250, 243, 234)
            ReportPdfLayoutPolicy.Family.TAX -> Color.rgb(245, 240, 250)
            ReportPdfLayoutPolicy.Family.INVENTORY -> Color.rgb(237, 247, 240)
            ReportPdfLayoutPolicy.Family.OPERATIONS -> Color.rgb(240, 244, 247)
        }
        val teal = accent
        val line = Color.rgb(214, 225, 230)
        val surface = Color.rgb(247, 250, 251)
        val tealSurface = accentSurface
        val warningSurface = Color.rgb(255, 248, 231)
        val warningInk = Color.rgb(112, 76, 12)
        val errorSurface = Color.rgb(255, 241, 240)
        val errorInk = Color.rgb(150, 42, 42)
        val regularTypeface = ResourcesCompat.getFont(context, R.font.navi_body_regular) ?: Typeface.DEFAULT
        val mediumTypeface = ResourcesCompat.getFont(context, R.font.navi_body_demibold)
            ?: Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val headlineTypeface = ResourcesCompat.getFont(context, R.font.navi_headline_regular) ?: regularTypeface
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = 9.5f
            typeface = regularTypeface
        }
        val small = Paint(body).apply { color = muted; textSize = 8.5f }
        val value = Paint(body).apply {
            textSize = 10.5f
            typeface = mediumTypeface
        }
        val heading = Paint(body).apply {
            textSize = 20f
            typeface = headlineTypeface
        }
        val bold = Paint(body).apply {
            textSize = 10.5f
            typeface = mediumTypeface
        }
        val brand = Paint(bold).apply { color = teal; textSize = 10f }
        val reportKicker = Paint(small).apply { textSize = 8f }
        val companyPaint = Paint(value).apply { textSize = 10f }
        val titlePaint = Paint(heading).apply { color = ink }
        val periodPaint = Paint(small).apply { textSize = 8.5f }
        val footerPaint = Paint(small).apply { textSize = 8f }
        val surfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surface }
        val tealSurfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tealSurface }
        val warningSurfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = warningSurface }
        val errorSurfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = errorSurface }
        val tealPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = teal }
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = line
            style = Paint.Style.STROKE
            strokeWidth = 0.75f
        }
        val divider = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = line; strokeWidth = 0.6f }

        val company = companyName?.trim().takeUnless { it.isNullOrEmpty() }
            ?.let(::displayName) ?: "Hisab"
        val reportTitle = titleOverride ?: context.getString(report.kind.titleRes)
        val reportPeriod = periodLabel(report.period)
        val generatedOn = IndianDatePolicy.display(Date())
        val companyLines = wrapped(company, companyPaint, contentWidth)
        val titleLines = wrapped(reportTitle, titlePaint, contentWidth)
        val periodWidth = contentWidth - 150f
        val periodLines = reportPeriod.takeIf(String::isNotEmpty)
            ?.let { wrapped("Period: $it", periodPaint, periodWidth) }.orEmpty()
        val companyTop = 43f
        val companyLineHeight = 13f
        val titleTop = companyTop + companyLines.size * companyLineHeight + 5f
        val titleLineHeight = 22f
        val periodTop = titleTop + titleLines.size * titleLineHeight + 5f
        val headerLineHeight = 12f
        val bodyTop = periodTop + maxOf(periodLines.size, 1) * headerLineHeight + 17f
        val bodyBottom = ReportPdfLayoutPolicy.BODY_BOTTOM
        var pageNumber = 0
        var page: PdfDocument.Page? = null
        var y = 0f

        fun startPage() {
            pageNumber += 1
            page = document.startPage(
                PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create(),
            )
            val canvas = page!!.canvas
            canvas.drawColor(Color.WHITE)
            canvas.drawRect(0f, 0f, pageWidth.toFloat(), 4f, tealPaint)
            canvas.drawText("HISAB", margin, 25f, brand)
            val kicker = when (family) {
                ReportPdfLayoutPolicy.Family.LEDGER -> "BOOKS & LEDGER"
                ReportPdfLayoutPolicy.Family.STATEMENT -> "FINANCIAL STATEMENT"
                ReportPdfLayoutPolicy.Family.REGISTER -> "TRANSACTION REGISTER"
                ReportPdfLayoutPolicy.Family.TAX -> "GST COMPLIANCE"
                ReportPdfLayoutPolicy.Family.INVENTORY -> "INVENTORY REPORT"
                ReportPdfLayoutPolicy.Family.OPERATIONS -> "BUSINESS ACTIVITY"
            }
            canvas.drawText(kicker, pageWidth - margin - reportKicker.measureText(kicker), 25f, reportKicker)
            companyLines.forEachIndexed { index, text ->
                canvas.drawText(text, margin, companyTop + (index + 1) * companyLineHeight, companyPaint)
            }
            titleLines.forEachIndexed { index, text ->
                canvas.drawText(text, margin, titleTop + (index + 1) * titleLineHeight, titlePaint)
            }
            periodLines.forEachIndexed { index, text ->
                canvas.drawText(text, margin, periodTop + (index + 1) * headerLineHeight, periodPaint)
            }
            val generatedText = "Generated: $generatedOn"
            val generatedX = pageWidth - margin - periodPaint.measureText(generatedText)
            canvas.drawText(generatedText, generatedX, periodTop + headerLineHeight, periodPaint)
            canvas.drawLine(margin, bodyTop - 8f, pageWidth - margin, bodyTop - 8f, divider)
            canvas.drawLine(margin, ReportPdfLayoutPolicy.FOOTER_RULE_Y, pageWidth - margin,
                ReportPdfLayoutPolicy.FOOTER_RULE_Y, divider)
            val footer = "Generated by Hisab"
            canvas.drawText(footer, margin, ReportPdfLayoutPolicy.FOOTER_BASELINE, footerPaint)
            val pageLabel = "Page $pageNumber"
            canvas.drawText(
                pageLabel,
                pageWidth - margin - footerPaint.measureText(pageLabel),
                ReportPdfLayoutPolicy.FOOTER_BASELINE,
                footerPaint,
            )
            y = bodyTop
        }

        fun finishPage() {
            page?.let(document::finishPage)
            page = null
        }

        fun ensureSpace(height: Float): Boolean {
            var pageChanged = false
            if (page == null) {
                startPage()
                pageChanged = true
            }
            if (y + height > bodyBottom && y > bodyTop) {
                finishPage()
                startPage()
                pageChanged = true
            }
            return pageChanged
        }

        fun paragraph(text: String, paint: Paint, x: Float, width: Float, lineHeight: Float) {
            wrapped(text, paint, width).forEach { row ->
                ensureSpace(lineHeight)
                page!!.canvas.drawText(row, x, y + lineHeight, paint)
                y += lineHeight
            }
        }

        fun sectionTitle(title: String) {
            val lines = wrapped(title, bold, contentWidth - 22f)
            val height = 10f + maxOf(lines.size, 1) * 13f
            ensureSpace(height + 4f)
            val top = y
            page!!.canvas.drawRoundRect(margin, top, pageWidth - margin, top + height, 4f, 4f, tealSurfacePaint)
            page!!.canvas.drawRoundRect(margin, top, pageWidth - margin, top + height, 4f, 4f, border)
            page!!.canvas.drawRoundRect(margin, top, margin + 3f, top + height, 1.5f, 1.5f, tealPaint)
            lines.forEachIndexed { index, text ->
                page!!.canvas.drawText(text, margin + 11f, top + 14f + index * 13f, bold)
            }
            y += height + 6f
        }

        fun drawCallout(text: String, fillPaint: Paint, textColor: Int) {
            val calloutPaint = Paint(body).apply { color = textColor }
            val lines = wrapped(text, calloutPaint, contentWidth - 28f)
            lines.chunked(5).forEach { chunk ->
                val height = 12f + chunk.size * 12f
                ensureSpace(height + 6f)
                val top = y
                page!!.canvas.drawRoundRect(margin, top, pageWidth - margin, top + height, 5f, 5f, fillPaint)
                page!!.canvas.drawRoundRect(margin, top, pageWidth - margin, top + height, 5f, 5f, border)
                page!!.canvas.drawRoundRect(margin, top, margin + 3f, top + height, 1.5f, 1.5f, tealPaint)
                chunk.forEachIndexed { index, line ->
                    page!!.canvas.drawText(line, margin + 12f, top + 18f + index * 12f, calloutPaint)
                }
                y += height + 6f
            }
        }

        fun metricRow(metrics: List<ReportField>) {
            val gap = 8f
            val columnWidth = ReportPdfLayoutPolicy.metricColumnWidth(contentWidth, gap)
            metrics.chunked(2).forEach { pair ->
                val cards = pair.map { metric ->
                    val labelLines = wrapped(context.getString(metric.label), small, columnWidth - 22f)
                    val valueLines = wrapped(display(context, metric.value), value, columnWidth - 22f)
                    Triple(metric, labelLines, valueLines)
                }
                val rowHeight = cards.maxOf { (_, labels, values) ->
                    ReportPdfLayoutPolicy.metricCardHeight(labels.size, values.size)
                }
                ensureSpace(rowHeight + 8f)
                cards.forEachIndexed { index, (metric, labelLines, valueLines) ->
                    val left = margin + index * (columnWidth + gap)
                    val top = y
                    val canvas = page!!.canvas
                    canvas.drawRoundRect(left, top, left + columnWidth, top + rowHeight, 5f, 5f, surfacePaint)
                    canvas.drawRoundRect(left, top, left + columnWidth, top + rowHeight, 5f, 5f, border)
                    canvas.drawRoundRect(left, top, left + 3f, top + rowHeight, 1.5f, 1.5f, tealPaint)
                    labelLines.forEachIndexed { lineIndex, text ->
                        canvas.drawText(text, left + 10f,
                            top + 17f + lineIndex * ReportPdfLayoutPolicy.METRIC_LABEL_LINE_HEIGHT, small)
                    }
                    val valueTop = top + 17f + labelLines.size * ReportPdfLayoutPolicy.METRIC_LABEL_LINE_HEIGHT + 3f
                    valueLines.forEachIndexed { lineIndex, text ->
                        canvas.drawText(text, left + 10f,
                            valueTop + lineIndex * ReportPdfLayoutPolicy.METRIC_VALUE_LINE_HEIGHT, value)
                    }
                }
                y += rowHeight + 8f
            }
        }

        fun rowTitleHeight(titleLines: List<String>, metadataLines: List<String>): Float =
            8f + maxOf(titleLines.size, 1) * 13f + metadataLines.size * 11f + 5f

        fun drawRowTitle(
            titleLines: List<String>,
            metadataLines: List<String>,
            depth: Int,
            reserveAfter: Float = 0f,
        ) {
            val height = rowTitleHeight(titleLines, metadataLines)
            ensureSpace(height + reserveAfter)
            val left = margin + depth * 12f
            val right = pageWidth - margin
            val top = y
            val canvas = page!!.canvas
            canvas.drawRoundRect(left, top, right, top + height, 4f, 4f, surfacePaint)
            canvas.drawRoundRect(left, top, left + 2.5f, top + height, 1.25f, 1.25f, tealPaint)
            titleLines.forEachIndexed { index, text ->
                canvas.drawText(text, left + 9f, top + 15f + index * 13f, bold)
            }
            metadataLines.forEachIndexed { index, text ->
                canvas.drawText(text, left + 9f,
                    top + 15f + titleLines.size * 13f + index * 11f, small)
            }
            y += height
        }

        fun reportRow(row: ReportRow, depth: Int = 0) {
            val indent = depth * 12f
            val left = margin + indent + 9f
            val right = pageWidth - margin
            val width = right - left
            val titleLines = wrapped(display(context, row.title), bold, width)
            val metadataText = row.metadata.map { display(context, it) }
                .filter(String::isNotBlank).joinToString("  |  ")
            val metadataLines = metadataText.takeIf(String::isNotBlank)
                ?.let { wrapped(it, small, width) }.orEmpty()
            val labelWidth = width * 0.54f
            val valueWidth = width - labelWidth - 16f
            val firstFieldHeight = row.fields.firstOrNull()?.let { field ->
                val labels = wrapped(context.getString(field.label), small, labelWidth - 10f)
                val values = wrapped(display(context, field.value), value, valueWidth - 10f)
                ReportPdfLayoutPolicy.fieldRowHeight(labels.size, values.size)
            } ?: 0f
            drawRowTitle(titleLines, metadataLines, depth, firstFieldHeight)

            row.fields.forEach { field ->
                val labelLines = wrapped(context.getString(field.label), small, labelWidth - 10f)
                val valueLines = wrapped(display(context, field.value), value, valueWidth - 10f)
                val rowHeight = ReportPdfLayoutPolicy.fieldRowHeight(labelLines.size, valueLines.size)
                if (ensureSpace(rowHeight)) {
                    drawRowTitle(titleLines, metadataLines, depth, rowHeight)
                }
                val top = y
                val canvas = page!!.canvas
                canvas.drawRect(left - 9f, top, right, top + rowHeight, surfacePaint)
                labelLines.forEachIndexed { index, text ->
                    canvas.drawText(text, left, top + 12f + index * ReportPdfLayoutPolicy.FIELD_LINE_HEIGHT, small)
                }
                valueLines.forEachIndexed { index, text ->
                    val x = right - 5f - value.measureText(text)
                    canvas.drawText(text, x, top + 12f + index * ReportPdfLayoutPolicy.FIELD_LINE_HEIGHT, value)
                }
                canvas.drawLine(left - 9f, top + rowHeight, right, top + rowHeight, divider)
                y += rowHeight
            }
            row.details.forEach { reportRow(it, depth + 1) }
            ensureSpace(7f)
            page!!.canvas.drawLine(left - 2f, y + 2f, right, y + 2f, divider)
            y += 7f
        }

        fun reportTable(rows: List<ReportRow>) {
            val first = rows.firstOrNull() ?: return
            val fieldLabels = first.fields.map { context.getString(it.label) }
            if (rows.any { row -> row.fields.map { it.label } != first.fields.map { it.label } }) {
                rows.forEach { reportRow(it) }
                return
            }
            val columnCount = fieldLabels.size + 2
            val weights = when {
                columnCount <= 3 -> listOf(0.40f, 0.24f) + List(fieldLabels.size) { 0.36f / fieldLabels.size.coerceAtLeast(1) }
                else -> listOf(0.31f, 0.21f) + List(fieldLabels.size) { 0.48f / fieldLabels.size.coerceAtLeast(1) }
            }
            val widths = weights.map { contentWidth * it }
            val lefts = widths.runningFold(margin) { current, width -> current + width }.dropLast(1)
            val headers = listOf(
                when (report.kind) {
                    BookReportKind.TRIAL_BALANCE -> context.getString(R.string.report_accounts)
                    BookReportKind.ALL_TRANSACTIONS, BookReportKind.SALES_REGISTER,
                    BookReportKind.BILL_WISE_PROFIT,
                    BookReportKind.EXPENSE_TRANSACTIONS,
                    BookReportKind.PURCHASE_REGISTER, BookReportKind.ORDER_TRANSACTIONS,
                    BookReportKind.ORDER_ITEMS -> context.getString(R.string.report_documents)
                    BookReportKind.STOCK_SUMMARY, BookReportKind.STOCK_CATEGORY_SUMMARY,
                    BookReportKind.LOW_STOCK -> context.getString(R.string.report_stock_items)
                    BookReportKind.LOAN_SUMMARY -> context.getString(R.string.report_loan_accounts)
                    BookReportKind.FIXED_ASSET_REGISTER -> context.getString(R.string.report_fixed_assets)
                    else -> context.getString(R.string.report_accounts)
                },
                context.getString(R.string.report_pdf_column_details),
            ) + fieldLabels
            val cellPadding = 5f
            val cellLineHeight = 10f
            val headerHeight = maxOf(23f, headers.mapIndexed { index, text ->
                wrapped(text, small, widths[index] - cellPadding * 2).size * cellLineHeight + 8f
            }.maxOrNull() ?: 23f)

            fun drawTableHeader() {
                val canvas = page!!.canvas
                canvas.drawRoundRect(margin, y, pageWidth - margin, y + headerHeight, 3f, 3f, tealSurfacePaint)
                headers.forEachIndexed { index, text ->
                    val lines = wrapped(text, small, widths[index] - cellPadding * 2)
                    lines.forEachIndexed { line, value ->
                        canvas.drawText(value, lefts[index] + cellPadding,
                            y + 10f + line * cellLineHeight, brand)
                    }
                }
                canvas.drawLine(margin, y + headerHeight, pageWidth - margin, y + headerHeight, border)
                y += headerHeight
            }

            ensureSpace(headerHeight)
            drawTableHeader()
            rows.forEachIndexed { rowIndex, row ->
                val detail = row.metadata.map { display(context, it) }.filter(String::isNotBlank).joinToString(" · ")
                val values = listOf(display(context, row.title), detail) + row.fields.map { display(context, it.value) }
                val wrappedCells = values.mapIndexed { index, text ->
                    wrapped(text, if (index >= 2) value else body, widths[index] - cellPadding * 2)
                }
                val lineCount = wrappedCells.maxOf { it.size.coerceAtLeast(1) }
                val rowHeight = maxOf(24f, 8f + lineCount * cellLineHeight)
                if (ensureSpace(rowHeight + headerHeight)) drawTableHeader()
                val top = y
                val canvas = page!!.canvas
                if (rowIndex % 2 == 1) {
                    canvas.drawRect(margin, top, pageWidth - margin, top + rowHeight, surfacePaint)
                }
                values.forEachIndexed { index, _ ->
                    val lines = wrappedCells[index]
                    lines.forEachIndexed { lineIndex, text ->
                        val baseline = top + 13f + lineIndex * cellLineHeight
                        if (index >= 2) {
                            val x = lefts[index] + widths[index] - cellPadding - value.measureText(text)
                            canvas.drawText(text, x.coerceAtLeast(lefts[index] + cellPadding), baseline, value)
                        } else {
                            canvas.drawText(text, lefts[index] + cellPadding, baseline,
                                if (index == 0) bold else small)
                        }
                    }
                    if (index > 0) canvas.drawLine(lefts[index], top, lefts[index], top + rowHeight, divider)
                }
                canvas.drawLine(margin, top + rowHeight, pageWidth - margin, top + rowHeight, divider)
                y += rowHeight
            }
        }

        try {
            if (report.notice != null) {
                // Start lazily so a notice-only report still receives a header.
                startPage()
                drawCallout(context.getString(report.notice), warningSurfacePaint, warningInk)
            }
            if (report.metrics.isNotEmpty()) {
                if (page == null) startPage()
                metricRow(report.metrics)
            }
            if (report.isEmpty) {
                if (page == null) startPage()
                drawCallout(context.getString(R.string.report_empty), tealSurfacePaint, ink)
            }
            report.sections.forEach { section ->
                if (section.rows.isEmpty()) return@forEach
                if (page == null) startPage()
                sectionTitle(context.getString(section.title))
                if (ReportPdfLayoutPolicy.usesTable(report.kind)) reportTable(section.rows)
                else section.rows.forEach { reportRow(it) }
            }
            if (report.validationIssues.isNotEmpty()) {
                if (page == null) startPage()
                sectionTitle(context.getString(R.string.report_gstr_validation_failed))
                report.validationIssues.forEach { issue ->
                    val details = if (issue.references.isEmpty()) issue.message
                    else issue.message + "  (" + issue.references.joinToString(", ") + ")"
                    drawCallout(details, errorSurfacePaint, errorInk)
                }
            }
            if (page == null) startPage()
            finishPage()
            file.outputStream().use(document::writeTo)
        } finally {
            page?.let(document::finishPage)
            document.close()
        }
        val shareTitle = context.getString(R.string.report_share_pdf)
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.report_pdf_ready)
            .setMessage(reportTitle)
            .setPositiveButton(R.string.report_view_pdf) { _, _ ->
                ReportPdfPreviewDialog.show(context, file) {
                    share(context, file, "application/pdf", shareTitle)
                }
            }
            .setNeutralButton(R.string.report_share_pdf) { _, _ ->
                share(context, file, "application/pdf", shareTitle)
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun periodLabel(period: ReportPeriod?): String = when (period) {
        null -> ""
        is ReportPeriod.Range -> "${formatDate(period.from)} - ${formatDate(period.to)}"
        is ReportPeriod.AsOf -> "As of ${formatDate(period.date)}"
        is ReportPeriod.FilingMonth -> "${period.month.toString().padStart(2, '0')}/${period.year}"
    }

    private fun wrapped(text: String, paint: Paint, maxWidth: Float): List<String> {
        if (text.isEmpty()) return listOf("")
        val width = maxWidth.coerceAtLeast(1f)
        val words = text.split(Regex("\\s+"))
        val out = mutableListOf<String>()
        var current = StringBuilder()
        words.forEach { word ->
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) > width) {
                if (current.isNotEmpty()) {
                    out += current.toString()
                    current = StringBuilder()
                }
                var remaining = word
                while (remaining.isNotEmpty() && paint.measureText(remaining) > width) {
                    val count = paint.breakText(remaining, true, width, null).coerceAtLeast(1)
                    out += remaining.substring(0, count)
                    remaining = remaining.substring(count)
                }
                current.append(remaining)
            } else {
                current = StringBuilder(candidate)
            }
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }

    private fun exportDir(context: Context): File =
        File(context.cacheDir, "bills").apply { mkdirs() }

    private fun share(context: Context, file: File, mime: String, title: String) {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, title))
    }
}
