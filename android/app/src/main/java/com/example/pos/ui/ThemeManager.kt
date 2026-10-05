package com.example.pos.ui

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/**
 * Stores only the display preference. Authentication material and financial
 * records never use this preference store; the offline queue remains in Room.
 */
class ThemeManager(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    enum class ThemeMode {
        LIGHT,
        DARK,
        SYSTEM,
    }

    val themeMode: ThemeMode
        get() = parseMode(preferences.getString(KEY_MODE, ThemeMode.SYSTEM.name))

    /** Apply before Activity content is inflated so relaunches never flash a wrong theme. */
    fun apply() {
        val nightMode = nightModeFor(themeMode)
        if (AppCompatDelegate.getDefaultNightMode() != nightMode) {
            AppCompatDelegate.setDefaultNightMode(nightMode)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        preferences.edit().putString(KEY_MODE, mode.name).apply()
        apply()
    }

    fun getThemeDisplayName(mode: ThemeMode): String = when (mode) {
        ThemeMode.LIGHT -> "Light"
        ThemeMode.DARK -> "Dark"
        ThemeMode.SYSTEM -> "Use device setting"
    }

    companion object {
        private const val PREFERENCES = "hisab_display_preferences"
        private const val KEY_MODE = "theme_mode"

        internal fun parseMode(value: String?): ThemeMode =
            value?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.SYSTEM

        internal fun nightModeFor(mode: ThemeMode): Int = when (mode) {
            ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
            ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
    }
}
