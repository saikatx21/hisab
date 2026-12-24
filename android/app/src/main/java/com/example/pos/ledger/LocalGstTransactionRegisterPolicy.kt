package com.example.pos.ledger

import com.example.pos.data.LocalCreditNoteEntity
import com.example.pos.data.LocalSaleDocumentEntity
import org.json.JSONObject

/** Builds GST register rows exclusively from saved local calculation snapshots. */
internal object LocalGstTransactionRegisterPolicy {
    fun payload(
        scope: String,
        fromDate: String,
        throughDate: String,
        sales: List<LocalSaleDocumentEntity>,
        creditNotes: List<LocalCreditNoteEntity>,
    ): Map<String, Any?> {
        require(scope.isNotBlank() && fromDate <= throughDate)
        val rows = mutableListOf<Map<String, Any?>>()
        sales.asSequence()
            .filter { it.scope == scope && it.businessDate in fromDate..throughDate }
            .forEach { sale ->
                val calculation = JSONObject(sale.calculationJson)
                val lines = calculation.getJSONArray("lines")
                var taxable = 0L
                var cgst = 0L
                var sgst = 0L
                var igst = 0L
                for (index in 0 until lines.length()) {
                    val line = lines.getJSONObject(index)
                    taxable = Math.addExact(taxable, line.getLong("taxable_paise"))
                    cgst = Math.addExact(cgst, line.getLong("cgst_paise"))
                    sgst = Math.addExact(sgst, line.getLong("sgst_paise"))
                    igst = Math.addExact(igst, line.getLong("igst_paise"))
                }
                rows += row("sale", sale.businessDate, sale.documentNumber, taxable, cgst, sgst, igst, sale.totalPaise)
            }
        creditNotes.asSequence()
            .filter { it.scope == scope && it.businessDate in fromDate..throughDate }
            .forEach { note ->
                val lines = JSONObject(note.calculationJson).getJSONArray("lines")
                var taxable = 0L
                var cgst = 0L
                var sgst = 0L
                var igst = 0L
                for (index in 0 until lines.length()) {
                    val line = lines.getJSONObject(index)
                    taxable = Math.addExact(taxable, line.getLong("taxable_paise"))
                    cgst = Math.addExact(cgst, line.getLong("cgst_paise"))
                    sgst = Math.addExact(sgst, line.getLong("sgst_paise"))
                    igst = Math.addExact(igst, line.getLong("igst_paise"))
                }
                rows += row(
                    "credit_note", note.businessDate, note.documentNumber,
                    taxable, cgst, sgst, igst, note.totalPaise,
                    taxAdjusted = note.taxAdjusted,
                )
            }
        val ordered = rows.sortedWith(compareByDescending<Map<String, Any?>> { it.getValue("document_date") as String }
            .thenByDescending { it.getValue("document_no") as String })
        return mapOf(
            "from" to fromDate,
            "to" to throughDate,
            "transactions" to ordered,
            "has_more" to false,
            "limit" to ordered.size.coerceIn(1, 500),
            "offset" to 0,
        )
    }

    private fun row(
        type: String,
        date: String,
        number: String,
        taxable: Long,
        cgst: Long,
        sgst: Long,
        igst: Long,
        total: Long,
        taxAdjusted: Boolean = false,
    ) = mapOf(
        "document_type" to type,
        "document_date" to date,
        "document_no" to number,
        "taxable_paise" to taxable,
        "cgst_paise" to cgst,
        "sgst_paise" to sgst,
        "igst_paise" to igst,
        "total_paise" to total,
        "tax_adjusted" to if (taxAdjusted) 1 else 0,
    )
}
