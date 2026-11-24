package com.example.pos.data

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** Renders the full company snapshot as a paginated, readable PDF. */
object CompanyBackupPdf {
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val LEFT = 36f
    private const val RIGHT = 559f
    private const val BOTTOM = 806f

    fun render(snapshot: String): ByteArray {
        val backup = JSONObject(snapshot)
        val datasets = backup.getJSONObject("datasets")
        val document = PdfDocument()
        val output = ByteArrayOutputStream()
        var page: PdfDocument.Page? = null
        var canvas: android.graphics.Canvas? = null
        var pageNumber = 0
        var y = 0f

        fun startPage() {
            page?.let(document::finishPage)
            pageNumber += 1
            page = document.startPage(
                PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create(),
            )
            canvas = page!!.canvas
            y = 36f
            val header = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.BLACK
                textSize = 12f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            canvas!!.drawText("Hisab company backup · page $pageNumber", LEFT, y, header)
            y += 24f
        }

        fun writeLine(value: String, size: Float = 8f, bold: Boolean = false, indent: Float = LEFT) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.BLACK
                textSize = size
                typeface = Typeface.create(
                    Typeface.DEFAULT,
                    if (bold) Typeface.BOLD else Typeface.NORMAL,
                )
            }
            var remaining = value.replace('\n', ' ').replace('\r', ' ').ifEmpty { " " }
            do {
                if (page == null || y > BOTTOM) startPage()
                val available = RIGHT - indent
                val count = paint.breakText(remaining, true, available, null).coerceAtLeast(1)
                canvas!!.drawText(remaining.substring(0, count), indent, y, paint)
                remaining = remaining.substring(count)
                y += size * 1.45f
                if (remaining.isNotEmpty() && y > BOTTOM) startPage()
            } while (remaining.isNotEmpty())
        }

        try {
            writeLine("Company: ${backup.optString("company_id")}", 10f, true)
            writeLine("Exported (UTC): ${backup.optString("exported_at")}")
            writeLine("Schema version: ${backup.optInt("schema_version")}")
            y += 10f

            val names = datasets.keys().asSequence().toList().sorted()
            for (name in names) {
                writeLine(name, 11f, true)
                val rows = datasets.optJSONArray(name) ?: JSONArray()
                writeLine("Records: ${rows.length()}", 8f)
                for (index in 0 until rows.length()) {
                    val row = rows.optJSONObject(index) ?: JSONObject().put("value", rows.opt(index))
                    writeLine("Record ${index + 1}", 8f, true, LEFT + 6f)
                    val fields = row.keys().asSequence().toList().sorted()
                    for (field in fields) {
                        val value = row.opt(field)
                        val printable = if (value == JSONObject.NULL) "" else value.toString()
                        writeLine("$field: $printable", 7f, false, LEFT + 14f)
                    }
                    y += 3f
                }
                y += 8f
            }
            page?.let(document::finishPage)
            page = null
            document.writeTo(output)
            return output.toByteArray()
        } finally {
            document.close()
            output.close()
        }
    }
}
