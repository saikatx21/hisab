package com.example.pos.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.ContextWrapper
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.pos.R
import com.example.pos.ui.ThemeManager.Palette
import com.example.pos.ui.ThemeManager.ThemeMode

/** A small, explicit display preference dialog; it never changes business data. */
class ThemeDialog(
    private val context: Context,
    private val themeManager: ThemeManager,
) {
    fun show() {
        val palettes = Palette.values()
        val modes = ThemeMode.values()
        var selectedPalette = themeManager.palette
        var selectedMode = themeManager.themeMode

        val paletteIds = mutableMapOf<Int, Palette>()
        val modeIds = mutableMapOf<Int, ThemeMode>()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(2), dp(24), 0)
        }

        content.addView(heading(R.string.theme_palette_title))
        val paletteGroup = RadioGroup(context).apply {
            orientation = RadioGroup.VERTICAL
        }
        palettes.forEach { palette ->
            val choice = radioButton(
                text = themeManager.getPaletteDisplayName(palette),
                swatch = palette.swatchColorRes,
            )
            paletteIds[choice.id] = palette
            choice.isChecked = palette == selectedPalette
            paletteGroup.addView(choice)
        }
        paletteGroup.setOnCheckedChangeListener { _, checkedId ->
            selectedPalette = paletteIds[checkedId] ?: selectedPalette
        }
        content.addView(paletteGroup)

        content.addView(heading(R.string.theme_appearance_title))
        val modeGroup = RadioGroup(context).apply {
            orientation = RadioGroup.VERTICAL
        }
        modes.forEach { mode ->
            val choice = radioButton(themeManager.getAppearanceDisplayName(mode))
            modeIds[choice.id] = mode
            choice.isChecked = mode == selectedMode
            modeGroup.addView(choice)
        }
        modeGroup.setOnCheckedChangeListener { _, checkedId ->
            selectedMode = modeIds[checkedId] ?: selectedMode
        }
        content.addView(modeGroup)

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
            isScrollbarFadingEnabled = true
            addView(content)
        }
        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.theme_dialog_title)
            .setView(scroll)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.theme_done, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val changed = themeManager.setDisplayPreferences(selectedMode, selectedPalette)
                if (changed) {
                    // The Activity applies the saved palette before its next view
                    // inflation. This also preserves the existing cart/shell state
                    // restoration paths during recreation.
                    hostActivity(context)?.recreate() ?: themeManager.apply()
                }
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun heading(@androidx.annotation.StringRes textRes: Int) = TextView(context).apply {
        setText(textRes)
        setTextAppearance(context, R.style.TextAppearance_Hisab_Overline)
        setPadding(0, dp(12), 0, dp(2))
    }

    private fun radioButton(text: String, @androidx.annotation.ColorRes swatch: Int? = null) =
        RadioButton(context).apply {
            id = View.generateViewId()
            this.text = text
            minHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            if (swatch != null) {
                val drawable = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(6).toFloat()
                    setColor(ContextCompat.getColor(context, swatch))
                }
                drawable.setBounds(0, 0, dp(24), dp(24))
                setCompoundDrawablesRelative(drawable, null, null, null)
                compoundDrawablePadding = dp(12)
            }
        }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private fun hostActivity(context: Context): Activity? {
        var current = context
        while (current is ContextWrapper) {
            if (current is Activity) return current
            val next = current.baseContext
            if (next === current) break
            current = next
        }
        return current as? Activity
    }
}
