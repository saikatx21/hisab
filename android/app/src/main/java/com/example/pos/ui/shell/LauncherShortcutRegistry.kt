package com.example.pos.ui.shell

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.pos.R

/** Publishes launcher shortcuts using the installed application ID, including debug builds. */
internal object LauncherShortcutRegistry {
    fun publish(context: Context) {
        val shortcuts = listOf(
            shortcut(
                context,
                "create_item",
                R.string.shortcut_create_item_short,
                R.string.shortcut_create_item_long,
                R.drawable.ic_nav_stock,
                AppShortcutAction.CREATE_ITEM,
            ),
            shortcut(
                context,
                "stock_actions",
                R.string.shortcut_stock_actions_short,
                R.string.shortcut_stock_actions_long,
                R.drawable.ic_nav_stock,
                AppShortcutAction.STOCK_ACTIONS,
            ),
            shortcut(
                context,
                "stock_reports",
                R.string.shortcut_stock_reports_short,
                R.string.shortcut_stock_reports_long,
                R.drawable.ic_nav_books,
                AppShortcutAction.STOCK_REPORTS,
            ),
            shortcut(
                context,
                "item_catalogue",
                R.string.shortcut_item_catalogue_short,
                R.string.shortcut_item_catalogue_long,
                R.drawable.ic_nav_stock,
                AppShortcutAction.ITEM_CATALOGUE,
            ),
            shortcut(
                context,
                "add_stock",
                R.string.shortcut_add_stock_short,
                R.string.shortcut_add_stock_long,
                R.drawable.ic_nav_stock,
                AppShortcutAction.ADD_STOCK,
            ),
        )
        // Launcher support is optional. A launcher/API-specific failure must not
        // prevent the accounting app from opening.
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts) }
    }

    private fun shortcut(
        context: Context,
        id: String,
        shortLabel: Int,
        longLabel: Int,
        icon: Int,
        action: String,
    ) = ShortcutInfoCompat.Builder(context, id)
        .setShortLabel(context.getString(shortLabel))
        .setLongLabel(context.getString(longLabel))
        .setIcon(IconCompat.createWithResource(context, icon))
        .setIntent(Intent(context, ShellActivity::class.java).setAction(action))
        .build()
}
