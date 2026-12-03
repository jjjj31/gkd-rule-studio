package com.gkdrulebuilder.android;

import java.util.Locale;

/**
 * Pure Java helpers for Android native theme bridging, hex parsing,
 * cold-start appearance resolution, and system-bar appearance decisions.
 *
 * Kept free of android.* dependencies so JUnit 4 tests run directly on the JVM.
 */
public final class ThemeBridgeHelper {
    public static final String PREF_FILE_NAME = "gkd_ui_prefs";

    public static final String KEY_PRESET = "gkd_appearance_preset";
    public static final String KEY_MODE = "gkd_appearance_mode";
    public static final String KEY_FONT = "gkd_appearance_font";
    public static final String KEY_SURFACE_BG = "gkd_appearance_surface_bg";
    public static final String KEY_NAV_BG = "gkd_appearance_nav_bg";
    public static final String KEY_LIGHT_ICONS = "gkd_appearance_light_icons";

    public static final String PRESET_M3_SKY = "m3-sky";
    public static final String PRESET_WORKSPACE = "workspace";
    public static final String PRESET_AI_STUDIO = "ai-studio";
    public static final String PRESET_MATERIAL_YOU = "material-you";
    public static final String PRESET_CYBERPUNK = "cyberpunk";

    public static final String MODE_SYSTEM = "system";
    public static final String MODE_LIGHT = "light";
    public static final String MODE_DARK = "dark";

    static final int FLAG_LAYOUT_STABLE = 0x00000100;
    static final int FLAG_LAYOUT_FULLSCREEN = 0x00000400;
    static final int FLAG_LIGHT_STATUS_BAR = 0x00002000;
    static final int FLAG_LIGHT_NAVIGATION_BAR = 0x00000010;

    private ThemeBridgeHelper() {}

    public static final class ColdStartAppearance {
        public final String preset;
        public final String surfaceBgHex;
        public final String navBarBgHex;
        public final boolean lightIcons;
        public final int surfaceColor;
        public final int navBarColor;
        public final boolean resolvedDark;

        ColdStartAppearance(
            String preset,
            String surfaceBgHex,
            String navBarBgHex,
            boolean lightIcons,
            int surfaceColor,
            int navBarColor,
            boolean resolvedDark
        ) {
            this.preset = preset;
            this.surfaceBgHex = surfaceBgHex;
            this.navBarBgHex = navBarBgHex;
            this.lightIcons = lightIcons;
            this.surfaceColor = surfaceColor;
            this.navBarColor = navBarColor;
            this.resolvedDark = resolvedDark;
        }
    }

    public static String normalizePreset(String preset) {
        if (preset == null) return PRESET_M3_SKY;
        String trimmed = preset.trim().toLowerCase(Locale.ROOT);
        switch (trimmed) {
            case PRESET_M3_SKY:
            case PRESET_WORKSPACE:
            case PRESET_AI_STUDIO:
            case PRESET_MATERIAL_YOU:
            case PRESET_CYBERPUNK:
                return trimmed;
            default:
                return PRESET_M3_SKY;
        }
    }

    public static String normalizeModePref(String modePref) {
        if (modePref == null) return MODE_SYSTEM;
        String trimmed = modePref.trim().toLowerCase(Locale.ROOT);
        switch (trimmed) {
            case MODE_LIGHT:
            case MODE_DARK:
            case MODE_SYSTEM:
                return trimmed;
            default:
                return MODE_SYSTEM;
        }
    }

    public static int defaultSurfaceColor(boolean isDark) {
        return parseHexColorOrDefault(isDark ? "#111318" : "#f7f9fc", isDark ? 0xFF111318 : 0xFFF7F9FC);
    }

    public static int defaultNavColor(boolean isDark) {
        return parseHexColorOrDefault(isDark ? "#181b21" : "#f0f4f9", isDark ? 0xFF181B21 : 0xFFF0F4F9);
    }

    /**
     * Parses #RGB, #RRGGBB, or #AARRGGBB hex colors safely, falling back to defaultColor.
     */
    public static int parseHexColorOrDefault(String hex, int defaultColor) {
        Integer parsed = tryParseHexColor(hex);
        return parsed != null ? parsed : defaultColor;
    }

    public static boolean isValidHexColor(String hex) {
        return tryParseHexColor(hex) != null;
    }

    public static String formatRgbHex(int color) {
        return String.format(Locale.US, "#%06x", color & 0x00ffffff);
    }

    /**
     * Resolves initial container, WebView, and system bar colors before WebView loads.
     */
    public static ColdStartAppearance resolveColdStartAppearance(
        String preset,
        String modePref,
        boolean isSystemDark,
        String savedSurfaceBg,
        String savedNavBg,
        String savedLightIcons
    ) {
        String normalizedPreset = normalizePreset(preset);
        if (PRESET_CYBERPUNK.equals(normalizedPreset)) {
            int surfaceColor = parseHexColorOrDefault("#070a10", 0xFF070A10);
            int navColor = parseHexColorOrDefault("#0a0f17", 0xFF0A0F17);
            return new ColdStartAppearance(
                PRESET_CYBERPUNK,
                "#070a10",
                "#0a0f17",
                false,
                surfaceColor,
                navColor,
                true
            );
        }

        String normalizedMode = normalizeModePref(modePref);
        boolean resolvedDark;
        if (MODE_DARK.equals(normalizedMode)) {
            resolvedDark = true;
        } else if (MODE_LIGHT.equals(normalizedMode)) {
            resolvedDark = false;
        } else {
            resolvedDark = isSystemDark;
        }

        boolean expectedLightIcons = !resolvedDark;
        String fallbackSurfaceHex = fallbackSurfaceHex(normalizedPreset, resolvedDark);
        String fallbackNavHex = fallbackNavHex(normalizedPreset, resolvedDark);

        Boolean parsedSavedLightIcons = parseOptionalBoolPref(savedLightIcons);
        boolean canUseSaved = parsedSavedLightIcons != null
            && parsedSavedLightIcons.booleanValue() == expectedLightIcons;

        String surfaceHex = fallbackSurfaceHex;
        String navHex = fallbackNavHex;
        if (canUseSaved) {
            Integer parsedSurface = tryParseHexColor(savedSurfaceBg);
            if (parsedSurface != null) {
                surfaceHex = formatRgbHex(parsedSurface);
            }
            Integer parsedNav = tryParseHexColor(savedNavBg);
            if (parsedNav != null) {
                navHex = formatRgbHex(parsedNav);
            }
        }

        int surfaceColor = parseHexColorOrDefault(
            surfaceHex,
            defaultSurfaceColor(resolvedDark)
        );
        int navColor = parseHexColorOrDefault(
            navHex,
            defaultNavColor(resolvedDark)
        );

        return new ColdStartAppearance(
            normalizedPreset,
            surfaceHex,
            navHex,
            expectedLightIcons,
            surfaceColor,
            navColor,
            resolvedDark
        );
    }

    public static int computeLegacySystemUiVisibility(
        int currentFlags,
        int sdkInt,
        boolean lightStatusIcons,
        boolean lightNavIcons
    ) {
        return computeSystemUiVisibility(
            currentFlags,
            sdkInt,
            lightStatusIcons,
            lightNavIcons,
            FLAG_LAYOUT_STABLE | FLAG_LAYOUT_FULLSCREEN,
            FLAG_LIGHT_STATUS_BAR,
            FLAG_LIGHT_NAVIGATION_BAR
        );
    }

    public static int computeSystemUiVisibility(
        int currentFlags,
        int sdkInt,
        boolean lightStatusIcons,
        boolean lightNavIcons,
        int requiredLayoutFlags,
        int lightStatusFlag,
        int lightNavFlag
    ) {
        int flags = currentFlags | requiredLayoutFlags;
        if (sdkInt >= 23) {
            if (lightStatusIcons) {
                flags |= lightStatusFlag;
            } else {
                flags &= ~lightStatusFlag;
            }
        }
        if (sdkInt >= 26) {
            if (lightNavIcons) {
                flags |= lightNavFlag;
            } else {
                flags &= ~lightNavFlag;
            }
        }
        return flags;
    }

    public static int computeInsetsAppearance(
        boolean lightStatusIcons,
        boolean lightNavIcons,
        int lightStatusAppearance,
        int lightNavAppearance
    ) {
        int appearance = 0;
        if (lightStatusIcons) {
            appearance |= lightStatusAppearance;
        }
        if (lightNavIcons) {
            appearance |= lightNavAppearance;
        }
        return appearance;
    }

    public static String buildDynamicColorsJson(
        int accent1_100,
        int accent1_200,
        int accent1_600,
        int accent1_700,
        int accent1_800,
        int accent1_900,
        int neutral1_10,
        int neutral1_50,
        int neutral1_100,
        int neutral1_800,
        int neutral1_900
    ) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"supported\":true");
        appendHexField(sb, "accent1_100", accent1_100);
        appendHexField(sb, "accent1_200", accent1_200);
        appendHexField(sb, "accent1_600", accent1_600);
        appendHexField(sb, "accent1_700", accent1_700);
        appendHexField(sb, "accent1_800", accent1_800);
        appendHexField(sb, "accent1_900", accent1_900);
        appendHexField(sb, "neutral1_10", neutral1_10);
        appendHexField(sb, "neutral1_50", neutral1_50);
        appendHexField(sb, "neutral1_100", neutral1_100);
        appendHexField(sb, "neutral1_800", neutral1_800);
        appendHexField(sb, "neutral1_900", neutral1_900);
        sb.append('}');
        return sb.toString();
    }

    public static String buildNativeThemeChangedPayload(
        boolean isSystemDark,
        String dynamicColorsJson
    ) {
        String dynamicField = "null";
        if (dynamicColorsJson != null) {
            String trimmed = dynamicColorsJson.trim();
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                dynamicField = trimmed;
            }
        }
        return "{\"isSystemDark\":" + isSystemDark + ",\"dynamicColors\":" + dynamicField + "}";
    }

    private static void appendHexField(StringBuilder sb, String key, int color) {
        sb.append(",\"").append(key).append("\":\"").append(formatRgbHex(color)).append('"');
    }

    private static String fallbackSurfaceHex(String preset, boolean dark) {
        switch (preset) {
            case PRESET_WORKSPACE:
                return dark ? "#17181a" : "#f8f9fa";
            case PRESET_AI_STUDIO:
                return dark ? "#131314" : "#fafafa";
            case PRESET_MATERIAL_YOU:
                return dark ? "#0f1512" : "#f4faf6";
            case PRESET_CYBERPUNK:
                return "#070a10";
            case PRESET_M3_SKY:
            default:
                return dark ? "#111318" : "#f7f9fc";
        }
    }

    private static String fallbackNavHex(String preset, boolean dark) {
        switch (preset) {
            case PRESET_WORKSPACE:
                return dark ? "#202124" : "#ffffff";
            case PRESET_AI_STUDIO:
                return dark ? "#17171a" : "#ffffff";
            case PRESET_MATERIAL_YOU:
                return dark ? "#151c19" : "#edf6f0";
            case PRESET_CYBERPUNK:
                return "#0a0f17";
            case PRESET_M3_SKY:
            default:
                return dark ? "#181b21" : "#f0f4f9";
        }
    }

    private static Boolean parseOptionalBoolPref(String value) {
        if (value == null) return null;
        String trimmed = value.trim().toLowerCase(Locale.ROOT);
        if ("1".equals(trimmed) || "true".equals(trimmed)) {
            return Boolean.TRUE;
        }
        if ("0".equals(trimmed) || "false".equals(trimmed)) {
            return Boolean.FALSE;
        }
        return null;
    }

    private static Integer tryParseHexColor(String hex) {
        if (hex == null) return null;
        String trimmed = hex.trim();
        if (!trimmed.startsWith("#")) return null;
        String body = trimmed.substring(1);
        int len = body.length();
        if (len != 3 && len != 6 && len != 8) return null;
        for (int i = 0; i < len; i++) {
            if (!isHexDigit(body.charAt(i))) return null;
        }
        if (len == 3) {
            int r = Character.digit(body.charAt(0), 16);
            int g = Character.digit(body.charAt(1), 16);
            int b = Character.digit(body.charAt(2), 16);
            int rgb = ((r << 4 | r) << 16) | ((g << 4 | g) << 8) | (b << 4 | b);
            return 0xFF000000 | rgb;
        }
        long parsed = Long.parseLong(body, 16);
        if (len == 6) {
            return (int) (0xFF000000L | parsed);
        }
        return (int) parsed;
    }

    private static boolean isHexDigit(char c) {
        return (c >= '0' && c <= '9')
            || (c >= 'a' && c <= 'f')
            || (c >= 'A' && c <= 'F');
    }
}
