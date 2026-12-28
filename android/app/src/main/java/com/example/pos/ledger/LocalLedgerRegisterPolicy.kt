package com.example.pos.ledger

import com.example.pos.data.LocalLedgerVoucherReportLineEntity

/** Day Book and cash register projections over company-scoped, posted local vouchers. */
internal object LocalLedgerRegisterPolicy {
    data class Source(
        val scope: String,
        val date: String,
        val amountPaise: Long,
        val itemId: String?,
        val itemName: String?,
        val categoryName: String?,
    )

    fun itemCategoryReport(
        scope: String,
        fromDate: String,
        throughDate: String,
        sources: List<Source>,
        byCategory: Boolean,
        income: Boolean = false,
    ): Map<String, Any?> {
        require(scope.isNotBlank() && fromDate <= throughDate)
        require(sources.all { it.scope == scope && it.amountPaise >= 0 && it.date.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) }) {
            "Local report sources are invalid or outside company scope"
        }
        val selected = sources.filter { it.date in fromDate..throughDate }
        val grouped = selected.groupBy { source ->
            if (byCategory) source.categoryName?.lowercase() ?: "\u0000"
            else source.itemId ?: "\u0000"
        }
        val rows = grouped.entries.sortedWith(compareBy<Map.Entry<String, List<Source>>> { it.key == "\u0000" }
            .thenBy { if (byCategory) it.value.first().categoryName.orEmpty().lowercase() else it.value.mapNotNull(Source::itemName).maxOrNull().orEmpty().lowercase() })
            .map { (key, entries) ->
                val label = when {
                    key == "\u0000" -> "Unassigned"
                    byCategory -> entries.first().categoryName.orEmpty()
                    else -> entries.mapNotNull(Source::itemName).maxOrNull() ?: key
                }
                mapOf(
                    "item_id" to if (byCategory) null else key.takeUnless { it == "\u0000" },
                    "item_name" to if (byCategory) null else label,
                    "category_name" to if (byCategory) label else null,
                    "total_paise" to entries.fold(0L) { total, row -> Math.addExact(total, row.amountPaise) },
                    "transaction_count" to entries.size.toLong(),
                )
            }
        require(rows.size <= 500) { "Local report exceeds the supported complete page" }
        val total = selected.fold(0L) { sum, row -> Math.addExact(sum, row.amountPaise) }
        val resultName = if (byCategory) "categories" else "items"
        val totalName = if (income) "total_income_paise" else "total_expense_paise"
        return mapOf("from" to fromDate, "to" to throughDate, resultName to rows, totalName to total,
            "limit" to 500, "offset" to 0, "has_more" to false)
    }

    fun dayBook(
        fromDate: String,
        throughDate: String,
        rows: List<LocalLedgerVoucherReportLineEntity>,
    ): Map<String, Any?> {
        require(fromDate <= throughDate)
        val vouchers = rows.groupBy(LocalLedgerVoucherReportLineEntity::voucherRef).values.map { lines ->
            val first = lines.first()
            require(lines.all {
                it.voucherDate in fromDate..throughDate && it.voucherRef == first.voucherRef &&
                    it.voucherType == first.voucherType && it.reference == first.reference &&
                    it.totalPaise == first.totalPaise
            })
            val debit = lines.fold(0L) { total, line ->
                require(line.debitPaise >= 0 && line.creditPaise >= 0)
                Math.addExact(total, line.debitPaise)
            }
            val credit = lines.fold(0L) { total, line -> Math.addExact(total, line.creditPaise) }
            require(debit == credit) { "Local posted voucher is unbalanced" }
            mapOf(
                "ref" to (VoucherReferenceDisplayPolicy.reference(first.reference)
                    ?: VoucherReferenceDisplayPolicy.reference(first.voucherRef)),
                "narration" to VoucherReferenceDisplayPolicy.narration(first.narration),
                "type" to first.voucherType,
                "date" to first.voucherDate,
                "debit_paise" to debit,
                "credit_paise" to credit,
                "lines" to lines.map { line ->
                    mapOf(
                        "account_code" to line.accountCode,
                        "account_name" to line.accountName,
                        "debit_paise" to line.debitPaise,
                        "credit_paise" to line.creditPaise,
                    )
                },
            )
        }.sortedWith(compareBy<Map<String, Any?>> { it.getValue("date") as String }
            .thenBy { it.getValue("ref") as String })
        val debit = vouchers.fold(0L) { total, row -> Math.addExact(total, row.getValue("debit_paise") as Long) }
        val credit = vouchers.fold(0L) { total, row -> Math.addExact(total, row.getValue("credit_paise") as Long) }
        require(debit == credit)
        return mapOf(
            "from" to fromDate,
            "to" to throughDate,
            "vouchers" to vouchers,
            "totals" to mapOf("debit_paise" to debit, "credit_paise" to credit),
        )
    }

    fun cashBook(
        fromDate: String,
        throughDate: String,
        rows: List<LocalLedgerVoucherReportLineEntity>,
    ): Map<String, Any?> {
        require(fromDate <= throughDate)
        val cashRows = rows.filter { it.accountCode == "1000" }
        require(cashRows.all { it.accountType == "asset" })
        val opening = cashRows.asSequence().filter { it.voucherDate < fromDate }
            .fold(0L) { total, line ->
                Math.addExact(total, Math.subtractExact(line.debitPaise, line.creditPaise))
            }
        var running = opening
        val entries = cashRows.asSequence()
            .filter { it.voucherDate in fromDate..throughDate }
            .groupBy(LocalLedgerVoucherReportLineEntity::voucherRef)
            .values
            .sortedWith(compareBy<List<LocalLedgerVoucherReportLineEntity>> { it.first().voucherDate }
                .thenBy { it.first().postedAtMillis }
                .thenBy { it.first().voucherRef })
            .map { lines ->
                val first = lines.first()
                val receipts = lines.fold(0L) { total, line -> Math.addExact(total, line.debitPaise) }
                val payments = lines.fold(0L) { total, line -> Math.addExact(total, line.creditPaise) }
                running = Math.addExact(running, Math.subtractExact(receipts, payments))
                mapOf(
                    "ref" to (VoucherReferenceDisplayPolicy.reference(first.reference)
                        ?: VoucherReferenceDisplayPolicy.reference(first.voucherRef)),
                    "narration" to first.narration,
                    "date" to first.voucherDate,
                    "receipt_paise" to receipts,
                    "payment_paise" to payments,
                    "running_balance_paise" to running,
                )
            }
        val receipts = entries.fold(0L) { total, row -> Math.addExact(total, row.getValue("receipt_paise") as Long) }
        val payments = entries.fold(0L) { total, row -> Math.addExact(total, row.getValue("payment_paise") as Long) }
        return mapOf(
            "from" to fromDate,
            "to" to throughDate,
            "opening_paise" to opening,
            "closing_paise" to running,
            "entries" to entries,
            "totals" to mapOf("receipts_paise" to receipts, "payments_paise" to payments),
        )
    }

    fun bankRegister(
        fromDate: String,
        throughDate: String,
        rows: List<LocalLedgerVoucherReportLineEntity>,
    ): Map<String, Any?> {
        require(fromDate <= throughDate)
        val bankLines = rows.filter { it.accountCode == "1010" && it.voucherDate in fromDate..throughDate }
        val accounts = bankLines.groupBy(LocalLedgerVoucherReportLineEntity::accountCode).map { (code, lines) ->
            require(lines.all { it.accountType == "asset" && it.accountName == lines.first().accountName })
            val net = lines.fold(0L) { total, line ->
                Math.addExact(total, Math.subtractExact(line.debitPaise, line.creditPaise))
            }
            mapOf(
                "account_code" to code,
                "account_name" to lines.first().accountName,
                "net_movement_paise" to net,
                "transaction_count" to lines.map(LocalLedgerVoucherReportLineEntity::voucherRef).distinct().size.toLong(),
            )
        }
        val total = accounts.fold(0L) { sum, row -> Math.addExact(sum, row.getValue("net_movement_paise") as Long) }
        return mapOf(
            "from" to fromDate,
            "to" to throughDate,
            "accounts" to accounts,
            "total_net_movement_paise" to total,
        )
    }

    fun expenseSummary(
        fromDate: String,
        throughDate: String,
        rows: List<LocalLedgerVoucherReportLineEntity>,
    ): Map<String, Any?> {
        require(fromDate <= throughDate)
        val expenses = rows.filter { it.voucherType == "expense" && it.voucherDate in fromDate..throughDate }
        val categories = expenses.filter { it.accountType == "expense" }
            .groupBy(LocalLedgerVoucherReportLineEntity::accountCode)
            .map { (code, lines) ->
                mapOf(
                    "code" to code,
                    "name" to lines.first().accountName,
                    "total_paise" to lines.fold(0L) { total, line ->
                        Math.addExact(total, Math.subtractExact(line.debitPaise, line.creditPaise))
                    },
                )
            }
        val expenseTotal = categories.fold(0L) { total, row ->
            Math.addExact(total, row.getValue("total_paise") as Long)
        }
        val otherIncome = rows.asSequence()
            .filter { it.voucherType == "other_income" && it.voucherDate in fromDate..throughDate && it.accountType == "income" }
            .fold(0L) { total, line -> Math.addExact(total, Math.subtractExact(line.creditPaise, line.debitPaise)) }
        return mapOf(
            "from" to fromDate,
            "to" to throughDate,
            "categories" to categories,
            "total_expense_paise" to expenseTotal,
            "other_income_paise" to otherIncome,
        )
    }

    fun expenseTransactions(
        fromDate: String,
        throughDate: String,
        rows: List<LocalLedgerVoucherReportLineEntity>,
    ): Map<String, Any?> {
        return transactions("expense", fromDate, throughDate, rows)
    }

    fun otherIncomeTransactions(
        fromDate: String,
        throughDate: String,
        rows: List<LocalLedgerVoucherReportLineEntity>,
    ): Map<String, Any?> {
        return transactions("other_income", fromDate, throughDate, rows)
    }

    private fun transactions(
        type: String,
        fromDate: String,
        throughDate: String,
        rows: List<LocalLedgerVoucherReportLineEntity>,
    ): Map<String, Any?> {
        require(fromDate <= throughDate)
        val vouchers = rows.filter { it.voucherType == type && it.voucherDate in fromDate..throughDate }
            .groupBy(LocalLedgerVoucherReportLineEntity::voucherRef)
            .values
            .sortedWith(compareBy<List<LocalLedgerVoucherReportLineEntity>> { it.first().voucherDate }
                .thenBy { it.first().postedAtMillis }
                .thenBy { it.first().voucherRef })
        val transactions = vouchers.mapNotNull { lines ->
            val first = lines.first()
            val categories = lines.filter { if (type == "expense") it.accountType == "expense" else it.accountType == "income" }
            val amounts = categories.map { line ->
                if (type == "expense") Math.subtractExact(line.debitPaise, line.creditPaise)
                else Math.subtractExact(line.creditPaise, line.debitPaise)
            }
            val amount = amounts.fold(0L) { total, lineAmount -> Math.addExact(total, lineAmount) }
            val settlementCodes = if (type == "expense") setOf("1000", "1010", "2040") else setOf("1000", "1010", "1020")
            val settlement = lines.filter { it.accountCode in settlementCodes }
            require(categories.isNotEmpty() && settlement.size == 1) { "Local report voucher source is incomplete" }
            val mode = when (settlement.single().accountCode) {
                "1000" -> "cash"
                "1010" -> "bank"
                else -> "cheque"
            }
            categories.map { category ->
                mapOf(
                    "txn_date" to first.voucherDate,
                    "category_name" to category.accountName,
                    "mode" to mode,
                    "narration" to first.narration,
                    "client_ref" to first.voucherRef,
                    "amount_paise" to if (categories.size == 1) amount else {
                        if (type == "expense") Math.subtractExact(category.debitPaise, category.creditPaise)
                        else Math.subtractExact(category.creditPaise, category.debitPaise)
                    },
                )
            }
        }.flatten()
        val hasMore = transactions.size > 500
        return mapOf(
            "from" to fromDate,
            "to" to throughDate,
            "transactions" to transactions.take(500),
            "has_more" to hasMore,
            "limit" to 500,
            "offset" to 0,
        )
    }
}
