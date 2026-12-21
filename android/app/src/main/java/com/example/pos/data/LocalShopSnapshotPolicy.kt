package com.example.pos.data

import java.util.Locale

data class OfflineBillSettings(
    val legalName: String,
    val address: String,
    val phone: String,
    val gstin: String,
    val registration: String,
    val format: String,
    val printTimeOnInvoices: Boolean,
    val printPartyName: Boolean,
    val printPlaceOfSupply: Boolean,
    val countLabel: String,
    val footer: String,
    val footerEnabled: Boolean,
)

/** Company and size checks before the safe /shop response is cached in Room. */
object LocalShopSnapshotPolicy {
    const val MAX_SETTINGS_JSON_CHARS = 65_536

    fun validate(scope: String, snapshot: LocalShopSnapshotEntity): LocalShopSnapshotEntity {
        require(scope.isNotBlank()) { "Company scope is required" }
        require(snapshot.scope == scope && snapshot.companyId == scope) {
            "Shop settings must belong to the requested company"
        }
        require(snapshot.settingsJson.length in 2..MAX_SETTINGS_JSON_CHARS) {
            "Shop settings payload is empty or too large"
        }
        require(snapshot.capturedAtMillis > 0) { "Shop settings capture time is invalid" }
        return snapshot
    }

    /** Add the Worker's authoritative invoice settings without a database schema change. */
    fun withOfflineInvoiceConfiguration(
        scope: String,
        snapshot: LocalShopSnapshotEntity,
        series: String,
        financialYearStart: String,
        creditNoteSeries: String? = null,
        billSettings: OfflineBillSettings? = null,
    ): LocalShopSnapshotEntity {
        validate(scope, snapshot)
        require(series.matches(Regex("[A-Za-z0-9/-]{1,5}"))) { "Invoice series is invalid" }
        creditNoteSeries?.let {
            require(it.matches(Regex("[A-Za-z0-9/-]{1,5}")) && it.length + 11 <= 16) {
                "Credit-note series is invalid"
            }
        }
        require(financialYearStart.matches(Regex("(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])"))) {
            "Financial year start must use MM-DD"
        }
        val settingsJson = snapshot.settingsJson.trim()
        require(settingsJson.startsWith('{') && settingsJson.endsWith('}')) {
            "Shop settings must be a JSON object"
        }
        val body = settingsJson.substring(1, settingsJson.lastIndex).trimEnd()
        val separator = if (body.isEmpty()) "" else ","
        val enrichedSettings = buildString(settingsJson.length + 700) {
            append('{')
            append(body)
            append(separator)
            append("\"offline_invoice_series\":\"")
            append(series)
            append("\",\"financial_year_start\":\"")
            append(financialYearStart)
            append('"')
            if (creditNoteSeries != null) {
                append(",\"credit_note_series\":\"")
                append(creditNoteSeries)
                append('"')
            }
            if (billSettings != null) {
                append(",\"offline_bill_settings\":")
                append(billSettings.toJson())
            }
            append('}')
        }
        return validate(scope, snapshot.copy(settingsJson = enrichedSettings))
    }

    private fun OfflineBillSettings.toJson(): String {
        require(legalName.length <= 200 && address.length <= 500 && phone.length <= 40) {
            "Seller invoice identity exceeds supported limits"
        }
        val canonicalGstin = gstin.trim().uppercase(Locale.ROOT)
        require(canonicalGstin.isEmpty() || canonicalGstin.matches(Regex("[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]"))) {
            "Seller GSTIN is invalid"
        }
        require(registration in setOf("regular", "composition", "unregistered")) {
            "Seller GST registration is invalid"
        }
        require(format in setOf("58mm", "80mm", "a4")) { "Invoice format is invalid" }
        require(countLabel.length <= 40 && footer.length <= 2_000) { "Invoice print text exceeds supported limits" }
        return buildString {
            append('{')
            append("\"legal_name\":").append(jsonString(legalName))
            append(",\"address\":").append(jsonString(address))
            append(",\"phone\":").append(jsonString(phone))
            append(",\"gstin\":").append(jsonString(canonicalGstin))
            append(",\"gst_registration\":").append(jsonString(registration))
            append(",\"bill_format\":").append(jsonString(format))
            append(",\"print_time_on_invoices\":").append(printTimeOnInvoices)
            append(",\"print_party_name_on_invoices\":").append(printPartyName)
            append(",\"print_place_of_supply_enabled\":").append(printPlaceOfSupply)
            append(",\"count_label\":").append(jsonString(countLabel))
            append(",\"bill_footer\":").append(jsonString(footer))
            append(",\"bill_footer_enabled\":").append(footerEnabled)
            append('}')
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
