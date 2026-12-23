package com.example.pos.ledger

/** Integer-paise projections over posted, company-scoped ledger lines. */
internal object LocalLedgerReportPolicy {
    data class Line(
        val accountCode: String,
        val accountName: String,
        val accountType: String,
        val debitPaise: Long,
        val creditPaise: Long,
    )

    data class AccountBalance(
        val accountCode: String,
        val accountName: String,
        val accountType: String,
        val debitPaise: Long,
        val creditPaise: Long,
        val debitBalancePaise: Long,
        val creditBalancePaise: Long,
        val balancePaise: Long,
    )

    data class TrialBalance(
        val accounts: List<AccountBalance>,
        val totalDebitsPaise: Long,
        val totalCreditsPaise: Long,
    )

    fun trialBalance(lines: List<Line>): TrialBalance {
        val totalDebits = lines.fold(0L) { total, line ->
            require(line.debitPaise >= 0 && line.creditPaise >= 0)
            require(line.debitPaise == 0L || line.creditPaise == 0L)
            Math.addExact(total, line.debitPaise)
        }
        val totalCredits = lines.fold(0L) { total, line -> Math.addExact(total, line.creditPaise) }
        require(totalDebits == totalCredits) { "Local ledger projection is unbalanced" }

        val accounts = lines.groupBy(Line::accountCode).map { (code, accountLines) ->
            require(code.isNotBlank())
            val first = accountLines.first()
            require(accountLines.all { it.accountName == first.accountName && it.accountType == first.accountType })
            val debit = accountLines.fold(0L) { total, line -> Math.addExact(total, line.debitPaise) }
            val credit = accountLines.fold(0L) { total, line -> Math.addExact(total, line.creditPaise) }
            val net = Math.subtractExact(debit, credit)
            AccountBalance(
                accountCode = code,
                accountName = first.accountName,
                accountType = first.accountType,
                debitPaise = debit,
                creditPaise = credit,
                debitBalancePaise = net.coerceAtLeast(0),
                creditBalancePaise = Math.negateExact(net.coerceAtMost(0)),
                balancePaise = net,
            )
        }.sortedBy(AccountBalance::accountCode)
        return TrialBalance(accounts, totalDebits, totalCredits)
    }

    fun presentationPayload(result: TrialBalance): Map<String, Any?> = mapOf(
        "accounts" to result.accounts.map { account ->
            mapOf(
                "code" to account.accountCode,
                "name" to account.accountName,
                "type" to account.accountType,
                "debit_paise" to account.debitPaise,
                "credit_paise" to account.creditPaise,
                "balance_paise" to account.balancePaise,
            )
        },
        "totalDebit" to result.totalDebitsPaise,
        "totalCredit" to result.totalCreditsPaise,
        "net" to Math.subtractExact(result.totalDebitsPaise, result.totalCreditsPaise),
        "balanced" to (result.totalDebitsPaise == result.totalCreditsPaise),
    )
}
