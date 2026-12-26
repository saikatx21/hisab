package com.example.pos.ledger

import com.example.pos.ui.CartLine

/** Encodes the immutable local sale inputs/results kept for receipt rendering and Worker replay. */
object LocalSaleSnapshotPolicy {
    fun sourceJson(
        lines: List<CartLine>,
        invoiceDiscountPaise: Int,
        defaultPriceMode: String,
        registration: String,
        sellerStateCode: String?,
        partyId: Int?,
        partyName: String?,
        placeOfSupply: String?,
        paymentMode: String,
        settlements: List<Pair<String, Long>>?,
        totalPaise: Long,
        roundOffEnabled: Boolean,
        documentDetailsJson: String,
        recipientGstin: String? = null,
        recipientKnown: Boolean = false,
    ): String {
        require(lines.isNotEmpty() && lines.size <= 200 && invoiceDiscountPaise >= 0 && totalPaise >= 0L)
        require(paymentMode.isNotBlank())
        require(defaultPriceMode in setOf("inclusive", "exclusive"))
        require(registration in setOf("regular", "composition", "unregistered"))
        require(partyId == null || partyId > 0)
        require(partyId != null || recipientGstin == null)
        require(recipientGstin == null || (recipientKnown && recipientGstin.matches(Regex("[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]"))))
        require(documentDetailsJson.trim().let { it.startsWith('{') && it.endsWith('}') }) {
            "Sale document details must be a JSON object"
        }
        val payments = settlements ?: listOf(paymentMode to totalPaise)
        require(payments.isNotEmpty() && payments.all { (mode, amount) ->
            mode.isNotBlank() && amount >= 0L && (settlements == null || amount > 0L)
        })
        require(payments.map { it.first }.distinct().size == payments.size)
        require(payments.fold(0L) { sum, (_, amount) -> Math.addExact(sum, amount) } == totalPaise) {
            "Sale payment allocations must equal the invoice total"
        }
        return buildString {
            append("{\"source\":\"android\",\"items\":[")
            lines.forEachIndexed { index, line ->
                require(
                    line.qty in 1..100_000 && line.freeQty in 0..100_000 &&
                        line.deliveredQty <= 100_000 && line.product.pricePaise >= 0 && line.lineDiscountPaise >= 0 &&
                        line.product.gstRateBps >= 0 &&
                        (line.product.priceMode == null || line.product.priceMode in setOf("inclusive", "exclusive")),
                )
                if (index > 0) append(',')
                append('{')
                append("\"id\":").append(jsonString(line.product.id))
                append(",\"name\":").append(jsonString(line.product.name))
                append(",\"kind\":").append(jsonString(line.product.kind))
                append(",\"tax_code\":").append(jsonString(line.product.taxCode))
                append(",\"unit\":").append(jsonString(line.product.unit))
                append(",\"gst_rate_bps\":").append(line.product.gstRateBps)
                append(",\"price_mode\":").append(jsonString(line.product.priceMode ?: defaultPriceMode))
                append(",\"qty\":").append(line.qty)
                append(",\"free_qty\":").append(line.freeQty)
                append(",\"price\":").append(line.product.pricePaise)
                append(",\"discount_paise\":").append(line.lineDiscountPaise)
                line.displayCount?.let { append(",\"display_count\":").append(jsonString(it)) }
                line.countLabel?.let { append(",\"count_label\":").append(jsonString(it)) }
                append('}')
            }
            append("],\"invoice_discount_paise\":").append(invoiceDiscountPaise)
            append(",\"registration\":").append(jsonString(registration))
            append(",\"seller_state_code\":").append(sellerStateCode?.let(::jsonString) ?: "null")
            append(",\"party_id\":").append(partyId?.toString() ?: "null")
            append(",\"party_name\":").append(partyName?.let(::jsonString) ?: "null")
            append(",\"recipient_known\":").append(recipientKnown)
            append(",\"recipient_gstin\":").append(recipientGstin?.let(::jsonString) ?: "null")
            append(",\"place_of_supply\":").append(placeOfSupply?.let(::jsonString) ?: "null")
            append(",\"payment_mode\":").append(jsonString(paymentMode))
            append(",\"payments\":[")
            payments.forEachIndexed { index, (mode, amount) ->
                if (index > 0) append(',')
                append("{\"payment_mode\":").append(jsonString(mode))
                append(",\"amount_paise\":").append(amount).append('}')
            }
            append("],\"round_off_enabled\":").append(roundOffEnabled)
            append(",\"document_details\":").append(documentDetailsJson.trim()).append('}')
        }
    }

    fun calculationJson(
        sourceLines: List<CartLine>,
        calculation: LocalSaleCalculation,
        registration: String,
        placeOfSupply: String?,
    ): String {
        require(sourceLines.size == calculation.lines.size)
        require(sourceLines.map { it.product.id } == calculation.lines.map { it.productId }) {
            "Sale calculation lines do not match the source order"
        }
        return buildString {
            append("{\"registration\":").append(jsonString(registration))
            append(",\"place_of_supply\":").append(placeOfSupply?.let(::jsonString) ?: "null")
            append(",\"total_paise\":").append(calculation.totalPaise)
            append(",\"goods_taxable_paise\":").append(calculation.goodsTaxablePaise)
            append(",\"service_taxable_paise\":").append(calculation.serviceTaxablePaise)
            append(",\"cgst_paise\":").append(calculation.cgstPaise)
            append(",\"sgst_paise\":").append(calculation.sgstPaise)
            append(",\"igst_paise\":").append(calculation.igstPaise)
            append(",\"round_off_paise\":").append(calculation.roundOffPaise)
            append(",\"lines\":[")
            calculation.lines.forEachIndexed { index, line ->
                if (index > 0) append(',')
                append("{\"product_id\":").append(jsonString(line.productId))
                append(",\"kind\":").append(jsonString(line.kind))
                append(",\"quantity_milli\":").append(line.quantityMilli)
                append(",\"taxable_paise\":").append(line.taxablePaise)
                append(",\"cgst_paise\":").append(line.cgstPaise)
                append(",\"sgst_paise\":").append(line.sgstPaise)
                append(",\"igst_paise\":").append(line.igstPaise).append('}')
            }
            append("]}")
        }
    }

    private fun jsonString(value: String): String = buildString(value.length + 2) {
        append('"')
        value.forEach { char ->
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (char.code < 0x20) append("\\u%04x".format(char.code)) else append(char)
            }
        }
        append('"')
    }
}
