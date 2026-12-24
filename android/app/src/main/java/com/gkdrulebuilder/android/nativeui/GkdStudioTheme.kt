package com.gkdrulebuilder.android.nativeui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.view.View
import android.view.WindowInsetsController
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import com.gkdrulebuilder.android.ThemeBridgeHelper
import com.gkdrulebuilder.android.nativeui.design.LocalGkdTokens
import com.gkdrulebuilder.android.nativeui.design.resolveGkdDesignTokens
import java.util.Locale

const val FONT_SCALE_STANDARD = "standard"
const val FONT_SCALE_LARGE = "large"
const val STANDARD_FONT_SCALE = 1.0f
const val LARGE_FONT_SCALE = 1.12f

/** 与网页端 `THEME_PRESETS` 一一对应的五套视觉预设。 */
data class GkdThemePresetMeta(
    val id: String,
    val name: String,
    val subtitle: String,
    val swatchArgb: Long,
    val darkOnly: Boolean = false,
)

val GKD_THEME_PRESETS: List<GkdThemePresetMeta> = listOf(
    GkdThemePresetMeta(
        id = ThemeBridgeHelper.PRESET_M3_SKY,
        name = "Material 3 晴空",
        subtitle = "Pixel / Gemini 柔和色阶",
        swatchArgb = 0xFF0B57D0,
    ),
    GkdThemePresetMeta(
        id = ThemeBridgeHelper.PRESET_WORKSPACE,
        name = "Google Workspace",
        subtitle = "1px 细描边 · 高密度工具",
        swatchArgb = 0xFF1A73E8,
    ),
    GkdThemePresetMeta(
        id = ThemeBridgeHelper.PRESET_AI_STUDIO,
        name = "Google AI Studio",
        subtitle = "极简中性灰 · 代码优先",
        swatchArgb = 0xFF2C2F35,
    ),
    GkdThemePresetMeta(
        id = ThemeBridgeHelper.PRESET_MATERIAL_YOU,
        name = "Material You 动态色",
        subtitle = "Android 12+ 壁纸随动",
        swatchArgb = 0xFF256A4D,
    ),
    GkdThemePresetMeta(
        id = ThemeBridgeHelper.PRESET_CYBERPUNK,
        name = "经典赛博",
        subtitle = "原版青光斜切角 · 固定深色",
        swatchArgb = 0xFF00F0FF,
        darkOnly = true,
    ),
)

fun themePresetName(preset: String?): String {
    val normalized = ThemeBridgeHelper.normalizePreset(preset)
    return GKD_THEME_PRESETS.firstOrNull { it.id == normalized }?.name ?: "Material 3 晴空"
}

/** 双壳共享的 `gkd_ui_prefs` 键名（与网页端 `appearance.ts` / `nativePrefs.ts` 完全一致）。 */
object GkdThemePrefs {
    val FILE_NAME: String = ThemeBridgeHelper.PREF_FILE_NAME
    val KEY_PRESET: String = ThemeBridgeHelper.KEY_PRESET
    val KEY_MODE: String = ThemeBridgeHelper.KEY_MODE
    val KEY_FONT: String = ThemeBridgeHelper.KEY_FONT
    val KEY_SURFACE_BG: String = ThemeBridgeHelper.KEY_SURFACE_BG
    val KEY_NAV_BG: String = ThemeBridgeHelper.KEY_NAV_BG
    val KEY_LIGHT_ICONS: String = ThemeBridgeHelper.KEY_LIGHT_ICONS
    const val KEY_DEVICE_URL = "gkd-rule-builder-device-url"
    const val KEY_SNAPSHOT_NAMES = "gkd-rule-studio-snapshot-names"
}

/** 纯 Kotlin 外观偏好状态，`colorMode` 始终保留用户选择（赛博预设不会改写它）。 */
data class GkdAppearanceState(
    val preset: String = ThemeBridgeHelper.PRESET_M3_SKY,
    val colorMode: String = ThemeBridgeHelper.MODE_SYSTEM,
    val fontScale: String = FONT_SCALE_STANDARD,
)

fun normalizeFontScale(fontPref: String?): String {
    val trimmed = fontPref?.trim()?.lowercase(Locale.ROOT)
    return if (trimmed == FONT_SCALE_LARGE) FONT_SCALE_LARGE else FONT_SCALE_STANDARD
}

fun fontScaleValueFor(fontScale: String?): Float =
    if (normalizeFontScale(fontScale) == FONT_SCALE_LARGE) LARGE_FONT_SCALE else STANDARD_FONT_SCALE

fun parseAppearanceState(
    presetPref: String?,
    modePref: String?,
    fontPref: String?,
): GkdAppearanceState = GkdAppearanceState(
    preset = ThemeBridgeHelper.normalizePreset(presetPref),
    colorMode = ThemeBridgeHelper.normalizeModePref(modePref),
    fontScale = normalizeFontScale(fontPref),
)

fun GkdAppearanceState.withPreset(preset: String): GkdAppearanceState =
    copy(preset = ThemeBridgeHelper.normalizePreset(preset))

/** 经典赛博锁定深色：忽略明暗切换，同时保护用户原本保存的明暗偏好。 */
fun GkdAppearanceState.withColorMode(mode: String): GkdAppearanceState {
    if (preset == ThemeBridgeHelper.PRESET_CYBERPUNK) return this
    return copy(colorMode = ThemeBridgeHelper.normalizeModePref(mode))
}

fun GkdAppearanceState.withFontScale(fontScale: String): GkdAppearanceState =
    copy(fontScale = normalizeFontScale(fontScale))

/**
 * 原生主题解析状态。
 * 直接复用现有 Java 桥接工具 [ThemeBridgeHelper]，确保 Compose 与现有 WebView 壳共用同一套预设与明暗回落规则。
 */
data class GkdNativeThemeState(
    val preset: String,
    val resolvedDark: Boolean,
    val surfaceColorArgb: Int,
    val navBarColorArgb: Int,
    val lightIcons: Boolean,
    val fontScale: String = FONT_SCALE_STANDARD,
) {
    val fontScaleValue: Float
        get() = fontScaleValueFor(fontScale)
}

fun resolveNativeThemeState(
    presetPref: String?,
    modePref: String?,
    systemDark: Boolean,
    savedSurfaceBg: String? = null,
    savedNavBg: String? = null,
    savedLightIcons: String? = null,
    fontPref: String? = null,
): GkdNativeThemeState {
    val resolved = ThemeBridgeHelper.resolveColdStartAppearance(
        presetPref,
        modePref,
        systemDark,
        savedSurfaceBg,
        savedNavBg,
        savedLightIcons,
    )
    return GkdNativeThemeState(
        preset = resolved.preset,
        resolvedDark = resolved.resolvedDark,
        surfaceColorArgb = resolved.surfaceColor,
        navBarColorArgb = resolved.navBarColor,
        lightIcons = resolved.lightIcons,
        fontScale = normalizeFontScale(fontPref),
    )
}

fun isSystemDarkContext(context: Context): Boolean =
    (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES

fun loadAppearanceStateFromPrefs(context: Context): GkdAppearanceState {
    val prefs = context.getSharedPreferences(ThemeBridgeHelper.PREF_FILE_NAME, Context.MODE_PRIVATE)
    return parseAppearanceState(
        presetPref = prefs.getString(ThemeBridgeHelper.KEY_PRESET, null),
        modePref = prefs.getString(ThemeBridgeHelper.KEY_MODE, null),
        fontPref = prefs.getString(ThemeBridgeHelper.KEY_FONT, null),
    )
}

fun resolveThemeStateFromPrefs(
    context: Context,
    appearance: GkdAppearanceState,
    systemDark: Boolean = isSystemDarkContext(context),
): GkdNativeThemeState {
    val prefs = context.getSharedPreferences(ThemeBridgeHelper.PREF_FILE_NAME, Context.MODE_PRIVATE)
    return resolveNativeThemeState(
        presetPref = appearance.preset,
        modePref = appearance.colorMode,
        systemDark = systemDark,
        savedSurfaceBg = prefs.getString(ThemeBridgeHelper.KEY_SURFACE_BG, null),
        savedNavBg = prefs.getString(ThemeBridgeHelper.KEY_NAV_BG, null),
        savedLightIcons = prefs.getString(ThemeBridgeHelper.KEY_LIGHT_ICONS, null),
        fontPref = appearance.fontScale,
    )
}

/**
 * 把 Compose 外观写回与 WebView 相同的 `gkd_ui_prefs` 键，双壳互相即时可见。
 */
fun saveAppearanceToPrefs(
    context: Context,
    appearance: GkdAppearanceState,
    systemDark: Boolean = isSystemDarkContext(context),
): GkdNativeThemeState {
    val resolved = resolveNativeThemeState(
        presetPref = appearance.preset,
        modePref = appearance.colorMode,
        systemDark = systemDark,
        fontPref = appearance.fontScale,
    )
    val prefs = context.getSharedPreferences(ThemeBridgeHelper.PREF_FILE_NAME, Context.MODE_PRIVATE)
    prefs.edit()
        .putString(ThemeBridgeHelper.KEY_PRESET, resolved.preset)
        .putString(ThemeBridgeHelper.KEY_MODE, appearance.colorMode)
        .putString(ThemeBridgeHelper.KEY_FONT, appearance.fontScale)
        .putString(ThemeBridgeHelper.KEY_SURFACE_BG, ThemeBridgeHelper.formatRgbHex(resolved.surfaceColorArgb))
        .putString(ThemeBridgeHelper.KEY_NAV_BG, ThemeBridgeHelper.formatRgbHex(resolved.navBarColorArgb))
        .putString(ThemeBridgeHelper.KEY_LIGHT_ICONS, if (resolved.lightIcons) "1" else "0")
        .apply()
    return resolved
}

/** 五套预设的颜色 Token 表（对齐 `src/styles/tokens.css` 的浅/深色值）。 */
data class GkdPresetPalette(
    val background: Long,
    val surface: Long,
    val surface2: Long,
    val surface3: Long,
    val navBackground: Long,
    val navIndicator: Long,
    val navIndicatorFg: Long,
    val text: Long,
    val textSecondary: Long,
    val muted: Long,
    val primary: Long,
    val onPrimary: Long,
    val primarySoft: Long,
    val onPrimarySoft: Long,
    val success: Long,
    val successSoft: Long,
    val warn: Long,
    val warnSoft: Long,
    val danger: Long,
    val dangerSoft: Long,
    val outline: Long,
    val outlineVariant: Long,
)

fun staticPalette(preset: String?, dark: Boolean): GkdPresetPalette {
    val normalized = ThemeBridgeHelper.normalizePreset(preset)
    if (normalized == ThemeBridgeHelper.PRESET_CYBERPUNK) return CYBERPUNK_PALETTE
    return when (normalized) {
        ThemeBridgeHelper.PRESET_WORKSPACE -> if (dark) WORKSPACE_DARK else WORKSPACE_LIGHT
        ThemeBridgeHelper.PRESET_AI_STUDIO -> if (dark) AI_STUDIO_DARK else AI_STUDIO_LIGHT
        ThemeBridgeHelper.PRESET_MATERIAL_YOU -> if (dark) MATERIAL_YOU_DARK else MATERIAL_YOU_LIGHT
        else -> if (dark) M3_SKY_DARK else M3_SKY_LIGHT
    }
}

fun buildGkdColorScheme(
    preset: String?,
    resolvedDark: Boolean,
    backgroundOverrideArgb: Int? = null,
    navOverrideArgb: Int? = null,
): ColorScheme {
    val normalized = ThemeBridgeHelper.normalizePreset(preset)
    val dark = resolvedDark || normalized == ThemeBridgeHelper.PRESET_CYBERPUNK
    val palette = staticPalette(normalized, dark)
    val background = Color(backgroundOverrideArgb ?: palette.background.toInt())
    val surfaceContainer = Color(palette.surface)
    val surfaceVariant = Color(navOverrideArgb ?: palette.navBackground.toInt())
    val onError = if (dark) Color(palette.background) else Color(0xFFFFFFFF)
    return if (dark) {
        darkColorScheme(
            primary = Color(palette.primary),
            onPrimary = Color(palette.onPrimary),
            primaryContainer = Color(palette.primarySoft),
            onPrimaryContainer = Color(palette.onPrimarySoft),
            inversePrimary = Color(palette.navIndicatorFg),
            secondary = Color(palette.primarySoft),
            onSecondary = Color(palette.onPrimarySoft),
            secondaryContainer = Color(palette.primarySoft),
            onSecondaryContainer = Color(palette.onPrimarySoft),
            tertiary = Color(palette.success),
            onTertiary = Color(palette.background),
            tertiaryContainer = Color(palette.successSoft),
            onTertiaryContainer = Color(palette.success),
            background = background,
            onBackground = Color(palette.text),
            surface = background,
            onSurface = Color(palette.text),
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = Color(palette.textSecondary),
            surfaceTint = Color(palette.primary),
            inverseSurface = Color(palette.text),
            inverseOnSurface = Color(palette.background),
            error = Color(palette.danger),
            onError = onError,
            errorContainer = Color(palette.dangerSoft),
            onErrorContainer = Color(palette.danger),
            outline = Color(palette.outline),
            outlineVariant = Color(palette.outlineVariant),
            scrim = Color(0xFF000000),
            surfaceBright = surfaceContainer,
            surfaceContainer = surfaceContainer,
            surfaceContainerLowest = surfaceContainer,
            surfaceContainerLow = surfaceContainer,
            surfaceContainerHigh = Color(palette.surface2),
            surfaceContainerHighest = Color(palette.surface3),
            surfaceDim = background,
        )
    } else {
        lightColorScheme(
            primary = Color(palette.primary),
            onPrimary = Color(palette.onPrimary),
            primaryContainer = Color(palette.primarySoft),
            onPrimaryContainer = Color(palette.onPrimarySoft),
            inversePrimary = Color(palette.navIndicatorFg),
            secondary = Color(palette.primarySoft),
            onSecondary = Color(palette.onPrimarySoft),
            secondaryContainer = Color(palette.primarySoft),
            onSecondaryContainer = Color(palette.onPrimarySoft),
            tertiary = Color(palette.success),
            onTertiary = Color(palette.background),
            tertiaryContainer = Color(palette.successSoft),
            onTertiaryContainer = Color(palette.success),
            background = background,
            onBackground = Color(palette.text),
            surface = background,
            onSurface = Color(palette.text),
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = Color(palette.textSecondary),
            surfaceTint = Color(palette.primary),
            inverseSurface = Color(palette.text),
            inverseOnSurface = Color(palette.background),
            error = Color(palette.danger),
            onError = onError,
            errorContainer = Color(palette.dangerSoft),
            onErrorContainer = Color(palette.danger),
            outline = Color(palette.outline),
            outlineVariant = Color(palette.outlineVariant),
            scrim = Color(0xFF000000),
            surfaceBright = surfaceContainer,
            surfaceContainer = surfaceContainer,
            surfaceContainerLowest = surfaceContainer,
            surfaceContainerLow = surfaceContainer,
            surfaceContainerHigh = Color(palette.surface2),
            surfaceContainerHighest = Color(palette.surface3),
            surfaceDim = background,
        )
    }
}

fun buildStaticColorScheme(state: GkdNativeThemeState): ColorScheme =
    buildGkdColorScheme(
        preset = state.preset,
        resolvedDark = state.resolvedDark,
        backgroundOverrideArgb = state.surfaceColorArgb,
        navOverrideArgb = state.navBarColorArgb,
    )

@Composable
fun GkdStudioTheme(
    themeState: GkdNativeThemeState,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val dynamicScheme = if (
        themeState.preset == ThemeBridgeHelper.PRESET_MATERIAL_YOU &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    ) {
        if (themeState.resolvedDark) {
            dynamicDarkColorScheme(context)
        } else {
            dynamicLightColorScheme(context)
        }
    } else {
        null
    }
    val colorScheme = dynamicScheme ?: buildStaticColorScheme(themeState)
    val tokens = resolveGkdDesignTokens(
        preset = themeState.preset,
        dark = themeState.resolvedDark,
        dynamicScheme = dynamicScheme,
    )
    val typography = if (tokens.isCyberpunk) {
        val base = Typography()
        base.copy(
            displayLarge = base.displayLarge.copy(fontFamily = FontFamily.Monospace),
            displayMedium = base.displayMedium.copy(fontFamily = FontFamily.Monospace),
            displaySmall = base.displaySmall.copy(fontFamily = FontFamily.Monospace),
            headlineLarge = base.headlineLarge.copy(fontFamily = FontFamily.Monospace),
            headlineMedium = base.headlineMedium.copy(fontFamily = FontFamily.Monospace),
            headlineSmall = base.headlineSmall.copy(fontFamily = FontFamily.Monospace),
            titleLarge = base.titleLarge.copy(fontFamily = FontFamily.Monospace),
            titleMedium = base.titleMedium.copy(fontFamily = FontFamily.Monospace),
            titleSmall = base.titleSmall.copy(fontFamily = FontFamily.Monospace),
            bodyLarge = base.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            bodyMedium = base.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            bodySmall = base.bodySmall.copy(fontFamily = FontFamily.Monospace),
            labelLarge = base.labelLarge.copy(fontFamily = FontFamily.Monospace),
            labelMedium = base.labelMedium.copy(fontFamily = FontFamily.Monospace),
            labelSmall = base.labelSmall.copy(fontFamily = FontFamily.Monospace),
        )
    } else {
        MaterialTheme.typography
    }

    SyncSystemBarAppearance(lightBars = themeState.lightIcons)

    val density = LocalDensity.current
    val scaledDensity = Density(density.density, fontScaleValueFor(themeState.fontScale))
    CompositionLocalProvider(
        LocalDensity provides scaledDensity,
        LocalGkdTokens provides tokens,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content,
        )
    }
}

@Suppress("DEPRECATION")
@Composable
private fun SyncSystemBarAppearance(lightBars: Boolean) {
    val view = LocalView.current
    val context = LocalContext.current
    SideEffect {
        val activity = context as? Activity ?: return@SideEffect
        val window = activity.window ?: return@SideEffect
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val controller = window.insetsController ?: return@SideEffect
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            controller.setSystemBarsAppearance(if (lightBars) mask else 0, mask)
        } else {
            val currentFlags = view.systemUiVisibility
            val nextFlags = ThemeBridgeHelper.computeSystemUiVisibility(
                currentFlags,
                Build.VERSION.SDK_INT,
                lightBars,
                lightBars,
                0,
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR,
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR,
            )
            view.systemUiVisibility = nextFlags
        }
    }
}

private val M3_SKY_LIGHT = GkdPresetPalette(
    background = 0xFFF7F9FC,
    surface = 0xFFFFFFFF,
    surface2 = 0xFFEDF2FA,
    surface3 = 0xFFE1E9F5,
    navBackground = 0xFFF0F4F9,
    navIndicator = 0xFFC2E7FF,
    navIndicatorFg = 0xFF001D35,
    text = 0xFF1F1F1F,
    textSecondary = 0xFF444746,
    muted = 0xFF747775,
    primary = 0xFF0B57D0,
    onPrimary = 0xFFFFFFFF,
    primarySoft = 0xFFD3E3FD,
    onPrimarySoft = 0xFF041E49,
    success = 0xFF146C2E,
    successSoft = 0xFFE6F4EA,
    warn = 0xFFB06000,
    warnSoft = 0xFFFEF7E0,
    danger = 0xFFB3261E,
    dangerSoft = 0xFFFCE8E6,
    outline = 0xFF747775,
    outlineVariant = 0xFFC4C7C5,
)

private val M3_SKY_DARK = GkdPresetPalette(
    background = 0xFF111318,
    surface = 0xFF1B1E24,
    surface2 = 0xFF242933,
    surface3 = 0xFF2D3340,
    navBackground = 0xFF181B21,
    navIndicator = 0xFF004A77,
    navIndicatorFg = 0xFFC2E7FF,
    text = 0xFFE3E3E3,
    textSecondary = 0xFFC4C7C5,
    muted = 0xFF8E918F,
    primary = 0xFFA8C7FA,
    onPrimary = 0xFF062E6F,
    primarySoft = 0xFF0842A0,
    onPrimarySoft = 0xFFD3E3FD,
    success = 0xFF81C995,
    successSoft = 0x2981C995,
    warn = 0xFFFDD663,
    warnSoft = 0x26FDD663,
    danger = 0xFFF2B8B5,
    dangerSoft = 0x29F2B8B5,
    outline = 0xFF8E918F,
    outlineVariant = 0xFF444746,
)

private val WORKSPACE_LIGHT = GkdPresetPalette(
    background = 0xFFF8F9FA,
    surface = 0xFFFFFFFF,
    surface2 = 0xFFF1F3F4,
    surface3 = 0xFFE8EAED,
    navBackground = 0xFFFFFFFF,
    navIndicator = 0xFFE8F0FE,
    navIndicatorFg = 0xFF1967D2,
    text = 0xFF202124,
    textSecondary = 0xFF5F6368,
    muted = 0xFF80868B,
    primary = 0xFF1A73E8,
    onPrimary = 0xFFFFFFFF,
    primarySoft = 0xFFE8F0FE,
    onPrimarySoft = 0xFF174EA6,
    success = 0xFF137333,
    successSoft = 0xFFE6F4EA,
    warn = 0xFFB06000,
    warnSoft = 0xFFFEF7E0,
    danger = 0xFFC5221F,
    dangerSoft = 0xFFFCE8E6,
    outline = 0xFFBDC1C6,
    outlineVariant = 0xFFDADCE0,
)

private val WORKSPACE_DARK = GkdPresetPalette(
    background = 0xFF17181A,
    surface = 0xFF202124,
    surface2 = 0xFF292A2D,
    surface3 = 0xFF35363A,
    navBackground = 0xFF202124,
    navIndicator = 0x298AB4F8,
    navIndicatorFg = 0xFF8AB4F8,
    text = 0xFFE8EAED,
    textSecondary = 0xFFBDC1C6,
    muted = 0xFF9AA0A6,
    primary = 0xFF8AB4F8,
    onPrimary = 0xFF17253D,
    primarySoft = 0x298AB4F8,
    onPrimarySoft = 0xFFD2E3FC,
    success = 0xFF81C995,
    successSoft = 0x2481C995,
    warn = 0xFFFDD663,
    warnSoft = 0x24FDD663,
    danger = 0xFFF28B82,
    dangerSoft = 0x29F28B82,
    outline = 0xFF5F6368,
    outlineVariant = 0xFF3C4043,
)

private val AI_STUDIO_LIGHT = GkdPresetPalette(
    background = 0xFFFAFAFA,
    surface = 0xFFFFFFFF,
    surface2 = 0xFFF3F4F6,
    surface3 = 0xFFE7E9ED,
    navBackground = 0xFFFFFFFF,
    navIndicator = 0xFFECEEF1,
    navIndicatorFg = 0xFF111315,
    text = 0xFF111315,
    textSecondary = 0xFF4B525C,
    muted = 0xFF7B828E,
    primary = 0xFF18191B,
    onPrimary = 0xFFFFFFFF,
    primarySoft = 0xFFEEF0F4,
    onPrimarySoft = 0xFF111315,
    success = 0xFF0D7A47,
    successSoft = 0xFFEAF6F0,
    warn = 0xFF9A5B00,
    warnSoft = 0xFFFDF4E3,
    danger = 0xFFC42B2B,
    dangerSoft = 0xFFFDECEC,
    outline = 0xFFC9CED6,
    outlineVariant = 0xFFE4E6EB,
)

private val AI_STUDIO_DARK = GkdPresetPalette(
    background = 0xFF131314,
    surface = 0xFF1B1C1F,
    surface2 = 0xFF24262A,
    surface3 = 0xFF2E3136,
    navBackground = 0xFF17181A,
    navIndicator = 0xFF2B2E34,
    navIndicatorFg = 0xFFF1F3F4,
    text = 0xFFF1F3F4,
    textSecondary = 0xFFB4B9C2,
    muted = 0xFF7C828D,
    primary = 0xFFECEFF4,
    onPrimary = 0xFF131314,
    primarySoft = 0xFF262930,
    onPrimarySoft = 0xFFE8EAED,
    success = 0xFF6DD5A3,
    successSoft = 0x246DD5A3,
    warn = 0xFFF4C869,
    warnSoft = 0x24F4C869,
    danger = 0xFFF59595,
    dangerSoft = 0x24F59595,
    outline = 0xFF464B54,
    outlineVariant = 0xFF2C2F35,
)

private val MATERIAL_YOU_LIGHT = GkdPresetPalette(
    background = 0xFFF4FAF6,
    surface = 0xFFFBFEFC,
    surface2 = 0xFFE8F3EC,
    surface3 = 0xFFDCEBE2,
    navBackground = 0xFFEDF6F0,
    navIndicator = 0xFFBCECD2,
    navIndicatorFg = 0xFF042115,
    text = 0xFF161D19,
    textSecondary = 0xFF404943,
    muted = 0xFF6E7872,
    primary = 0xFF256A4D,
    onPrimary = 0xFFFFFFFF,
    primarySoft = 0xFFC5F0D8,
    onPrimarySoft = 0xFF052115,
    success = 0xFF1B6D38,
    successSoft = 0xFFD9F3E1,
    warn = 0xFF8C5A00,
    warnSoft = 0xFFFAECCA,
    danger = 0xFFBA1A1A,
    dangerSoft = 0xFFFFDAD6,
    outline = 0x472C6A4E,
    outlineVariant = 0x212C6A4E,
)

private val MATERIAL_YOU_DARK = GkdPresetPalette(
    background = 0xFF0F1512,
    surface = 0xFF171F1B,
    surface2 = 0xFF202A25,
    surface3 = 0xFF2A3630,
    navBackground = 0xFF151C19,
    navIndicator = 0xFF1C4E38,
    navIndicatorFg = 0xFFC5F0D8,
    text = 0xFFDFE6E1,
    textSecondary = 0xFFBCC7C0,
    muted = 0xFF88948C,
    primary = 0xFF8CD6B4,
    onPrimary = 0xFF003824,
    primarySoft = 0xFF104F37,
    onPrimarySoft = 0xFFC5F0D8,
    success = 0xFF8CD6B4,
    successSoft = 0x298CD6B4,
    warn = 0xFFF0C975,
    warnSoft = 0x29F0C975,
    danger = 0xFFFFB4AB,
    dangerSoft = 0x29FFB4AB,
    outline = 0x408CD6B4,
    outlineVariant = 0x1F8CD6B4,
)

private val CYBERPUNK_PALETTE = GkdPresetPalette(
    background = 0xFF070A10,
    surface = 0xFF0D121A,
    surface2 = 0xFF121A24,
    surface3 = 0xFF172330,
    navBackground = 0xFF0A0F17,
    navIndicator = 0x2900F0FF,
    navIndicatorFg = 0xFF00F0FF,
    text = 0xFFE0F7FF,
    textSecondary = 0xFF8AA3BA,
    muted = 0xFF5A7086,
    primary = 0xFF00F0FF,
    onPrimary = 0xFF041016,
    primarySoft = 0x2400F0FF,
    onPrimarySoft = 0xFF9EF8FF,
    success = 0xFF00FF88,
    successSoft = 0x2400FF88,
    warn = 0xFFF0E800,
    warnSoft = 0x24F0E800,
    danger = 0xFFFF4D8D,
    dangerSoft = 0x29FF4D8D,
    outline = 0x8000F0FF,
    outlineVariant = 0x3800F0FF,
)
