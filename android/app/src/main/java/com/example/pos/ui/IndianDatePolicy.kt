package com.example.pos.ui

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** The consistent Indian UI date format used for saved business dates. */
object IndianDatePolicy {
    private val utc = TimeZone.getTimeZone("UTC")
    private val india = TimeZone.getTimeZone("Asia/Kolkata")

    fun display(isoDate: String): String {
        val value = isoDate.trim()
        val parser = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
            isLenient = false
            timeZone = utc
        }
        val position = ParsePosition(0)
        val parsed = parser.parse(value, position)
            ?.takeIf { position.index == value.length && parser.format(it) == value }
            ?: return isoDate
        return output().apply { timeZone = utc }.format(parsed)
    }

    fun display(date: Date): String = output().apply { timeZone = india }.format(date)

    private fun output() = SimpleDateFormat("dd MMM, yy", Locale("en", "IN"))
}
