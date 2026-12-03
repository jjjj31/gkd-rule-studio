package com.gkdrulebuilder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ThemeBridgeHelperTest {
    @Test
    public void parseHexColorSupportsShortStandardArgbAndRejectsInvalidValues() {
        assertEquals(0xFFF7F9FC, ThemeBridgeHelper.parseHexColorOrDefault("#f7f9fc", 0xFF000000));
        assertEquals(0xFFF7F9FC, ThemeBridgeHelper.parseHexColorOrDefault("  #F7F9FC ", 0xFF000000));
        assertEquals(0xFFAABBCC, ThemeBridgeHelper.parseHexColorOrDefault("#abc", 0xFF000000));
        assertEquals(0x80112233, ThemeBridgeHelper.parseHexColorOrDefault("#80112233", 0xFF000000));

        int fallback = 0xFF111318;
        assertEquals(fallback, ThemeBridgeHelper.parseHexColorOrDefault(null, fallback));
        assertEquals(fallback, ThemeBridgeHelper.parseHexColorOrDefault("", fallback));
        assertEquals(fallback, ThemeBridgeHelper.parseHexColorOrDefault("f7f9fc", fallback));
        assertEquals(fallback, ThemeBridgeHelper.parseHexColorOrDefault("#12", fallback));
        assertEquals(fallback, ThemeBridgeHelper.parseHexColorOrDefault("#12345", fallback));
        assertEquals(fallback, ThemeBridgeHelper.parseHexColorOrDefault("#1234567", fallback));
        assertEquals(fallback, ThemeBridgeHelper.parseHexColorOrDefault("#gggggg", fallback));
        assertEquals(fallback, ThemeBridgeHelper.parseHexColorOrDefault("#+12345", fallback));

        assertTrue(ThemeBridgeHelper.isValidHexColor("#1a73e8"));
        assertFalse(ThemeBridgeHelper.isValidHexColor("not-a-color"));
        assertEquals("#1a73e8", ThemeBridgeHelper.formatRgbHex(0x801A73E8));
    }

    @Test
    public void coldStartDefaultsToM3SkyFollowingSystem() {
        ThemeBridgeHelper.ColdStartAppearance light = ThemeBridgeHelper.resolveColdStartAppearance(
            "",
            "",
            false,
            "",
            "",
            ""
        );
        assertEquals("m3-sky", light.preset);
        assertEquals("#f7f9fc", light.surfaceBgHex);
        assertEquals("#f0f4f9", light.navBarBgHex);
        assertTrue(light.lightIcons);
        assertFalse(light.resolvedDark);
        assertEquals(0xFFF7F9FC, light.surfaceColor);
        assertEquals(0xFFF0F4F9, light.navBarColor);

        ThemeBridgeHelper.ColdStartAppearance dark = ThemeBridgeHelper.resolveColdStartAppearance(
            null,
            null,
            true,
            null,
            null,
            null
        );
        assertEquals("m3-sky", dark.preset);
        assertEquals("#111318", dark.surfaceBgHex);
        assertEquals("#181b21", dark.navBarBgHex);
        assertFalse(dark.lightIcons);
        assertTrue(dark.resolvedDark);
        assertEquals(0xFF111318, dark.surfaceColor);
        assertEquals(0xFF181B21, dark.navBarColor);
    }

    @Test
    public void coldStartCyberpunkAlwaysLocksDarkRegardlessOfModeOrSavedPrefs() {
        ThemeBridgeHelper.ColdStartAppearance appearance = ThemeBridgeHelper.resolveColdStartAppearance(
            "cyberpunk",
            "light",
            false,
            "#ffffff",
            "#ffffff",
            "1"
        );
        assertEquals("cyberpunk", appearance.preset);
        assertEquals("#070a10", appearance.surfaceBgHex);
        assertEquals("#0a0f17", appearance.navBarBgHex);
        assertFalse(appearance.lightIcons);
        assertTrue(appearance.resolvedDark);
    }

    @Test
    public void coldStartGooglePresetFallbacksMatchSpec() {
        ThemeBridgeHelper.ColdStartAppearance wsLight = ThemeBridgeHelper.resolveColdStartAppearance(
            "workspace", "light", true, "", "", ""
        );
        assertEquals("#f8f9fa", wsLight.surfaceBgHex);
        assertEquals("#ffffff", wsLight.navBarBgHex);
        assertTrue(wsLight.lightIcons);

        ThemeBridgeHelper.ColdStartAppearance wsDark = ThemeBridgeHelper.resolveColdStartAppearance(
            "workspace", "dark", false, "", "", ""
        );
        assertEquals("#17181a", wsDark.surfaceBgHex);
        assertEquals("#202124", wsDark.navBarBgHex);
        assertFalse(wsDark.lightIcons);

        ThemeBridgeHelper.ColdStartAppearance aiLight = ThemeBridgeHelper.resolveColdStartAppearance(
            "ai-studio", "light", true, "", "", ""
        );
        assertEquals("#fafafa", aiLight.surfaceBgHex);
        assertEquals("#ffffff", aiLight.navBarBgHex);
        assertTrue(aiLight.lightIcons);

        ThemeBridgeHelper.ColdStartAppearance aiDark = ThemeBridgeHelper.resolveColdStartAppearance(
            "ai-studio", "dark", false, "", "", ""
        );
        assertEquals("#131314", aiDark.surfaceBgHex);
        assertEquals("#17171a", aiDark.navBarBgHex);
        assertFalse(aiDark.lightIcons);

        ThemeBridgeHelper.ColdStartAppearance myLight = ThemeBridgeHelper.resolveColdStartAppearance(
            "material-you", "light", true, "", "", ""
        );
        assertEquals("#f4faf6", myLight.surfaceBgHex);
        assertEquals("#edf6f0", myLight.navBarBgHex);
        assertTrue(myLight.lightIcons);

        ThemeBridgeHelper.ColdStartAppearance myDark = ThemeBridgeHelper.resolveColdStartAppearance(
            "material-you", "dark", false, "", "", ""
        );
        assertEquals("#0f1512", myDark.surfaceBgHex);
        assertEquals("#151c19", myDark.navBarBgHex);
        assertFalse(myDark.lightIcons);
    }

    @Test
    public void coldStartUsesSavedColorsOnlyWhenPolarityMatchesAndHexIsValid() {
        // Matching light polarity in system mode -> keeps persisted wallpaper surface colors.
        ThemeBridgeHelper.ColdStartAppearance matched = ThemeBridgeHelper.resolveColdStartAppearance(
            "material-you",
            "system",
            false,
            "#FEF7FF",
            "#F3EDF7",
            "1"
        );
        assertEquals("#fef7ff", matched.surfaceBgHex);
        assertEquals("#f3edf7", matched.navBarBgHex);
        assertTrue(matched.lightIcons);

        // System toggled to dark while app was closed (savedLightIcons="1" != !isSystemDark) -> uses dark fallback.
        ThemeBridgeHelper.ColdStartAppearance staleSystemFlipped = ThemeBridgeHelper.resolveColdStartAppearance(
            "material-you",
            "system",
            true,
            "#fef7ff",
            "#f3edf7",
            "1"
        );
        assertEquals("#0f1512", staleSystemFlipped.surfaceBgHex);
        assertEquals("#151c19", staleSystemFlipped.navBarBgHex);
        assertFalse(staleSystemFlipped.lightIcons);

        // Invalid saved hex falls back safely even when polarity matches.
        ThemeBridgeHelper.ColdStartAppearance invalidSavedHex = ThemeBridgeHelper.resolveColdStartAppearance(
            "workspace",
            "light",
            false,
            "bad-hex",
            "#ffffff",
            "1"
        );
        assertEquals("#f8f9fa", invalidSavedHex.surfaceBgHex);
        assertEquals("#ffffff", invalidSavedHex.navBarBgHex);
        assertTrue(invalidSavedHex.lightIcons);
    }

    @Test
    public void systemBarVisibilityPreservesLayoutFlagsAndAppliesApiLevelRules() {
        int layoutFlags = ThemeBridgeHelper.FLAG_LAYOUT_STABLE | ThemeBridgeHelper.FLAG_LAYOUT_FULLSCREEN;

        // API 24: light status bar supported, light nav bar not applied.
        int api24Light = ThemeBridgeHelper.computeLegacySystemUiVisibility(0, 24, true, true);
        assertEquals(layoutFlags | ThemeBridgeHelper.FLAG_LIGHT_STATUS_BAR, api24Light);

        // API 29: both light status and light nav supported; toggling false clears them while keeping layout flags.
        int api29Light = ThemeBridgeHelper.computeLegacySystemUiVisibility(0, 29, true, true);
        assertEquals(
            layoutFlags | ThemeBridgeHelper.FLAG_LIGHT_STATUS_BAR | ThemeBridgeHelper.FLAG_LIGHT_NAVIGATION_BAR,
            api29Light
        );

        int api29Mixed = ThemeBridgeHelper.computeLegacySystemUiVisibility(api29Light, 29, false, true);
        assertEquals(layoutFlags | ThemeBridgeHelper.FLAG_LIGHT_NAVIGATION_BAR, api29Mixed);

        int api29Dark = ThemeBridgeHelper.computeLegacySystemUiVisibility(api29Light, 29, false, false);
        assertEquals(layoutFlags, api29Dark);

        // API 30+ WindowInsetsController appearance mask.
        int statusBit = 1 << 3;
        int navBit = 1 << 4;
        assertEquals(statusBit | navBit, ThemeBridgeHelper.computeInsetsAppearance(true, true, statusBit, navBit));
        assertEquals(statusBit, ThemeBridgeHelper.computeInsetsAppearance(true, false, statusBit, navBit));
        assertEquals(0, ThemeBridgeHelper.computeInsetsAppearance(false, false, statusBit, navBit));
    }

    @Test
    public void dynamicColorsAndNativeThemePayloadFormatMatchesBridgeContract() {
        String dynamicJson = ThemeBridgeHelper.buildDynamicColorsJson(
            0xFFD3E3FD,
            0xFFA8C7FA,
            0xFF1B6EF3,
            0xFF0B57D0,
            0xFF0842A0,
            0xFF062E6F,
            0xFFFCFCFF,
            0xFFF0F4F9,
            0xFFE3E8EF,
            0xFF202124,
            0xFF111318
        );
        assertEquals(
            "{\"supported\":true,"
                + "\"accent1_100\":\"#d3e3fd\","
                + "\"accent1_200\":\"#a8c7fa\","
                + "\"accent1_600\":\"#1b6ef3\","
                + "\"accent1_700\":\"#0b57d0\","
                + "\"accent1_800\":\"#0842a0\","
                + "\"accent1_900\":\"#062e6f\","
                + "\"neutral1_10\":\"#fcfcff\","
                + "\"neutral1_50\":\"#f0f4f9\","
                + "\"neutral1_100\":\"#e3e8ef\","
                + "\"neutral1_800\":\"#202124\","
                + "\"neutral1_900\":\"#111318\"}",
            dynamicJson
        );

        assertEquals(
            "{\"isSystemDark\":true,\"dynamicColors\":" + dynamicJson + "}",
            ThemeBridgeHelper.buildNativeThemeChangedPayload(true, dynamicJson)
        );
        assertEquals(
            "{\"isSystemDark\":false,\"dynamicColors\":null}",
            ThemeBridgeHelper.buildNativeThemeChangedPayload(false, "")
        );
        assertEquals(
            "{\"isSystemDark\":false,\"dynamicColors\":null}",
            ThemeBridgeHelper.buildNativeThemeChangedPayload(false, null)
        );
    }
}
