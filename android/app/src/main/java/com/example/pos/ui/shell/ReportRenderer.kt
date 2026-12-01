package com.example.pos.ui.shell

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.FileProvider
import com.example.pos.R
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import java.io.File
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Renders a [BookReportPresentation] as a native, scrollable report instead of
 * a raw JSON dump. Amounts are formatted in Indian digit grouping; semantic
 * status values become colored chips. The server remains the calculator.
 */
object ReportRenderer {

    fun formatRupees(amount: BigDecimal): String {
        val negative = amount.signum() < 0
        val normalized = amount.abs().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()
        val parts = normalized.split('.')
        val whole = parts[0]
        val decimals = parts.getOrElse(1) { "00" }
        val grouped = when {
            whole.length <= 3 -> whole
            else -> {
                val head = whole.length - 3
                val firstGroup = whole.substring(0, head).reversed().chunked(2).joinToString(",").reversed()
                "$firstGroup,${whole.substring(head)}"
            }
        }
        return (if (negative) "-" else "") + "\u20B9 " + grouped + "." + decimals
    }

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

    private fun formatDate(iso: String): String = runCatching {
        val input = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val output = SimpleDateFormat("dd MMM yyyy", Locale.US)
        output.format(input.parse(iso) ?: return iso)
    }.getOrDefault(iso)

    fun buildView(context: Context, report: BookReportPresentation): View {
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 8), dp(context, 8), dp(context, 8), dp(context, 8))
        }

        if (report.notice != null) {
            body.addView(noticeView(context, context.getString(report.notice)))
        }
        if (report.isEmpty) {
            body.addView(label(context, context.getString(R.string.report_empty), 14f, Color.GRAY))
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
                body.addView(label(context, text, 13f, Color.parseColor("#B3261E")))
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
            inner.addView(label(context, context.getString(metric.label), 12f, Color.GRAY))
            inner.addView(label(context, display(context, metric.value), 18f, Color.BLACK, bold = true))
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
        titleLine.addView(label(context, display(context, row.title), 15f, Color.BLACK, bold = true))
        row.metadata.forEach { meta ->
            if (meta is ReportValue.Status) {
                titleLine.addView(chip(context, context.getString(meta.label), toneColor(meta.tone)))
            } else if (display(context, meta).isNotBlank()) {
                titleLine.addView(label(context, display(context, meta), 12f, Color.GRAY))
            }
        }
        container.addView(titleLine)

        row.fields.forEach { field ->
            val line = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(context, 2), 0, 0)
            }
            line.addView(
                label(context, context.getString(field.label), 13f, Color.GRAY),
                0,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            line.addView(label(context, display(context, field.value), 14f, Color.BLACK, bold = true))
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
        label(context, text, 16f, Color.BLACK, bold = true).apply {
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

    fun shareStockItemsCsv(context: Context, csv: String) {
        val file = File(exportDir(context), "hisab-stock-items-${System.currentTimeMillis()}.csv")
        file.writeText(csv)
        share(context, file, "text/csv", context.getString(R.string.item_export_stock))
    }

    fun sharePdf(context: Context, report: BookReportPresentation) {
        val file = File(exportDir(context), "report-${report.kind.name.lowercase()}-${System.currentTimeMillis()}.pdf")
        val document = PdfDocument()
        val paint = Paint().apply { textSize = 10f; color = Color.BLACK }
        val bold = Paint().apply { textSize = 14f; color = Color.BLACK; typeface = Typeface.DEFAULT_BOLD }
        val lines = plainLines(context, report)
        val pageWidth = 595
        val pageHeight = 842
        val margin = 36f
        var pageNumber = 1
        var page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
        var canvas = page.canvas
        var y = margin
        lines.forEach { line ->
            val wrapped = wrap(line, bold, pageWidth - margin * 2)
            wrapped.forEach { text ->
                if (y > pageHeight - margin) {
                    document.finishPage(page)
                    pageNumber += 1
                    page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
                    canvas = page.canvas
                    y = margin
                }
                canvas.drawText(text, margin, y, if (text.startsWith("#")) bold else paint)
                y += if (text.startsWith("#")) 18f else 14f
            }
        }
        document.finishPage(page)
        file.outputStream().use { document.writeTo(it) }
        document.close()
        share(context, file, "application/pdf", context.getString(R.string.report_share_pdf))
    }

    private fun plainLines(context: Context, report: BookReportPresentation): List<String> {
        val lines = mutableListOf<String>()
        lines += "# " + context.getString(report.kind.titleRes)
        report.period?.let { lines += "Period: $it" }
        lines += ""
        report.metrics.forEach { lines += context.getString(it.label) + ": " + display(context, it.value) }
        report.sections.forEach { section ->
            lines += ""
            lines += "# " + context.getString(section.title)
            section.rows.forEach { row ->
                lines += display(context, row.title) + "  " + row.metadata.joinToString("  ") { display(context, it) }
                row.fields.forEach { lines += "  " + context.getString(it.label) + ": " + display(context, it.value) }
                row.details.forEach { detail ->
                    lines += "    " + display(context, detail.title)
                    detail.fields.forEach { lines += "      " + context.getString(it.label) + ": " + display(context, it.value) }
                }
            }
        }
        return lines
    }

    private fun wrap(text: String, paint: Paint, maxWidth: Float): List<String> {
        if (text.length <= 2) return listOf(text)
        val words = text.split(' ')
        val out = mutableListOf<String>()
        var current = StringBuilder()
        words.forEach { word ->
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) > maxWidth && current.isNotEmpty()) {
                out += current.toString()
                current = StringBuilder(word)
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
