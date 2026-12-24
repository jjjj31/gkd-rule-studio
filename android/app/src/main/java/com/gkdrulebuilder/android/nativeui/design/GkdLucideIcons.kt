// 由 docs/wayfinder/webview-parity/tokens-and-icons-manifest.json 确定性生成（lucide-react 全部 46 个图标）
package com.gkdrulebuilder.android.nativeui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** 与 WebView 端 `lucide-react` 1:1 对应的 46 个线性矢量图标（24dp 视口，2f 描边圆头圆角，惰性缓存）。 */
object GkdLucideIcons {
    private val strokeBrush = SolidColor(Color.Black)

    private fun buildLucideIcon(name: String, paths: List<String>): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        paths.forEach { d ->
            builder.addPath(
                pathData = PathParser().parsePathString(d).toNodes(),
                stroke = strokeBrush,
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return builder.build()
    }

    val AlertTriangle: ImageVector by lazy {
        buildLucideIcon(
            name = "AlertTriangle",
            paths = listOf(
                "m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3",
                "M12 9v4",
                "M12 17h.01",
            ),
        )
    }

    val ArrowUpRight: ImageVector by lazy {
        buildLucideIcon(
            name = "ArrowUpRight",
            paths = listOf(
                "M7 7h10v10",
                "M7 17 17 7",
            ),
        )
    }

    val BookOpen: ImageVector by lazy {
        buildLucideIcon(
            name = "BookOpen",
            paths = listOf(
                "M12 7v14",
                "M3 18a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1h5a4 4 0 0 1 4 4 4 4 0 0 1 4-4h5a1 1 0 0 1 1 1v13a1 1 0 0 1-1 1h-6a3 3 0 0 0-3 3 3 3 0 0 0-3-3z",
            ),
        )
    }

    val Bot: ImageVector by lazy {
        buildLucideIcon(
            name = "Bot",
            paths = listOf(
                "M12 8V4H8",
                "M6,8h12a2,2 0 0 1 2,2v8a2,2 0 0 1 -2,2h-12a2,2 0 0 1 -2,-2v-8a2,2 0 0 1 2,-2Z",
                "M2 14h2",
                "M20 14h2",
                "M15 13v2",
                "M9 13v2",
            ),
        )
    }

    val Camera: ImageVector by lazy {
        buildLucideIcon(
            name = "Camera",
            paths = listOf(
                "M13.997 4a2 2 0 0 1 1.76 1.05l.486.9A2 2 0 0 0 18.003 7H20a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2h1.997a2 2 0 0 0 1.759-1.048l.489-.904A2 2 0 0 1 10.004 4z",
                "M9,13a3,3 0 1,0 6,0a3,3 0 1,0 -6,0",
            ),
        )
    }

    val Check: ImageVector by lazy {
        buildLucideIcon(
            name = "Check",
            paths = listOf(
                "M20 6 9 17l-5-5",
            ),
        )
    }

    val ChevronLeft: ImageVector by lazy {
        buildLucideIcon(
            name = "ChevronLeft",
            paths = listOf(
                "m15 18-6-6 6-6",
            ),
        )
    }

    val ChevronRight: ImageVector by lazy {
        buildLucideIcon(
            name = "ChevronRight",
            paths = listOf(
                "m9 18 6-6-6-6",
            ),
        )
    }

    val ClipboardCopy: ImageVector by lazy {
        buildLucideIcon(
            name = "ClipboardCopy",
            paths = listOf(
                "M9,2h6a1,1 0 0 1 1,1v2a1,1 0 0 1 -1,1h-6a1,1 0 0 1 -1,-1v-2a1,1 0 0 1 1,-1Z",
                "M8 4H6a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-2",
                "M16 4h2a2 2 0 0 1 2 2v4",
                "M21 14H11",
                "m15 10-4 4 4 4",
            ),
        )
    }

    val Copy: ImageVector by lazy {
        buildLucideIcon(
            name = "Copy",
            paths = listOf(
                "M10,8h10a2,2 0 0 1 2,2v10a2,2 0 0 1 -2,2h-10a2,2 0 0 1 -2,-2v-10a2,2 0 0 1 2,-2Z",
                "M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2",
            ),
        )
    }

    val Download: ImageVector by lazy {
        buildLucideIcon(
            name = "Download",
            paths = listOf(
                "M12 15V3",
                "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4",
                "m7 10 5 5 5-5",
            ),
        )
    }

    val Eye: ImageVector by lazy {
        buildLucideIcon(
            name = "Eye",
            paths = listOf(
                "M2.062 12.348a1 1 0 0 1 0-.696 10.75 10.75 0 0 1 19.876 0 1 1 0 0 1 0 .696 10.75 10.75 0 0 1-19.876 0",
                "M9,12a3,3 0 1,0 6,0a3,3 0 1,0 -6,0",
            ),
        )
    }

    val EyeOff: ImageVector by lazy {
        buildLucideIcon(
            name = "EyeOff",
            paths = listOf(
                "M10.733 5.076a10.744 10.744 0 0 1 11.205 6.575 1 1 0 0 1 0 .696 10.747 10.747 0 0 1-1.444 2.49",
                "M14.084 14.158a3 3 0 0 1-4.242-4.242",
                "M17.479 17.499a10.75 10.75 0 0 1-15.417-5.151 1 1 0 0 1 0-.696 10.75 10.75 0 0 1 4.446-5.143",
                "m2 2 20 20",
            ),
        )
    }

    val FileText: ImageVector by lazy {
        buildLucideIcon(
            name = "FileText",
            paths = listOf(
                "M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1 20 8v12a2 2 0 0 1-2 2z",
                "M14 2v5a1 1 0 0 0 1 1h5",
                "M10 9H8",
                "M16 13H8",
                "M16 17H8",
            ),
        )
    }

    val KeyRound: ImageVector by lazy {
        buildLucideIcon(
            name = "KeyRound",
            paths = listOf(
                "M2.586 17.414A2 2 0 0 0 2 18.828V21a1 1 0 0 0 1 1h3a1 1 0 0 0 1-1v-1a1 1 0 0 1 1-1h1a1 1 0 0 0 1-1v-1a1 1 0 0 1 1-1h.172a2 2 0 0 0 1.414-.586l.814-.814a6.5 6.5 0 1 0-4-4z",
                "M16,7.5a0.5,0.5 0 1,0 1,0a0.5,0.5 0 1,0 -1,0",
            ),
        )
    }

    val Layers: ImageVector by lazy {
        buildLucideIcon(
            name = "Layers",
            paths = listOf(
                "M12.83 2.18a2 2 0 0 0-1.66 0L2.6 6.08a1 1 0 0 0 0 1.83l8.58 3.91a2 2 0 0 0 1.66 0l8.58-3.9a1 1 0 0 0 0-1.83z",
                "M2 12a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0 0 0 22 12",
                "M2 17a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0 0 0 22 17",
            ),
        )
    }

    val ListChecks: ImageVector by lazy {
        buildLucideIcon(
            name = "ListChecks",
            paths = listOf(
                "M13 5h8",
                "M13 12h8",
                "M13 19h8",
                "m3 17 2 2 4-4",
                "m3 7 2 2 4-4",
            ),
        )
    }

    val ListOrdered: ImageVector by lazy {
        buildLucideIcon(
            name = "ListOrdered",
            paths = listOf(
                "M11 5h10",
                "M11 12h10",
                "M11 19h10",
                "M4 4h1v5",
                "M4 9h2",
                "M6.5 20H3.4c0-1 2.6-1.925 2.6-3.5a1.5 1.5 0 0 0-2.6-1.02",
            ),
        )
    }

    val Loader2: ImageVector by lazy {
        buildLucideIcon(
            name = "Loader2",
            paths = listOf(
                "M21 12a9 9 0 1 1-6.219-8.56",
            ),
        )
    }

    val Megaphone: ImageVector by lazy {
        buildLucideIcon(
            name = "Megaphone",
            paths = listOf(
                "M11 6a13 13 0 0 0 8.4-2.8A1 1 0 0 1 21 4v12a1 1 0 0 1-1.6.8A13 13 0 0 0 11 14H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2z",
                "M6 14a12 12 0 0 0 2.4 7.2 2 2 0 0 0 3.2-2.4A8 8 0 0 1 10 14",
                "M8 6v8",
            ),
        )
    }

    val MessageSquareWarning: ImageVector by lazy {
        buildLucideIcon(
            name = "MessageSquareWarning",
            paths = listOf(
                "M22 17a2 2 0 0 1-2 2H6.828a2 2 0 0 0-1.414.586l-2.202 2.202A.71.71 0 0 1 2 21.286V5a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2z",
                "M12 15h.01",
                "M12 7v4",
            ),
        )
    }

    val Monitor: ImageVector by lazy {
        buildLucideIcon(
            name = "Monitor",
            paths = listOf(
                "M4,3h16a2,2 0 0 1 2,2v10a2,2 0 0 1 -2,2h-16a2,2 0 0 1 -2,-2v-10a2,2 0 0 1 2,-2Z",
                "M8,21L16,21",
                "M12,17L12,21",
            ),
        )
    }

    val Moon: ImageVector by lazy {
        buildLucideIcon(
            name = "Moon",
            paths = listOf(
                "M20.985 12.486a9 9 0 1 1-9.473-9.472c.405-.022.617.46.402.803a6 6 0 0 0 8.268 8.268c.344-.215.825-.004.803.401",
            ),
        )
    }

    val Music2: ImageVector by lazy {
        buildLucideIcon(
            name = "Music2",
            paths = listOf(
                "M4,18a4,4 0 1,0 8,0a4,4 0 1,0 -8,0",
                "M12 18V2l7 4",
            ),
        )
    }

    val Palette: ImageVector by lazy {
        buildLucideIcon(
            name = "Palette",
            paths = listOf(
                "M12 22a1 1 0 0 1 0-20 10 9 0 0 1 10 9 5 5 0 0 1-5 5h-2.25a1.75 1.75 0 0 0-1.4 2.8l.3.4a1.75 1.75 0 0 1-1.4 2.8z",
                "M13,6.5a0.5,0.5 0 1,0 1,0a0.5,0.5 0 1,0 -1,0",
                "M17,10.5a0.5,0.5 0 1,0 1,0a0.5,0.5 0 1,0 -1,0",
                "M6,12.5a0.5,0.5 0 1,0 1,0a0.5,0.5 0 1,0 -1,0",
                "M8,7.5a0.5,0.5 0 1,0 1,0a0.5,0.5 0 1,0 -1,0",
            ),
        )
    }

    val Pencil: ImageVector by lazy {
        buildLucideIcon(
            name = "Pencil",
            paths = listOf(
                "M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497z",
                "m15 5 4 4",
            ),
        )
    }

    val Plus: ImageVector by lazy {
        buildLucideIcon(
            name = "Plus",
            paths = listOf(
                "M5 12h14",
                "M12 5v14",
            ),
        )
    }

    val RefreshCw: ImageVector by lazy {
        buildLucideIcon(
            name = "RefreshCw",
            paths = listOf(
                "M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8",
                "M21 3v5h-5",
                "M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16",
                "M8 16H3v5",
            ),
        )
    }

    val RotateCcw: ImageVector by lazy {
        buildLucideIcon(
            name = "RotateCcw",
            paths = listOf(
                "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8",
                "M3 3v5h5",
            ),
        )
    }

    val ScanLine: ImageVector by lazy {
        buildLucideIcon(
            name = "ScanLine",
            paths = listOf(
                "M3 7V5a2 2 0 0 1 2-2h2",
                "M17 3h2a2 2 0 0 1 2 2v2",
                "M21 17v2a2 2 0 0 1-2 2h-2",
                "M7 21H5a2 2 0 0 1-2-2v-2",
                "M7 12h10",
            ),
        )
    }

    val ScrollText: ImageVector by lazy {
        buildLucideIcon(
            name = "ScrollText",
            paths = listOf(
                "M15 12h-5",
                "M15 8h-5",
                "M19 17V5a2 2 0 0 0-2-2H4",
                "M8 21h12a2 2 0 0 0 2-2v-1a1 1 0 0 0-1-1H11a1 1 0 0 0-1 1v1a2 2 0 1 1-4 0V5a2 2 0 1 0-4 0v2a1 1 0 0 0 1 1h3",
            ),
        )
    }

    val Search: ImageVector by lazy {
        buildLucideIcon(
            name = "Search",
            paths = listOf(
                "m21 21-4.34-4.34",
                "M3,11a8,8 0 1,0 16,0a8,8 0 1,0 -16,0",
            ),
        )
    }

    val Settings: ImageVector by lazy {
        buildLucideIcon(
            name = "Settings",
            paths = listOf(
                "M9.671 4.136a2.34 2.34 0 0 1 4.659 0 2.34 2.34 0 0 0 3.319 1.915 2.34 2.34 0 0 1 2.33 4.033 2.34 2.34 0 0 0 0 3.831 2.34 2.34 0 0 1-2.33 4.033 2.34 2.34 0 0 0-3.319 1.915 2.34 2.34 0 0 1-4.659 0 2.34 2.34 0 0 0-3.32-1.915 2.34 2.34 0 0 1-2.33-4.033 2.34 2.34 0 0 0 0-3.831A2.34 2.34 0 0 1 6.35 6.051a2.34 2.34 0 0 0 3.319-1.915",
                "M9,12a3,3 0 1,0 6,0a3,3 0 1,0 -6,0",
            ),
        )
    }

    val Shield: ImageVector by lazy {
        buildLucideIcon(
            name = "Shield",
            paths = listOf(
                "M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z",
            ),
        )
    }

    val ShieldAlert: ImageVector by lazy {
        buildLucideIcon(
            name = "ShieldAlert",
            paths = listOf(
                "M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z",
                "M12 8v4",
                "M12 16h.01",
            ),
        )
    }

    val SlidersHorizontal: ImageVector by lazy {
        buildLucideIcon(
            name = "SlidersHorizontal",
            paths = listOf(
                "M10 5H3",
                "M12 19H3",
                "M14 3v4",
                "M16 17v4",
                "M21 12h-9",
                "M21 19h-5",
                "M21 5h-7",
                "M8 10v4",
                "M8 12H3",
            ),
        )
    }

    val Smartphone: ImageVector by lazy {
        buildLucideIcon(
            name = "Smartphone",
            paths = listOf(
                "M7,2h10a2,2 0 0 1 2,2v16a2,2 0 0 1 -2,2h-10a2,2 0 0 1 -2,-2v-16a2,2 0 0 1 2,-2Z",
                "M12 18h.01",
            ),
        )
    }

    val Sparkles: ImageVector by lazy {
        buildLucideIcon(
            name = "Sparkles",
            paths = listOf(
                "M11.017 2.814a1 1 0 0 1 1.966 0l1.051 5.558a2 2 0 0 0 1.594 1.594l5.558 1.051a1 1 0 0 1 0 1.966l-5.558 1.051a2 2 0 0 0-1.594 1.594l-1.051 5.558a1 1 0 0 1-1.966 0l-1.051-5.558a2 2 0 0 0-1.594-1.594l-5.558-1.051a1 1 0 0 1 0-1.966l5.558-1.051a2 2 0 0 0 1.594-1.594z",
                "M20 2v4",
                "M22 4h-4",
                "M2,20a2,2 0 1,0 4,0a2,2 0 1,0 -4,0",
            ),
        )
    }

    val Star: ImageVector by lazy {
        buildLucideIcon(
            name = "Star",
            paths = listOf(
                "M11.525 2.295a.53.53 0 0 1 .95 0l2.31 4.679a2.123 2.123 0 0 0 1.595 1.16l5.166.756a.53.53 0 0 1 .294.904l-3.736 3.638a2.123 2.123 0 0 0-.611 1.878l.882 5.14a.53.53 0 0 1-.771.56l-4.618-2.428a2.122 2.122 0 0 0-1.973 0L6.396 21.01a.53.53 0 0 1-.77-.56l.881-5.139a2.122 2.122 0 0 0-.611-1.879L2.16 9.795a.53.53 0 0 1 .294-.906l5.165-.755a2.122 2.122 0 0 0 1.597-1.16z",
            ),
        )
    }

    val Sun: ImageVector by lazy {
        buildLucideIcon(
            name = "Sun",
            paths = listOf(
                "M8,12a4,4 0 1,0 8,0a4,4 0 1,0 -8,0",
                "M12 2v2",
                "M12 20v2",
                "m4.93 4.93 1.41 1.41",
                "m17.66 17.66 1.41 1.41",
                "M2 12h2",
                "M20 12h2",
                "m6.34 17.66-1.41 1.41",
                "m19.07 4.93-1.41 1.41",
            ),
        )
    }

    val Trash2: ImageVector by lazy {
        buildLucideIcon(
            name = "Trash2",
            paths = listOf(
                "M10 11v6",
                "M14 11v6",
                "M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6",
                "M3 6h18",
                "M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2",
            ),
        )
    }

    val Type: ImageVector by lazy {
        buildLucideIcon(
            name = "Type",
            paths = listOf(
                "M12 4v16",
                "M4 7V5a1 1 0 0 1 1-1h14a1 1 0 0 1 1 1v2",
                "M9 20h6",
            ),
        )
    }

    val Undo2: ImageVector by lazy {
        buildLucideIcon(
            name = "Undo2",
            paths = listOf(
                "M9 14 4 9l5-5",
                "M4 9h10.5a5.5 5.5 0 0 1 5.5 5.5a5.5 5.5 0 0 1-5.5 5.5H11",
            ),
        )
    }

    val Wifi: ImageVector by lazy {
        buildLucideIcon(
            name = "Wifi",
            paths = listOf(
                "M12 20h.01",
                "M2 8.82a15 15 0 0 1 20 0",
                "M5 12.859a10 10 0 0 1 14 0",
                "M8.5 16.429a5 5 0 0 1 7 0",
            ),
        )
    }

    val WifiOff: ImageVector by lazy {
        buildLucideIcon(
            name = "WifiOff",
            paths = listOf(
                "M12 20h.01",
                "M8.5 16.429a5 5 0 0 1 7 0",
                "M5 12.859a10 10 0 0 1 5.17-2.69",
                "M19 12.859a10 10 0 0 0-2.007-1.523",
                "M2 8.82a15 15 0 0 1 4.177-2.643",
                "M22 8.82a15 15 0 0 0-11.288-3.764",
                "m2 2 20 20",
            ),
        )
    }

    val X: ImageVector by lazy {
        buildLucideIcon(
            name = "X",
            paths = listOf(
                "M18 6 6 18",
                "m6 6 12 12",
            ),
        )
    }

}
