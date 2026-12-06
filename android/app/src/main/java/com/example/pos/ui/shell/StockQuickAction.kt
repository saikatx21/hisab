package com.example.pos.ui.shell

import androidx.annotation.StringRes
import com.example.pos.R

/** One-touch entry points for the item and stock workflows already supported by Hisab. */
enum class StockQuickAction(@StringRes val label: Int) {
    CREATE_ITEM(R.string.item_create),
    SEARCH_ITEMS(R.string.stock_search_items),
    ADJUST_STOCK(R.string.stock_adjust_action),
    IMPORT_ITEMS(R.string.item_import),
    RECONCILE_STOCK(R.string.stock_import),
    SCAN_ITEM(R.string.scan_barcode_action),
    STOCK_MOVEMENT_REPORT(R.string.stock_report_movement),
    STOCK_SUMMARY_REPORT(R.string.stock_report_summary_item),
    ITEM_ACTIVITY_REPORT(R.string.stock_report_item_activity),
    STOCK_REPORTS(R.string.stock_reports_heading),
    LOW_STOCK_REPORT(R.string.report_low_stock),
    EXPORT_ITEMS(R.string.item_export_stock),
}
