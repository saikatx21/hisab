package com.example.pos.ledger

import com.example.pos.data.LocalCreditNoteEntity
import com.example.pos.data.LocalSaleDocumentEntity
import org.json.JSONObject

/** Sales-register projection; credit notes reduce sales totals, unlike GST history rows. */
internal object LocalSalesRegisterPolicy {
    fun payload(
        scope: String,
        fromDate: String,
        throughDate: String,
        sales: List<LocalSaleDocumentEntity>,
        creditNotes: List<LocalCreditNoteEntity>,
    ): Map<String, Any?> {
        require(scope.isNotBlank() && fromDate <= throughDate)
        val documents = mutableListOf<Map<String, Any?>>()
        sales.asSequence()
            .filter { it.scope == scope && it.businessDate in fromDate..throughDate }
            .forEach { sale ->
                documents += document(
                    "sale", sale.businessDate, sale.clientRef, sale.documentNumber, sale.calculationJson, sale.totalPaise, 1,
                )
            }
        creditNotes.asSequence()
            .filter { it.scope == scope && it.businessDate in fromDate..throughDate }
            .forEach { note ->
                documents += document(
                    "credit_note", note.businessDate, note.clientRef, note.documentNumber, note.calculationJson, note.totalPaise, -1,
                )
            }
        val ordered = documents.sortedWith(compareBy<Map<String, Any?>> { it.getValue("document_date") as String }
            .thenBy { it.getValue("document_type") as String }
            .thenBy { it.getValue("document_ref") as String })
        val total = ordered.fold(0L) { sum, row -> Math.addExact(sum, row.getValue("total_paise") as Long) }
        val taxable = ordered.fold(0L) { sum, row -> Math.addExact(sum, row.getValue("taxable_paise") as Long) }
        return mapOf(
            "from" to fromDate,
            "to" to throughDate,
            "documents" to ordered,
            "count" to ordered.size,
            "totals" to mapOf("total_paise" to total, "taxable_paise" to taxable),
        )
    }

    private fun document(
        type: String,
        date: String,
        reference: String,
        number: String,
        calculationJson: String,
        totalPaise: Long,
        sign: Long,
    ): Map<String, Any?> {
        require(totalPaise >= 0)
        val lines = JSONObject(calculationJson).getJSONArray("lines")
        var taxable = 0L
        for (index in 0 until lines.length()) {
            val amount = lines.getJSONObject(index).getLong("taxable_paise")
            require(amount >= 0)
            taxable = Math.addExact(taxable, amount)
        }
        return mapOf(
            "document_type" to type,
            "document_date" to date,
            "document_ref" to reference,
            "document_no" to number,
            "total_paise" to if (sign < 0) Math.negateExact(totalPaise) else totalPaise,
            "taxable_paise" to if (sign < 0) Math.negateExact(taxable) else taxable,
        )
    }
}
