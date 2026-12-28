package com.example.pos.ui.shell

import com.example.pos.ledger.LocalLedgerReportPolicy
import java.time.LocalDate

/** Derives supported dashboard facts from local sales, credit notes, and posted ledger lines. */
internal object LocalDashboardPolicy {
    data class LedgerLine(
        val accountCode: String,
        val accountName: String,
        val accountType: String,
        val debitPaise: Long,
        val creditPaise: Long,
    )

    data class Document(val date: String, val totalPaise: Long)

    fun financialYearStart(asOf: String, configuredStart: String?): String {
        val day = LocalDate.parse(asOf)
        val mmdd = configuredStart?.takeIf { Regex("^(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])$").matches(it) }
            ?: "04-01"
        val startMonth = mmdd.substring(0, 2).toInt()
        val startDay = mmdd.substring(3, 5).toInt()
        val year = day.year - if (day.toString().substring(5) < mmdd) 1 else 0
        return LocalDate.of(year, startMonth, startDay).toString()
    }

    fun salesTrend(from: String, through: String, sales: List<Document>, creditNotes: List<Document>): Map<String, Any?> {
        val start = LocalDate.parse(from)
        val end = LocalDate.parse(through)
        require(!start.isAfter(end))
        val totals = linkedMapOf<LocalDate, Long>()
        val counts = linkedMapOf<LocalDate, Long>()
        (sales.map { it to 1L } + creditNotes.map { it to -1L }).forEach { (document, sign) ->
            val date = LocalDate.parse(document.date)
            if (date < start || date > end) return@forEach
            require(document.totalPaise >= 0)
            totals[date] = Math.addExact(totals[date] ?: 0L, Math.multiplyExact(document.totalPaise, sign))
            counts[date] = Math.addExact(counts[date] ?: 0L, 1L)
        }
        val days = generateSequence(start) { day -> day.plusDays(1).takeIf { it <= end } }.map { day ->
            mapOf(
                "date" to day.toString(),
                "total_paise" to (totals[day] ?: 0L),
                "document_count" to (counts[day] ?: 0L),
            )
        }.toList()
        return mapOf(
            "total_paise" to totals.values.fold(0L) { total, value -> Math.addExact(total, value) },
            "document_count" to counts.values.fold(0L) { total, value -> Math.addExact(total, value) },
            "days" to days,
        )
    }

    fun profitLoss(lines: List<LedgerLine>): Map<String, Any?> {
        val totals = accountNets(lines)
        require(totals["4000"]?.accountType in setOf(null, "income"))
        require(totals["4100"]?.accountType in setOf(null, "income"))
        require(totals["5000"]?.accountType in setOf(null, "expense"))
        val income = totals.filterValues { it.accountType == "income" }
            .mapValues { (_, account) -> Math.negateExact(account.netPaise) }
        val goods = income["4000"] ?: 0L
        val services = income["4100"] ?: 0L
        val otherRevenue = income.filterKeys { it != "4000" && it != "4100" }
            .values.fold(0L) { total, amount -> Math.addExact(total, amount) }
        val revenue = Math.addExact(Math.addExact(goods, services), otherRevenue)
        val cogs = totals["5000"]?.takeIf { it.accountType == "expense" }?.netPaise ?: 0L
        val expenses = totals.filterValues { it.accountType == "expense" }
            .filterKeys { it != "5000" }
            .map { (code, account) ->
                mapOf(
                    "code" to code,
                    "name" to lines.first { it.accountCode == code }.accountName,
                    "amount_paise" to account.netPaise,
                )
            }
        val otherExpenses = expenses.fold(0L) { total, row -> Math.addExact(total, row.getValue("amount_paise") as Long) }
        val grossProfit = Math.subtractExact(revenue, cogs)
        return mapOf(
            "revenue" to mapOf(
                "goods_paise" to goods,
                "services_paise" to services,
                "other_paise" to otherRevenue,
                "total_paise" to revenue,
            ),
            "cost_of_goods_sold_paise" to cogs,
            "gross_profit_paise" to grossProfit,
            "expenses" to expenses,
            "net_profit_paise" to Math.subtractExact(grossProfit, otherExpenses),
            "total_other_expenses_paise" to otherExpenses,
        )
    }

    fun dashboardBalances(lines: List<LedgerLine>): Map<String, Any?> {
        val totals = accountNets(lines)
        val namesByCode = lines.associate { it.accountCode to it.accountName }
        fun balance(code: String, accountType: String): Long = totals[code]?.also {
            require(it.accountType == accountType) { "Dashboard control account has an unexpected type" }
        }?.netPaise ?: 0L
        fun accounts(type: String, sign: Int): List<Map<String, Any?>> = totals
            .filterValues { it.accountType == type }
            .map { (code, account) ->
                mapOf(
                    "code" to code,
                    "name" to requireNotNull(namesByCode[code]),
                    "closing_paise" to if (sign > 0) account.netPaise else Math.negateExact(account.netPaise),
                )
            }
            .filter { (it["closing_paise"] as Long) != 0L }
            .sortedBy { it["code"] as String }
        return mapOf(
            "assets" to mapOf(
                "accounts" to accounts("asset", 1),
                "cash_paise" to balance("1000", "asset"),
                "bank_paise" to balance("1010", "asset"),
                "sundry_debtors_paise" to balance("1100", "asset"),
            ),
            "liabilities" to mapOf(
                "accounts" to accounts("liability", -1),
                "sundry_creditors_paise" to Math.negateExact(balance("2000", "liability")),
            ),
        )
    }

    fun balanceSheet(asOf: String, balanceLines: List<LedgerLine>, earningsLines: List<LedgerLine>): Map<String, Any?> {
        val trialBalance = LocalLedgerReportPolicy.trialBalance(balanceLines.map {
            LocalLedgerReportPolicy.Line(it.accountCode, it.accountName, it.accountType, it.debitPaise, it.creditPaise)
        })
        LocalLedgerReportPolicy.trialBalance(earningsLines.map {
            LocalLedgerReportPolicy.Line(it.accountCode, it.accountName, it.accountType, it.debitPaise, it.creditPaise)
        })
        fun rows(type: String, sign: Int): List<Map<String, Any?>> = trialBalance.accounts
            .filter { it.accountType == type }
            .map { account ->
                mapOf(
                    "code" to account.accountCode,
                    "name" to account.accountName,
                    "closing_paise" to if (sign > 0) account.balancePaise else Math.negateExact(account.balancePaise),
                )
            }
            .filter { (it["closing_paise"] as Long) != 0L }
        val assets = rows("asset", 1)
        val liabilities = rows("liability", -1)
        val equity = rows("equity", -1)
        fun total(accounts: List<Map<String, Any?>>): Long = accounts.fold(0L) { sum, account ->
            Math.addExact(sum, account["closing_paise"] as Long)
        }
        val earnings = profitLoss(earningsLines)["net_profit_paise"] as Long
        val assetsTotal = total(assets)
        val liabilitiesAndEquity = Math.addExact(Math.addExact(total(liabilities), total(equity)), earnings)
        return mapOf(
            "as_of" to asOf,
            "assets" to mapOf("accounts" to assets),
            "liabilities" to mapOf("accounts" to liabilities),
            "equity" to mapOf("accounts" to equity),
            "earnings_to_date_paise" to earnings,
            "totals" to mapOf(
                "assets_paise" to assetsTotal,
                "liabilities_and_equity_paise" to liabilitiesAndEquity,
            ),
            "balanced" to (assetsTotal == liabilitiesAndEquity),
        )
    }

    private data class AccountNet(val accountType: String, val netPaise: Long)

    private fun accountNets(lines: List<LedgerLine>): Map<String, AccountNet> {
        val grouped = lines.groupBy(LedgerLine::accountCode)
        return grouped.mapValues { (code, accountLines) ->
            require(code.isNotBlank())
            require(accountLines.all { it.debitPaise >= 0 && it.creditPaise >= 0 })
            val first = accountLines.first()
            require(accountLines.all { it.accountType == first.accountType && it.accountName == first.accountName })
            val debit = accountLines.fold(0L) { total, line -> Math.addExact(total, line.debitPaise) }
            val credit = accountLines.fold(0L) { total, line -> Math.addExact(total, line.creditPaise) }
            AccountNet(first.accountType, Math.subtractExact(debit, credit))
        }
    }
}
