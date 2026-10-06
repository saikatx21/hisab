package com.example.pos

import androidx.appcompat.app.AppCompatDelegate
import com.example.pos.ui.ThemeManager
import com.example.pos.ui.ThemeManager.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeManagerTest {
    @Test
    fun invalid_saved_preference_falls_back_to_system() {
        assertEquals(ThemeMode.SYSTEM, ThemeManager.parseMode("not-a-theme"))
        assertEquals(ThemeMode.SYSTEM, ThemeManager.parseMode(null))
    }

    @Test
    fun invalid_saved_palette_falls_back_to_hisab() {
        assertEquals(ThemeManager.Palette.HISAB, ThemeManager.parsePalette("not-a-palette"))
        assertEquals(ThemeManager.Palette.HISAB, ThemeManager.parsePalette(null))
        assertEquals(ThemeManager.Palette.OCEAN, ThemeManager.parsePalette("OCEAN"))
    }

    @Test
    fun every_palette_has_a_distinct_theme_resource() {
        val resources = ThemeManager.Palette.values().map { it.themeRes }
        assertEquals(resources.size, resources.toSet().size)
    }

    @Test
    fun theme_modes_map_to_appcompat_night_modes() {
        assertEquals(AppCompatDelegate.MODE_NIGHT_NO, ThemeManager.nightModeFor(ThemeMode.LIGHT))
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, ThemeManager.nightModeFor(ThemeMode.DARK))
        assertEquals(
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            ThemeManager.nightModeFor(ThemeMode.SYSTEM),
        )
    }
}
