package com.example.pos.search

/**
 * Pure item-match test for the combined Home search box. Mirrors the inline
 * filter StockFragment already runs over the cached catalogue, so global
 * search behaves exactly like opening Stock and searching there. Party
 * matching reuses PartyPolicy.matchesListFilter directly (no wrapper needed).
 */
object GlobalSearchPolicy {
    fun matchesItem(
        name: String,
        code: String?,
        barcode: String?,
        taxCode: String,
        id: String,
        query: String,
    ): Boolean {
        val term = query.trim()
        return term.isEmpty() ||
            listOf(name, code, barcode, taxCode, id).any { it?.contains(term, ignoreCase = true) == true }
    }
}
