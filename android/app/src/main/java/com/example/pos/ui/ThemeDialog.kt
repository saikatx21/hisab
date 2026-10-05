package com.example.pos.ui

import android.app.AlertDialog
import android.content.Context
import com.example.pos.R
import com.example.pos.ui.ThemeManager.ThemeMode

/** A small, explicit display preference dialog; it never changes business data. */
class ThemeDialog(
    private val context: Context,
    private val themeManager: ThemeManager,
) {
    fun show() {
        val modes = ThemeMode.values()
        val labels = modes.map(themeManager::getThemeDisplayName).toTypedArray()
        val selected = modes.indexOf(themeManager.themeMode).coerceAtLeast(0)

        AlertDialog.Builder(context)
            .setTitle(R.string.theme_dialog_title)
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                themeManager.setThemeMode(modes[which])
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
