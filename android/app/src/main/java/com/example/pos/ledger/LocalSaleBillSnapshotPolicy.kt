package com.example.pos.ledger

import com.example.pos.data.LocalSaleDocumentEntity
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class LocalSaleBillSnapshot(
    val document: LocalSaleBillDocument,
    val settings: LocalSaleBillSettings,
)

/** Reconstructs a printable bill only from the immutable local sale snapshots. */
object LocalSaleBillSnapshotPolicy {
    private const val MAX_SNAPSHOT_CHARS = 1_048_576
    private val paymentModes = setOf("cash", "bank", "card", "upi", "credit", "cheque")
    private val istDate = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
        .withZone(ZoneId.of("Asia/Kolkata"))

    fun decode(sale: LocalSaleDocumentEntity, shopSettingsJson: String, format: String): LocalSaleBillSnapshot {
        require(format in setOf("58mm", "80mm", "a4")) { "Invoice format is unsupported" }
        require(sale.sourceJson.length in 2..MAX_SNAPSHOT_CHARS &&
            sale.calculationJson.length in 2..MAX_SNAPSHOT_CHARS && shopSettingsJson.length in 2..65_536) {
            "Local invoice snapshot is empty or exceeds the supported size"
        }
        val source = JSONObject(sale.sourceJson)
        val calculation = JSONObject(sale.calculationJson)
        val sourceLines = source.getJSONArray("items")
        val resultLines = calculation.getJSONArray("lines")
        require(sourceLines.length() in 1..200 && sourceLines.length() == resultLines.length()) {
            "Local sale line snapshots do not match"
        }
        val lines = List(sourceLines.length()) { index ->
            val input = sourceLines.getJSONObject(index)
            val result = resultLines.getJSONObject(index)
            val productId = input.getString("id")
            require(result.getString("product_id") == productId) { "Local sale line order does not match" }
            val paidQuantity = integer(input, "qty")
            require(paidQuantity in 1L..100_000L && integer(input, "price") >= 0L &&
                integer(input, "discount_paise") >= 0L) { "Local invoice line values are invalid" }
            val freeQuantity = if (input.has("free_qty")) integer(input, "free_qty").toIntExact("free_qty") else 0
            require(freeQuantity in 0..100_000 && paidQuantity + freeQuantity <= 100_000L) {
                "Local invoice free quantity is invalid"
            }
            LocalSaleBillLine(
                name = input.getString("name"),
                taxCode = input.getString("tax_code"),
                quantity = integer(input, "qty").toString(),
                unit = input.getString("unit"),
                pricePaise = integer(input, "price"),
                discountPaise = integer(input, "discount_paise"),
                taxablePaise = integer(result, "taxable_paise"),
                gstRateBps = integer(input, "gst_rate_bps").toIntExact("gst_rate_bps"),
                cgstPaise = integer(result, "cgst_paise"),
                sgstPaise = integer(result, "sgst_paise"),
                igstPaise = integer(result, "igst_paise"),
                displayCount = input.optionalString("display_count"),
                countLabel = input.optionalString("count_label"),
                freeQuantity = freeQuantity,
            )
        }
        val details = source.optJSONObject("document_details") ?: JSONObject()
        val payments = source.getJSONArray("payments")
        require(payments.length() in 1..6) { "Local invoice payment snapshot is invalid" }
        val rawPaymentMode = source.getString("payment_mode")
        val paymentRows = List(payments.length()) { payments.getJSONObject(it) }
        val modes = paymentRows.map { it.getString("payment_mode") }
        require(modes.all(paymentModes::contains) && modes.distinct().size == modes.size) {
            "Local invoice payment methods are invalid or duplicated"
        }
        val paymentTotal = paymentRows.fold(0L) { total, payment ->
            val amount = integer(payment, "amount_paise")
            require(amount > 0L) { "Local invoice payment amount must be positive" }
            Math.addExact(total, amount)
        }
        require(paymentTotal == sale.totalPaise && sale.paymentMode == rawPaymentMode) {
            "Local invoice payments do not match the saved sale"
        }
        if (rawPaymentMode == "split") require(modes.size >= 2) { "Split invoice needs multiple payment methods" }
        else require(modes.size == 1 && modes.single() == rawPaymentMode) { "Invoice payment method does not match" }
        val paymentMode = if (rawPaymentMode == "split") "Split (${modes.joinToString(" + ")})" else rawPaymentMode
        val registration = calculation.getString("registration")
        val originalSettings = details.optJSONObject("_offline_bill_settings")
        val sourceRegistration = if (source.has("registration")) source.opt("registration")
            else originalSettings?.opt("gst_registration")
        require(sourceRegistration == registration && (originalSettings == null ||
            originalSettings.opt("gst_registration") == registration)) {
            "Local invoice registration does not match its source"
        }
        val document = LocalSaleBillDocument(
            invoiceNumber = sale.documentNumber,
            soldAt = istDate.format(Instant.ofEpochMilli(sale.createdAtMillis)),
            partyName = source.optionalString("party_name"),
            placeOfSupply = calculation.optionalString("place_of_supply"),
            customerPoNumber = details.optionalString("customer_po_number"),
            paymentTerms = details.optionalString("payment_terms"),
            additionalDetails = details.optionalString("additional_details"),
            transportationDetails = details.optionalString("transportation_details"),
            ewayBillNumber = details.optionalString("eway_bill_number"),
            invoiceDiscountPaise = integer(source, "invoice_discount_paise"),
            totalPaise = integer(calculation, "total_paise"),
            taxablePaise = lines.sumExact { it.taxablePaise },
            cgstPaise = integer(calculation, "cgst_paise"),
            sgstPaise = integer(calculation, "sgst_paise"),
            igstPaise = integer(calculation, "igst_paise"),
            roundOffPaise = integer(calculation, "round_off_paise"),
            paymentMode = paymentMode,
            lines = lines,
            registration = registration,
        )
        require(document.totalPaise == sale.totalPaise) { "Local sale total does not match its stored invoice" }
        val billSettings = originalSettings
            ?: JSONObject(shopSettingsJson).getJSONObject("offline_bill_settings")
        val settings = LocalSaleBillSettings(
            legalName = billSettings.getString("legal_name"),
            address = billSettings.optionalString("address"),
            phone = billSettings.optionalString("phone"),
            gstin = billSettings.optionalString("gstin"),
            registration = billSettings.getString("gst_registration"),
            format = format,
            printTimeOnInvoices = billSettings.getBoolean("print_time_on_invoices"),
            printPartyName = billSettings.getBoolean("print_party_name_on_invoices"),
            printPlaceOfSupply = billSettings.getBoolean("print_place_of_supply_enabled"),
            countLabel = billSettings.getString("count_label"),
            footer = billSettings.getString("bill_footer"),
            footerEnabled = billSettings.getBoolean("bill_footer_enabled"),
        )
        return LocalSaleBillSnapshot(document, settings)
    }

    private fun integer(json: JSONObject, key: String): Long {
        val raw = json.get(key).toString()
        return raw.toLongOrNull() ?: throw IllegalArgumentException("Local sale $key must be an integer")
    }

    private fun Long.toIntExact(field: String): Int = try {
        Math.toIntExact(this)
    } catch (_: ArithmeticException) {
        throw IllegalArgumentException("Local sale $field is outside the supported range")
    }

    private fun JSONObject.optionalString(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf(String::isNotBlank)

    private inline fun <T> Iterable<T>.sumExact(value: (T) -> Long): Long =
        fold(0L) { total, item -> Math.addExact(total, value(item)) }
}
