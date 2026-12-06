package com.example.pos.ui.shell

import androidx.annotation.StringRes
import com.example.pos.R

/** Stock and item reports exposed by the Stock screen's one-tap report sheet. */
internal object StockReportShortcutPolicy {
    data class Entry(@StringRes val title: Int, @StringRes val hint: Int, val report: BookReportKind)

    fun entries() = listOf(
        Entry(R.string.stock_report_movement, R.string.report_stock_detail_hint, BookReportKind.STOCK_DETAIL),
        Entry(R.string.stock_report_summary_item, R.string.report_stock_summary_hint, BookReportKind.STOCK_SUMMARY),
        Entry(R.string.stock_report_item_activity, R.string.report_item_activity_hint, BookReportKind.ITEM_ACTIVITY),
        Entry(R.string.report_low_stock, R.string.report_low_stock_hint, BookReportKind.LOW_STOCK),
        Entry(R.string.report_stock_by_category, R.string.report_stock_by_category_hint, BookReportKind.STOCK_CATEGORY_SUMMARY),
        Entry(R.string.report_item_party_activity, R.string.report_item_party_activity_hint, BookReportKind.ITEM_PARTY_ACTIVITY),
        Entry(R.string.report_stock_transfers, R.string.report_stock_transfers_hint, BookReportKind.STOCK_TRANSFERS),
    )
}
