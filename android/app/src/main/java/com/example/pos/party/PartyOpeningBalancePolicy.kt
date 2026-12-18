package com.example.pos.party

import java.time.LocalDate

/** Validates the Worker's integer-paise party opening-balance projection before caching it. */
object PartyOpeningBalancePolicy {
    private const val MAX_SAFE_PAISE = 9_007_199_254_740_991L

    fun isValid(amountPaise: Long, direction: String, asOn: String?): Boolean {
        if (amountPaise !in 0..MAX_SAFE_PAISE) return false
        if (direction !in setOf("none", "dr", "cr")) return false
        if ((amountPaise == 0L) != (direction == "none")) return false
        if (asOn == null) return true
        if (!asOn.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) return false
        return runCatching { LocalDate.parse(asOn) }.isSuccess
    }
}
