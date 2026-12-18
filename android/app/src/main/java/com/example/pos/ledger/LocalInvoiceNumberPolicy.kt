package com.example.pos.ledger

import java.time.LocalDate

/** Mirrors Worker invoice numbers: SERIES/FY/zero-padded sequence. */
object LocalInvoiceNumberPolicy {
    /** Mirrors Worker fyLabel for an already-resolved business date (in Asia/Kolkata). */
    fun financialYear(businessDate: LocalDate, financialYearStart: String): String {
        require(financialYearStart.matches(Regex("(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])"))) {
            "Financial year start must use MM-DD"
        }
        val (startMonth, startDay) = financialYearStart.split('-').map(String::toInt)
        val currentYear = businessDate.year
        val started = businessDate.monthValue > startMonth ||
            (businessDate.monthValue == startMonth && businessDate.dayOfMonth >= startDay)
        val startYear = if (started) currentYear else currentYear - 1
        return "${(startYear % 100).toString().padStart(2, '0')}-${((startYear + 1) % 100).toString().padStart(2, '0')}"
    }

    fun format(series: String, financialYear: String, number: Long): String {
        require(series.matches(Regex("[A-Za-z0-9/-]{1,5}"))) { "Invoice series is invalid" }
        require(financialYear.matches(Regex("\\d{2}-\\d{2}"))) { "Financial year must use YY-YY format" }
        require(number in 1..9_007_199_254_740_991L) { "Invoice sequence is outside the Worker's safe integer range" }
        return "$series/$financialYear/${number.toString().padStart(4, '0')}"
    }
}
