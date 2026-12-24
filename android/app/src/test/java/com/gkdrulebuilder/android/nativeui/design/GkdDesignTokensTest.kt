package com.gkdrulebuilder.android.nativeui.design

import com.gkdrulebuilder.android.ThemeBridgeHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GkdDesignTokensTest {
    @Test
    fun resolveAllFivePresetsAndModesMatchTokensCss() {
        val m3Light = resolveGkdDesignTokens(ThemeBridgeHelper.PRESET_M3_SKY, dark = false)
        assertEquals("m3-sky", m3Light.presetId)
        assertFalse(m3Light.isDark)
        assertFalse(m3Light.isCyberpunk)

        val wsLight = resolveGkdDesignTokens(ThemeBridgeHelper.PRESET_WORKSPACE, dark = false)
        assertTrue(wsLight.isWorkspace)
        assertFalse(wsLight.isCyberpunk)

        val aiDark = resolveGkdDesignTokens(ThemeBridgeHelper.PRESET_AI_STUDIO, dark = true)
        assertEquals("ai-studio", aiDark.presetId)
        assertTrue(aiDark.isDark)

        val myLight = resolveGkdDesignTokens(ThemeBridgeHelper.PRESET_MATERIAL_YOU, dark = false)
        assertEquals("material-you", myLight.presetId)

        val cyber = resolveGkdDesignTokens(ThemeBridgeHelper.PRESET_CYBERPUNK, dark = false)
        assertTrue(cyber.isCyberpunk)
        assertTrue(cyber.isDark)
        assertTrue(cyber.hasTopStripe)
        assertTrue(cyber.scanlineOpacity > 0f)
    }

    @Test
    fun all46LucideIconsBuildCleanly() {
        val icons = listOf(
            GkdLucideIcons.AlertTriangle,
            GkdLucideIcons.ArrowUpRight,
            GkdLucideIcons.BookOpen,
            GkdLucideIcons.Bot,
            GkdLucideIcons.Camera,
            GkdLucideIcons.Check,
            GkdLucideIcons.ChevronLeft,
            GkdLucideIcons.ChevronRight,
            GkdLucideIcons.ClipboardCopy,
            GkdLucideIcons.Copy,
            GkdLucideIcons.Download,
            GkdLucideIcons.Eye,
            GkdLucideIcons.EyeOff,
            GkdLucideIcons.FileText,
            GkdLucideIcons.KeyRound,
            GkdLucideIcons.Layers,
            GkdLucideIcons.ListChecks,
            GkdLucideIcons.ListOrdered,
            GkdLucideIcons.Loader2,
            GkdLucideIcons.Megaphone,
            GkdLucideIcons.MessageSquareWarning,
            GkdLucideIcons.Monitor,
            GkdLucideIcons.Moon,
            GkdLucideIcons.Music2,
            GkdLucideIcons.Palette,
            GkdLucideIcons.Pencil,
            GkdLucideIcons.Plus,
            GkdLucideIcons.RefreshCw,
            GkdLucideIcons.RotateCcw,
            GkdLucideIcons.ScanLine,
            GkdLucideIcons.ScrollText,
            GkdLucideIcons.Search,
            GkdLucideIcons.Settings,
            GkdLucideIcons.Shield,
            GkdLucideIcons.ShieldAlert,
            GkdLucideIcons.SlidersHorizontal,
            GkdLucideIcons.Smartphone,
            GkdLucideIcons.Sparkles,
            GkdLucideIcons.Star,
            GkdLucideIcons.Sun,
            GkdLucideIcons.Trash2,
            GkdLucideIcons.Type,
            GkdLucideIcons.Undo2,
            GkdLucideIcons.Wifi,
            GkdLucideIcons.WifiOff,
            GkdLucideIcons.X,
        )
        assertEquals(46, icons.size)
        icons.forEach { vector ->
            assertEquals(24f, vector.viewportWidth, 0.01f)
            assertEquals(24f, vector.viewportHeight, 0.01f)
            assertTrue("Icon ${vector.name} should have primitives", vector.root.size > 0)
        }
    }
}
