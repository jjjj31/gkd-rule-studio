package com.gkdrulebuilder.android.nativeui

import androidx.compose.ui.graphics.Color
import com.gkdrulebuilder.android.ThemeBridgeHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposeFoundationSmokeTest {

    @Test
    fun resolveNativeThemeStateMatchesJavaThemeBridgeHelper() {
        val light = resolveNativeThemeState(
            presetPref = ThemeBridgeHelper.PRESET_M3_SKY,
            modePref = ThemeBridgeHelper.MODE_LIGHT,
            systemDark = true,
        )
        assertEquals(ThemeBridgeHelper.PRESET_M3_SKY, light.preset)
        assertFalse(light.resolvedDark)
        assertTrue(light.lightIcons)
        assertEquals(0xFFF7F9FC.toInt(), light.surfaceColorArgb)

        val cyberpunk = resolveNativeThemeState(
            presetPref = ThemeBridgeHelper.PRESET_CYBERPUNK,
            modePref = ThemeBridgeHelper.MODE_LIGHT,
            systemDark = false,
        )
        assertEquals(ThemeBridgeHelper.PRESET_CYBERPUNK, cyberpunk.preset)
        assertTrue(cyberpunk.resolvedDark)
        assertFalse(cyberpunk.lightIcons)
        assertEquals(0xFF070A10.toInt(), cyberpunk.surfaceColorArgb)
    }

    @Test
    fun buildStaticColorSchemeAppliesResolvedSurfaceTokens() {
        val workspaceDark = resolveNativeThemeState(
            presetPref = ThemeBridgeHelper.PRESET_WORKSPACE,
            modePref = ThemeBridgeHelper.MODE_DARK,
            systemDark = false,
        )
        val scheme = buildStaticColorScheme(workspaceDark)
        assertEquals(Color(workspaceDark.surfaceColorArgb), scheme.background)
        assertEquals(Color(workspaceDark.surfaceColorArgb), scheme.surface)
        assertEquals(Color(workspaceDark.navBarColorArgb), scheme.surfaceVariant)
    }

    @Test
    fun unknownPresetFallsBackToM3Sky() {
        val fallback = resolveNativeThemeState(
            presetPref = "unknown-preset",
            modePref = ThemeBridgeHelper.MODE_SYSTEM,
            systemDark = true,
        )
        assertEquals(ThemeBridgeHelper.PRESET_M3_SKY, fallback.preset)
        assertTrue(fallback.resolvedDark)
    }

    @Test
    fun allFivePresetsProvideCompleteLightAndDarkPalettes() {
        val expectedLight = mapOf(
            ThemeBridgeHelper.PRESET_M3_SKY to PresetExpectation(
                background = 0xFFF7F9FC,
                surface = 0xFFFFFFFF,
                surface2 = 0xFFEDF2FA,
                nav = 0xFFF0F4F9,
                primary = 0xFF0B57D0,
                onPrimary = 0xFFFFFFFF,
                text = 0xFF1F1F1F,
            ),
            ThemeBridgeHelper.PRESET_WORKSPACE to PresetExpectation(
                background = 0xFFF8F9FA,
                surface = 0xFFFFFFFF,
                surface2 = 0xFFF1F3F4,
                nav = 0xFFFFFFFF,
                primary = 0xFF1A73E8,
                onPrimary = 0xFFFFFFFF,
                text = 0xFF202124,
            ),
            ThemeBridgeHelper.PRESET_AI_STUDIO to PresetExpectation(
                background = 0xFFFAFAFA,
                surface = 0xFFFFFFFF,
                surface2 = 0xFFF3F4F6,
                nav = 0xFFFFFFFF,
                primary = 0xFF18191B,
                onPrimary = 0xFFFFFFFF,
                text = 0xFF111315,
            ),
            ThemeBridgeHelper.PRESET_MATERIAL_YOU to PresetExpectation(
                background = 0xFFF4FAF6,
                surface = 0xFFFBFEFC,
                surface2 = 0xFFE8F3EC,
                nav = 0xFFEDF6F0,
                primary = 0xFF256A4D,
                onPrimary = 0xFFFFFFFF,
                text = 0xFF161D19,
            ),
        )
        val expectedDark = mapOf(
            ThemeBridgeHelper.PRESET_M3_SKY to PresetExpectation(
                background = 0xFF111318,
                surface = 0xFF1B1E24,
                surface2 = 0xFF242933,
                nav = 0xFF181B21,
                primary = 0xFFA8C7FA,
                onPrimary = 0xFF062E6F,
                text = 0xFFE3E3E3,
            ),
            ThemeBridgeHelper.PRESET_WORKSPACE to PresetExpectation(
                background = 0xFF17181A,
                surface = 0xFF202124,
                surface2 = 0xFF292A2D,
                nav = 0xFF202124,
                primary = 0xFF8AB4F8,
                onPrimary = 0xFF17253D,
                text = 0xFFE8EAED,
            ),
            ThemeBridgeHelper.PRESET_AI_STUDIO to PresetExpectation(
                background = 0xFF131314,
                surface = 0xFF1B1C1F,
                surface2 = 0xFF24262A,
                nav = 0xFF17181A,
                primary = 0xFFECEFF4,
                onPrimary = 0xFF131314,
                text = 0xFFF1F3F4,
            ),
            ThemeBridgeHelper.PRESET_MATERIAL_YOU to PresetExpectation(
                background = 0xFF0F1512,
                surface = 0xFF171F1B,
                surface2 = 0xFF202A25,
                nav = 0xFF151C19,
                primary = 0xFF8CD6B4,
                onPrimary = 0xFF003824,
                text = 0xFFDFE6E1,
            ),
        )

        for ((preset, expected) in expectedLight) {
            assertScheme(preset, false, expected)
        }
        for ((preset, expected) in expectedDark) {
            assertScheme(preset, true, expected)
        }

        // 经典赛博始终锁定深色
        val cyberpunk = PresetExpectation(
            background = 0xFF070A10,
            surface = 0xFF0D121A,
            surface2 = 0xFF121A24,
            nav = 0xFF0A0F17,
            primary = 0xFF00F0FF,
            onPrimary = 0xFF041016,
            text = 0xFFE0F7FF,
        )
        assertScheme(ThemeBridgeHelper.PRESET_CYBERPUNK, false, cyberpunk)
        assertScheme(ThemeBridgeHelper.PRESET_CYBERPUNK, true, cyberpunk)
    }

    @Test
    fun materialYouStaticFallbackMatchesSagePaletteOnPreAndroid12() {
        val light = buildGkdColorScheme(ThemeBridgeHelper.PRESET_MATERIAL_YOU, false)
        assertEquals(Color(0xFF256A4D), light.primary)
        assertEquals(Color(0xFFC5F0D8), light.primaryContainer)
        assertEquals(Color(0xFFF4FAF6), light.background)
        assertEquals(Color(0xFFFBFEFC), light.surfaceContainer)
        assertEquals(Color(0xFFE8F3EC), light.surfaceContainerHigh)
        assertEquals(Color(0xFFEDF6F0), light.surfaceVariant)

        val dark = buildGkdColorScheme(ThemeBridgeHelper.PRESET_MATERIAL_YOU, true)
        assertEquals(Color(0xFF8CD6B4), dark.primary)
        assertEquals(Color(0xFF104F37), dark.primaryContainer)
        assertEquals(Color(0xFF0F1512), dark.background)
        assertEquals(Color(0xFF171F1B), dark.surfaceContainer)
    }

    @Test
    fun fontScaleParsingSupportsStandardAndLarge() {
        assertEquals(FONT_SCALE_STANDARD, normalizeFontScale(null))
        assertEquals(FONT_SCALE_STANDARD, normalizeFontScale(""))
        assertEquals(FONT_SCALE_STANDARD, normalizeFontScale("bogus"))
        assertEquals(FONT_SCALE_LARGE, normalizeFontScale("large"))
        assertEquals(FONT_SCALE_LARGE, normalizeFontScale("  LARGE  "))

        assertEquals(STANDARD_FONT_SCALE, fontScaleValueFor("standard"), 0.0001f)
        assertEquals(LARGE_FONT_SCALE, fontScaleValueFor("large"), 0.0001f)
        assertEquals(1.0f, STANDARD_FONT_SCALE, 0.0001f)
        assertEquals(1.12f, LARGE_FONT_SCALE, 0.0001f)

        val large = resolveNativeThemeState(
            presetPref = ThemeBridgeHelper.PRESET_M3_SKY,
            modePref = ThemeBridgeHelper.MODE_LIGHT,
            systemDark = false,
            fontPref = "large",
        )
        assertEquals(FONT_SCALE_LARGE, large.fontScale)
        assertEquals(1.12f, large.fontScaleValue, 0.0001f)

        val standard = resolveNativeThemeState(
            presetPref = ThemeBridgeHelper.PRESET_M3_SKY,
            modePref = ThemeBridgeHelper.MODE_LIGHT,
            systemDark = false,
            fontPref = null,
        )
        assertEquals(FONT_SCALE_STANDARD, standard.fontScale)
        assertEquals(1.0f, standard.fontScaleValue, 0.0001f)
    }

    @Test
    fun appearancePrefsMatchWebKeysAndKeepModeAcrossCyberpunk() {
        assertEquals("gkd_ui_prefs", GkdThemePrefs.FILE_NAME)
        assertEquals("gkd_appearance_preset", GkdThemePrefs.KEY_PRESET)
        assertEquals("gkd_appearance_mode", GkdThemePrefs.KEY_MODE)
        assertEquals("gkd_appearance_font", GkdThemePrefs.KEY_FONT)
        assertEquals("gkd_appearance_surface_bg", GkdThemePrefs.KEY_SURFACE_BG)
        assertEquals("gkd_appearance_nav_bg", GkdThemePrefs.KEY_NAV_BG)
        assertEquals("gkd_appearance_light_icons", GkdThemePrefs.KEY_LIGHT_ICONS)
        assertEquals("gkd-rule-builder-device-url", GkdThemePrefs.KEY_DEVICE_URL)
        assertEquals("gkd-rule-studio-snapshot-names", GkdThemePrefs.KEY_SNAPSHOT_NAMES)
        assertEquals(5, GKD_THEME_PRESETS.size)
        assertEquals(
            setOf(
                ThemeBridgeHelper.PRESET_M3_SKY,
                ThemeBridgeHelper.PRESET_WORKSPACE,
                ThemeBridgeHelper.PRESET_AI_STUDIO,
                ThemeBridgeHelper.PRESET_MATERIAL_YOU,
                ThemeBridgeHelper.PRESET_CYBERPUNK,
            ),
            GKD_THEME_PRESETS.map { it.id }.toSet(),
        )

        val defaults = parseAppearanceState(null, null, null)
        assertEquals(ThemeBridgeHelper.PRESET_M3_SKY, defaults.preset)
        assertEquals(ThemeBridgeHelper.MODE_SYSTEM, defaults.colorMode)
        assertEquals(FONT_SCALE_STANDARD, defaults.fontScale)

        val userDark = defaults
            .withColorMode(ThemeBridgeHelper.MODE_DARK)
            .withFontScale("large")
        val cyberpunk = userDark.withPreset(ThemeBridgeHelper.PRESET_CYBERPUNK)
        assertEquals(ThemeBridgeHelper.PRESET_CYBERPUNK, cyberpunk.preset)
        assertEquals(ThemeBridgeHelper.MODE_DARK, cyberpunk.colorMode)
        assertEquals(FONT_SCALE_LARGE, cyberpunk.fontScale)

        // 赛博固定深色时尝试切浅色，不覆写用户已保存的明暗偏好
        val stillCyberpunk = cyberpunk.withColorMode(ThemeBridgeHelper.MODE_LIGHT)
        assertEquals(ThemeBridgeHelper.MODE_DARK, stillCyberpunk.colorMode)

        // 切回其他预设后恢复用户原先保存的深色偏好
        val backToSky = stillCyberpunk.withPreset(ThemeBridgeHelper.PRESET_M3_SKY)
        assertEquals(ThemeBridgeHelper.PRESET_M3_SKY, backToSky.preset)
        assertEquals(ThemeBridgeHelper.MODE_DARK, backToSky.colorMode)
    }

    @Test
    fun unknownPresetColorSchemeFallsBackToM3SkyPalette() {
        val scheme = buildGkdColorScheme("not-a-preset", false)
        assertEquals(Color(0xFF0B57D0), scheme.primary)
        assertEquals(Color(0xFFF7F9FC), scheme.background)
        assertNotNull(GKD_THEME_PRESETS.firstOrNull { it.id == ThemeBridgeHelper.PRESET_M3_SKY })
    }

    private fun assertScheme(
        preset: String,
        dark: Boolean,
        expected: PresetExpectation,
    ) {
        val scheme = buildGkdColorScheme(preset, dark)
        assertEquals("$preset/$dark background", Color(expected.background), scheme.background)
        assertEquals("$preset/$dark onBackground", Color(expected.text), scheme.onBackground)
        assertEquals("$preset/$dark onSurface", Color(expected.text), scheme.onSurface)
        assertEquals("$preset/$dark surfaceContainer", Color(expected.surface), scheme.surfaceContainer)
        assertEquals("$preset/$dark surfaceContainerHigh", Color(expected.surface2), scheme.surfaceContainerHigh)
        assertEquals("$preset/$dark surfaceVariant", Color(expected.nav), scheme.surfaceVariant)
        assertEquals("$preset/$dark primary", Color(expected.primary), scheme.primary)
        assertEquals("$preset/$dark onPrimary", Color(expected.onPrimary), scheme.onPrimary)
    }

    private data class PresetExpectation(
        val background: Long,
        val surface: Long,
        val surface2: Long,
        val nav: Long,
        val primary: Long,
        val onPrimary: Long,
        val text: Long,
    )
}
