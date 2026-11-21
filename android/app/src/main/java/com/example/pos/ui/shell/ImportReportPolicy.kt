package com.example.pos.ui.shell

import com.example.pos.net.ImportRowIssue

/** Keeps actionable row errors visible without letting a large import flood the UI. */
object ImportReportPolicy {
    fun summary(issues: List<ImportRowIssue>, maxShown: Int = 3): String {
        if (issues.isEmpty()) return ""
        require(maxShown > 0)

        val details = issues.take(maxShown).map { issue ->
            val row = issue.line?.let { "Row $it" } ?: "Row"
            "$row: ${issue.message.trim()}"
        }.toMutableList()
        val remaining = issues.size - details.size
        if (remaining == 1) details += "And 1 more row needs attention."
        else if (remaining > 1) details += "And $remaining more rows need attention."
        return details.joinToString("\n")
    }

    fun failureText(message: String, issues: List<ImportRowIssue>): String =
        if (issues.isEmpty()) message else summary(issues)
}
