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
    fun invalid_saved_palette_falls_back_to_fresh_finance() {
        assertEquals(ThemeManager.Palette.FRESH_FINANCE, ThemeManager.parsePalette("not-a-palette"))
        assertEquals(ThemeManager.Palette.FRESH_FINANCE, ThemeManager.parsePalette(null))
        assertEquals(ThemeManager.Palette.TEAL_CORAL, ThemeManager.parsePalette("TEAL_CORAL"))
    }

    @Test
    fun legacy_palette_preferences_map_to_the_closest_new_theme() {
        assertEquals(ThemeManager.Palette.FRESH_FINANCE, ThemeManager.parsePalette("HISAB"))
        assertEquals(ThemeManager.Palette.TEAL_CORAL, ThemeManager.parsePalette("OCEAN"))
        assertEquals(ThemeManager.Palette.NAVY_GOLD, ThemeManager.parsePalette("FOREST"))
        assertEquals(ThemeManager.Palette.INDIGO_SKY, ThemeManager.parsePalette("SAFFRON"))
        assertEquals(ThemeManager.Palette.INDIGO_SKY, ThemeManager.parsePalette("PLUM"))
        assertEquals(ThemeManager.Palette.CHARCOAL_BLUE, ThemeManager.parsePalette("GRAPHITE"))
    }

    @Test
    fun all_theme_file_palettes_are_available() {
        assertEquals(
            listOf("FRESH_FINANCE", "TEAL_CORAL", "NAVY_GOLD", "INDIGO_SKY", "CHARCOAL_BLUE"),
            ThemeManager.Palette.values().map { it.name },
        )
    }

    @Test
    fun every_palette_has_a_distinct_theme_resource() {
        val resources = ThemeManager.Palette.values().map { it.themeRes }
        assertEquals(resources.size, resources.toSet().size)
    }

    @Test
    fun palette_swatches_use_the_primary_brand_color() {
        assertEquals(
            listOf(
                R.color.palette_hisab_brand_navy,
                R.color.palette_ocean_brand_navy,
                R.color.palette_forest_brand_navy,
                R.color.palette_saffron_brand_navy,
                R.color.palette_graphite_brand_navy,
            ),
            ThemeManager.Palette.values().map { it.swatchColorRes },
        )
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
