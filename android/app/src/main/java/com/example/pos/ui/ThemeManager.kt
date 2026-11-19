package com.example.pos.ui

import android.app.Activity
import android.content.Context
import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import androidx.annotation.StyleRes
import androidx.appcompat.app.AppCompatDelegate
import com.example.pos.R

/**
 * Stores only display preferences. Authentication material and financial records
 * never use this preference store; the offline queue remains in Room.
 */
class ThemeManager(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext
        .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    enum class ThemeMode {
        LIGHT,
        DARK,
        SYSTEM,
    }

    enum class Palette(
        @StringRes val labelRes: Int,
        @ColorRes val swatchColorRes: Int,
        @StyleRes val themeRes: Int,
    ) {
        HISAB(R.string.palette_hisab, R.color.palette_hisab_brand_teal, R.style.Theme_Hisab),
        OCEAN(R.string.palette_ocean, R.color.palette_ocean_brand_teal, R.style.Theme_Hisab_Ocean),
        FOREST(R.string.palette_forest, R.color.palette_forest_brand_teal, R.style.Theme_Hisab_Forest),
        SAFFRON(R.string.palette_saffron, R.color.palette_saffron_brand_teal, R.style.Theme_Hisab_Saffron),
        PLUM(R.string.palette_plum, R.color.palette_plum_brand_teal, R.style.Theme_Hisab_Plum),
        GRAPHITE(R.string.palette_graphite, R.color.palette_graphite_brand_teal, R.style.Theme_Hisab_Graphite),
    }

    val themeMode: ThemeMode
        get() = parseMode(preferences.getString(KEY_MODE, ThemeMode.SYSTEM.name))

    val palette: Palette
        get() = parsePalette(preferences.getString(KEY_PALETTE, Palette.HISAB.name))

    /** Apply before Activity content is inflated so relaunches never flash a wrong theme. */
    fun apply() {
        val nightMode = nightModeFor(themeMode)
        if (AppCompatDelegate.getDefaultNightMode() != nightMode) {
            AppCompatDelegate.setDefaultNightMode(nightMode)
        }
    }

    /** Select the palette before AppCompat installs and inflates the Activity theme. */
    fun apply(activity: Activity) {
        activity.setTheme(palette.themeRes)
        apply()
    }

    fun setThemeMode(mode: ThemeMode) {
        setDisplayPreferences(mode, palette)
        apply()
    }

    /** Update only the persisted display settings; no business data is involved. */
    fun setDisplayPreferences(mode: ThemeMode, palette: Palette): Boolean {
        val changed = themeMode != mode || this.palette != palette
        if (changed) {
            preferences.edit()
                .putString(KEY_MODE, mode.name)
                .putString(KEY_PALETTE, palette.name)
                .apply()
        }
        return changed
    }

    fun getThemeDisplayName(mode: ThemeMode): String =
        "${getAppearanceDisplayName(mode)} · ${getPaletteDisplayName(palette)}"

    fun getAppearanceDisplayName(mode: ThemeMode): String = when (mode) {
        ThemeMode.LIGHT -> appContext.getString(R.string.theme_light)
        ThemeMode.DARK -> appContext.getString(R.string.theme_dark)
        ThemeMode.SYSTEM -> appContext.getString(R.string.theme_system)
    }

    fun getPaletteDisplayName(palette: Palette): String = appContext.getString(palette.labelRes)

    companion object {
        private const val PREFERENCES = "hisab_display_preferences"
        private const val KEY_MODE = "theme_mode"
        private const val KEY_PALETTE = "theme_palette"

        internal fun parseMode(value: String?): ThemeMode =
            value?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.SYSTEM

        internal fun parsePalette(value: String?): Palette =
            value?.let { runCatching { Palette.valueOf(it) }.getOrNull() }
                ?: Palette.HISAB

        internal fun nightModeFor(mode: ThemeMode): Int = when (mode) {
            ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
            ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
    }
}
