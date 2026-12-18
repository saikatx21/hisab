package com.example.pos.ledger

import java.util.Locale

data class LocalSaleBillLine(
    val name: String,
    val taxCode: String,
    val quantity: String,
    val unit: String,
    val pricePaise: Long,
    val discountPaise: Long,
    val taxablePaise: Long,
    val gstRateBps: Int,
    val cgstPaise: Long,
    val sgstPaise: Long,
    val igstPaise: Long,
    val displayCount: String? = null,
    val countLabel: String? = null,
    val freeQuantity: Int = 0,
)

data class LocalSaleBillDocument(
    val invoiceNumber: String,
    val soldAt: String,
    val partyName: String? = null,
    val customerGstin: String? = null,
    val placeOfSupply: String? = null,
    val customerPoNumber: String? = null,
    val paymentTerms: String? = null,
    val additionalDetails: String? = null,
    val transportationDetails: String? = null,
    val ewayBillNumber: String? = null,
    val totalPaise: Long,
    val taxablePaise: Long,
    val cgstPaise: Long,
    val sgstPaise: Long,
    val igstPaise: Long,
    val roundOffPaise: Long,
    val paymentMode: String,
    val lines: List<LocalSaleBillLine>,
    val registration: String,
    val invoiceDiscountPaise: Long = 0L,
)

data class LocalSaleBillSettings(
    val legalName: String,
    val address: String?,
    val phone: String?,
    val gstin: String?,
    val registration: String,
    val format: String = "58mm",
    val printTimeOnInvoices: Boolean = true,
    val printPartyName: Boolean = true,
    val printPlaceOfSupply: Boolean = true,
    val countLabel: String = "Pcs/Pack",
    val footer: String = "",
    val footerEnabled: Boolean = true,
)

/** Offline invoice renderer ported from Worker bill rules; it never recalculates posted tax. */
object LocalSaleBillRenderer {
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
    private val formats = setOf("58mm", "80mm", "a4")
    private val ones = listOf(
        "", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten",
        "Eleven", "Twelve", "Thirteen", "Fourteen", "Fifteen", "Sixteen", "Seventeen", "Eighteen", "Nineteen",
    )
    private val tens = listOf("", "", "Twenty", "Thirty", "Forty", "Fifty", "Sixty", "Seventy", "Eighty", "Ninety")

    fun render(document: LocalSaleBillDocument, settings: LocalSaleBillSettings): String {
        validate(document, settings)
        val wide = settings.format == "a4"
        val showTax = document.registration == "regular"
        val title = when (document.registration) {
            "composition" -> "BILL OF SUPPLY"
            "unregistered" -> "RECEIPT"
            else -> "TAX INVOICE"
        }
        val date = if (settings.printTimeOnInvoices) document.soldAt else document.soldAt.take(10)
        val details = buildString {
            if (settings.printPartyName) document.partyName?.takeIf(String::isNotBlank)?.let {
                append(detailRow("Bill to", it))
            }
            if (document.invoiceDiscountPaise > 0L) {
                append(detailRow("Invoice discount applied", money(document.invoiceDiscountPaise)))
            }
            document.customerPoNumber?.let { append(detailRow("Customer PO", it)) }
            document.paymentTerms?.let { append(detailRow("Payment due", it)) }
            document.additionalDetails?.let { append(detailRow("Details", it)) }
            document.transportationDetails?.let { append(detailRow("Transportation", it)) }
            document.ewayBillNumber?.let { append(detailRow("E-way bill no.", it)) }
            document.customerGstin?.let { append(detailRow("Customer GSTIN", it)) }
            if (settings.printPlaceOfSupply) document.placeOfSupply?.let { append(detailRow("Place of supply", it)) }
        }
        val itemRows = document.lines.joinToString("") { line -> renderLine(line, wide, settings, showTax) }
        val itemTable = if (wide) {
            """<table><thead><tr><th>Item</th><th class="c">HSN/SAC</th><th class="c">Qty</th>
                <th class="r">Rate</th><th class="r">Taxable</th>${if (showTax) "<th class=\"c\">GST</th><th class=\"r\">Tax</th>" else ""}<th class="r">Amount</th>
                </tr></thead><tbody>$itemRows</tbody></table>"""
        } else "<table>$itemRows</table>"

        val totals = buildString {
            append("<div class=\"hr\"></div><table>")
            if (showTax) {
                append(totalRow("Taxable", document.taxablePaise))
                if (document.cgstPaise != 0L) append(totalRow("CGST", document.cgstPaise))
                if (document.sgstPaise != 0L) append(totalRow("SGST", document.sgstPaise))
                if (document.igstPaise != 0L) append(totalRow("IGST", document.igstPaise))
            }
            if (document.roundOffPaise != 0L) append(totalRow("Round off", document.roundOffPaise))
            append(totalRow("TOTAL", document.totalPaise, bold = true))
            append("<tr><td colspan=\"2\" class=\"sm\">${escape(document.paymentMode)}</td></tr></table>")
        }
        val breakup = if (showTax) renderRateBreakup(document) else ""
        val words = if (wide) "<div class=\"sm\" style=\"margin-top:6px\"><b>Amount in words:</b> ${escape(amountInWords(document.totalPaise))}</div>" else ""
        val footer = buildString {
            append("<div class=\"hr\"></div>")
            if (document.registration == "composition") {
                append("<div class=\"sm c b\">Composition taxable person, not eligible to collect tax on supplies.</div>")
            }
            val footerText = settings.footer.takeIf { settings.footerEnabled && it.isNotBlank() }
            if (footerText != null) {
                append("<div class=\"sm c\" style=\"white-space:pre-wrap\">${escape(footerText.trim())}</div>")
            } else if (settings.footerEnabled && !wide) {
                append("<div class=\"c sm\">Thank you</div>")
            }
            if (wide) append("<div class=\"sign\">Authorised Signatory</div>")
        }
        val page = when (settings.format) {
            "80mm" -> Triple("80mm auto", "76mm", "10pt")
            "a4" -> Triple("A4", "190mm", "10pt")
            else -> Triple("58mm auto", "54mm", "9pt")
        }
        val css = """
            @page { size: ${page.first}; margin: ${if (wide) "10mm" else "2mm"}; }
            * { box-sizing:border-box; }
            body { width:${page.second}; margin:0 auto; font:${page.third}/1.35 ${if (wide) "sans-serif" else "monospace"}; color:#000; background:#fff; }
            table { width:100%; border-collapse:collapse; }
            th,td { padding:${if (wide) "4px 6px" else "1px 0"}; vertical-align:top; }
            .r { text-align:right; } .c { text-align:center; } .b { font-weight:bold; } .sm { font-size:.85em; }
            .head { text-align:center; } .hr { border-top:1px dashed #000; margin:3px 0; }
            .hr2 { border-top:1px solid #000; margin:3px 0; } .tot td { padding-top:2px; }
            ${if (wide) "th { border-bottom:1px solid #000; text-align:left; } .sign { margin-top:28px; text-align:right; }" else ""}
            @media screen { body { padding:8px; box-shadow:0 0 0 1px #ccc; margin-top:8px; } }
        """.trimIndent()
        val header = """
            <div class="head">
              <div class="b" style="font-size:1.25em">${escape(displayName(settings.legalName.ifBlank { "POS" }))}</div>
              ${settings.address?.takeIf(String::isNotBlank)?.let { "<div class=\"sm\">${escape(it)}</div>" }.orEmpty()}
              ${settings.phone?.takeIf(String::isNotBlank)?.let { "<div class=\"sm\">Ph: ${escape(it)}</div>" }.orEmpty()}
              ${settings.gstin?.takeIf(String::isNotBlank)?.let { "<div class=\"sm\">GSTIN: ${escape(it)}</div>" }.orEmpty()}
              <div class="hr2"></div><div class="b">$title</div>
            </div>
            <table class="sm"><tr><td>No: ${escape(document.invoiceNumber)}</td><td class="r">${escape(date)}</td></tr>$details</table>
            <div class="hr"></div>
        """.trimIndent()
        return "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>$title ${escape(document.invoiceNumber)}</title><style>$css</style></head><body>$header$itemTable$totals$breakup$words$footer</body></html>"
    }

    private fun validate(document: LocalSaleBillDocument, settings: LocalSaleBillSettings) {
        require(document.invoiceNumber.isNotBlank() && document.soldAt.isNotBlank()) { "Invoice number and date are required" }
        require(document.registration in setOf("regular", "composition", "unregistered")) { "Invoice registration is unsupported" }
        require(settings.registration == document.registration) { "Invoice registration settings do not match the sale snapshot" }
        require(settings.format in formats) { "Invoice format is unsupported" }
        require(document.lines.isNotEmpty()) { "Invoice needs at least one line" }
        require(
            listOf(document.totalPaise, document.taxablePaise, document.cgstPaise, document.sgstPaise, document.igstPaise, document.invoiceDiscountPaise)
                .all { it in 0..MAX_SAFE_INTEGER } && document.roundOffPaise in -MAX_SAFE_INTEGER..MAX_SAFE_INTEGER,
        ) { "Invoice totals exceed the supported exact integer range" }
        if (document.registration == "regular") {
            require(!settings.gstin.isNullOrBlank() && !settings.address.isNullOrBlank()) {
                "Seller GSTIN and address are required for an offline tax invoice"
            }
        }
        document.lines.forEach { line ->
            require(line.name.isNotBlank() && line.quantity.isNotBlank() && line.unit.isNotBlank()) { "Invoice line identity is incomplete" }
            require(
                listOf(line.pricePaise, line.discountPaise, line.taxablePaise, line.cgstPaise, line.sgstPaise, line.igstPaise)
                    .all { it in 0..MAX_SAFE_INTEGER },
            ) { "Invoice line amounts exceed the supported exact integer range" }
            require(line.gstRateBps >= 0) {
                "Invoice tax values are invalid"
            }
            val lineAmount = listOf(line.taxablePaise, line.cgstPaise, line.sgstPaise, line.igstPaise)
                .fold(0L) { total, value -> Math.addExact(total, value) }
            require(lineAmount <= MAX_SAFE_INTEGER) { "Invoice line total exceeds the supported exact integer range" }
        }
        val lineTaxable = document.lines.sumExact { it.taxablePaise }
        val lineCgst = document.lines.sumExact { it.cgstPaise }
        val lineSgst = document.lines.sumExact { it.sgstPaise }
        val lineIgst = document.lines.sumExact { it.igstPaise }
        require(lineTaxable == document.taxablePaise && lineCgst == document.cgstPaise &&
            lineSgst == document.sgstPaise && lineIgst == document.igstPaise) {
            "Invoice totals do not match the posted line snapshots"
        }
        require(document.registration == "regular" || (lineCgst == 0L && lineSgst == 0L && lineIgst == 0L)) {
            "A bill of supply or receipt cannot display collected GST"
        }
        val calculatedTotal = listOf(document.taxablePaise, document.cgstPaise, document.sgstPaise, document.igstPaise)
            .fold(document.roundOffPaise) { total, value -> Math.addExact(total, value) }
        require(calculatedTotal == document.totalPaise) { "Invoice total does not reconcile to tax and round off" }
    }

    private fun renderLine(line: LocalSaleBillLine, wide: Boolean, settings: LocalSaleBillSettings, showTax: Boolean): String {
        val amount = listOf(line.taxablePaise, line.cgstPaise, line.sgstPaise, line.igstPaise)
            .fold(0L) { total, value -> Math.addExact(total, value) }
        val count = line.displayCount?.let { "<div class=\"sm\">${escape(it)} ${escape(line.countLabel ?: settings.countLabel)}</div>" }.orEmpty()
        val quantity = if (line.freeQuantity > 0) "${line.quantity} + ${line.freeQuantity} free" else line.quantity
        val discount = if (line.discountPaise > 0L) "<div class=\"sm\">Discount: ${money(line.discountPaise)}</div>" else ""
        return if (wide) {
            """<tr><td>${escape(displayName(line.name))}</td><td class="c">${escape(line.taxCode)}</td>
                <td class="c">${escape(quantity)} ${escape(line.unit)}$count</td><td class="r">${money(line.pricePaise)}$discount</td>
                <td class="r">${money(line.taxablePaise)}</td>${if (showTax) "<td class=\"c\">${ratePercent(line.gstRateBps)}%</td><td class=\"r\">${money(Math.addExact(Math.addExact(line.cgstPaise, line.sgstPaise), line.igstPaise))}</td>" else ""}
                <td class="r b">${money(amount)}</td></tr>"""
        } else {
            """<tr><td colspan="3">${escape(displayName(line.name))}$count$discount</td></tr>
                <tr><td class="sm">${escape(quantity)} ${escape(line.unit)} x ${money(line.pricePaise)}</td><td></td><td class="r b">${money(amount)}</td></tr>"""
        }
    }

    private fun renderRateBreakup(document: LocalSaleBillDocument): String {
        val groups = document.lines.groupBy { it.gstRateBps }.toSortedMap()
        if (groups.isEmpty()) return ""
        val igst = document.igstPaise > 0L
        val rows = groups.map { (rate, lines) ->
            val taxable = lines.sumExact { it.taxablePaise }
            val cgst = lines.sumExact { it.cgstPaise }
            val sgst = lines.sumExact { it.sgstPaise }
            val igstValue = lines.sumExact { it.igstPaise }
            "<tr><td>${ratePercent(rate)}%</td><td class=\"r\">${money(taxable)}</td><td class=\"r\">${money(if (igst) igstValue else cgst)}</td>${if (igst) "" else "<td class=\"r\">${money(sgst)}</td>"}</tr>"
        }.joinToString("")
        return "<div class=\"hr\"></div><table class=\"sm\"><tr class=\"b\"><td>Rate</td><td class=\"r\">Taxable</td><td class=\"r\">${if (igst) "IGST" else "CGST"}</td>${if (igst) "" else "<td class=\"r\">SGST</td>"}</tr>$rows</table>"
    }

    private fun detailRow(label: String, value: String) = "<tr><td colspan=\"2\">${escape(label)}: ${escape(value)}</td></tr>"
    private fun totalRow(label: String, value: Long, bold: Boolean = false) =
        "<tr class=\"tot\"><td${if (bold) " class=\"b\"" else ""}>${escape(label)}</td><td class=\"r${if (bold) " b" else ""}\">${money(value)}</td></tr>"

    private fun money(paise: Long): String {
        require(paise != Long.MIN_VALUE) { "Invoice amount exceeds the supported display range" }
        val value = kotlin.math.abs(paise)
        return (if (paise < 0L) "-" else "") + "${value / 100}.${(value % 100).toString().padStart(2, '0')}"
    }

    private fun ratePercent(bps: Int): String {
        val whole = bps / 100
        val fraction = (bps % 100).toString().padStart(2, '0').trimEnd('0')
        return if (fraction.isEmpty()) whole.toString() else "$whole.$fraction"
    }

    private fun amountInWords(paise: Long): String {
        require(paise >= 0L)
        val rupees = paise / 100
        val remainder = (paise % 100).toInt()
        val words = rupeesInWords(rupees)
        val paiseWords = if (remainder == 0) "" else " and ${twoDigits(remainder)} Paise"
        return "Rupees $words$paiseWords Only"
    }

    private fun rupeesInWords(value: Long): String {
        if (value == 0L) return "Zero"
        val groups = listOf(10_000_000L to "Crore", 100_000L to "Lakh", 1_000L to "Thousand")
        var remainder = value
        val parts = mutableListOf<String>()
        groups.forEach { (divisor, label) ->
            val amount = remainder / divisor
            if (amount > 0L) {
                parts += "${if (amount > 999L) rupeesInWords(amount) else threeDigits(amount.toInt())} $label"
                remainder %= divisor
            }
        }
        if (remainder > 0L) parts += threeDigits(remainder.toInt())
        return parts.joinToString(" ")
    }

    private fun threeDigits(value: Int): String {
        val hundreds = value / 100
        val rest = value % 100
        return listOfNotNull(
            if (hundreds > 0) "${ones[hundreds]} Hundred" else null,
            if (rest > 0) twoDigits(rest) else null,
        ).joinToString(" ")
    }

    private fun twoDigits(value: Int): String = when {
        value < 20 -> ones[value]
        else -> listOf(tens[value / 10], ones[value % 10]).filter(String::isNotEmpty).joinToString(" ")
    }

    private fun displayName(value: String): String = value.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        .joinToString(" ") { word ->
            val lower = word.lowercase(Locale.ROOT)
            if (word == lower) lower.replaceFirstChar { it.titlecase(Locale.ROOT) } else word
        }

    private fun escape(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    private inline fun <T> Iterable<T>.sumExact(value: (T) -> Long): Long =
        fold(0L) { total, item -> Math.addExact(total, value(item)) }
}
