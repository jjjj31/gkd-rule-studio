package com.gkdrulebuilder.android;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure Java helpers for Android System WebView version parsing, minimum Chromium
 * baseline checks (ADR-0003: Chromium 74+), and upgrade/diagnostic messaging.
 *
 * Kept free of android.* dependencies so JUnit 4 unit tests run directly on the JVM.
 */
public final class WebViewCompatHelper {
    public static final int MIN_SUPPORTED_CHROMIUM_MAJOR = 74;
    public static final String DEFAULT_WEBVIEW_PACKAGE = "com.google.android.webview";

    private static final int MIN_PLAUSIBLE_CHROMIUM_MAJOR = 30;
    private static final Pattern LEADING_MAJOR_PATTERN = Pattern.compile("^\\s*(\\d{1,4})(?:\\.|$|\\D)");
    private static final Pattern UA_CHROME_PATTERN = Pattern.compile(
        "(?:Chrome|Chromium)/(\\d{1,4})(?:\\.\\d+)*",
        Pattern.CASE_INSENSITIVE
    );

    private WebViewCompatHelper() {}

    public static final class WebViewVersionInfo {
        public final String packageName;
        public final String versionName;
        public final int chromiumMajor;
        public final String source;

        public WebViewVersionInfo(
            String packageName,
            String versionName,
            int chromiumMajor,
            String source
        ) {
            this.packageName = packageName == null ? "" : packageName.trim();
            this.versionName = versionName == null ? "" : versionName.trim();
            this.chromiumMajor = chromiumMajor;
            this.source = source == null ? "unknown" : source;
        }

        public boolean isKnown() {
            return chromiumMajor > 0;
        }

        public boolean isBelowMinimum() {
            return chromiumMajor > 0 && chromiumMajor < MIN_SUPPORTED_CHROMIUM_MAJOR;
        }

        public boolean isSupported() {
            return chromiumMajor >= MIN_SUPPORTED_CHROMIUM_MAJOR;
        }

        public String toJson() {
            return "{\"packageName\":"
                + jsonQuote(packageName)
                + ",\"versionName\":"
                + jsonQuote(versionName)
                + ",\"chromiumMajor\":"
                + chromiumMajor
                + ",\"minSupportedMajor\":"
                + MIN_SUPPORTED_CHROMIUM_MAJOR
                + ",\"belowMinimum\":"
                + isBelowMinimum()
                + ",\"source\":"
                + jsonQuote(source)
                + "}";
        }
    }

    public static int parseMajorFromVersionName(String versionName) {
        if (versionName == null) return -1;
        Matcher matcher = LEADING_MAJOR_PATTERN.matcher(versionName);
        if (!matcher.find()) return -1;
        try {
            int value = Integer.parseInt(matcher.group(1));
            return value > 0 ? value : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    public static int parseChromiumMajorFromUserAgent(String userAgent) {
        if (userAgent == null) return -1;
        Matcher matcher = UA_CHROME_PATTERN.matcher(userAgent);
        if (!matcher.find()) return -1;
        try {
            int value = Integer.parseInt(matcher.group(1));
            return value > 0 ? value : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    /**
     * Resolves WebView Chromium major version from PackageInfo (Android 8+) with
     * User-Agent fallback (Android 6-7 or OEM WebViews whose package versionName is
     * not a Chromium version number).
     */
    public static WebViewVersionInfo resolveWebViewVersion(
        String packageName,
        String packageVersionName,
        String userAgent
    ) {
        String safePkg = packageName == null ? "" : packageName.trim();
        String safeVer = packageVersionName == null ? "" : packageVersionName.trim();
        int pkgMajor = parseMajorFromVersionName(safeVer);
        int uaMajor = parseChromiumMajorFromUserAgent(userAgent);

        if (pkgMajor >= MIN_PLAUSIBLE_CHROMIUM_MAJOR) {
            return new WebViewVersionInfo(safePkg, safeVer, pkgMajor, "package");
        }
        if (uaMajor > 0) {
            String effectiveVersion = safeVer.isEmpty() ? ("Chrome/" + uaMajor) : safeVer;
            return new WebViewVersionInfo(safePkg, effectiveVersion, uaMajor, "userAgent");
        }
        if (pkgMajor > 0) {
            return new WebViewVersionInfo(safePkg, safeVer, pkgMajor, "package");
        }
        return new WebViewVersionInfo(safePkg, safeVer, -1, "unknown");
    }

    public static String resolveUpdateTargetPackage(WebViewVersionInfo info) {
        if (info != null && !info.packageName.isEmpty()) {
            return info.packageName;
        }
        return DEFAULT_WEBVIEW_PACKAGE;
    }

    public static String buildUpgradeDialogMessage(WebViewVersionInfo info) {
        String versionLabel = formatVersionLabel(info);
        return "当前系统 WebView 内核版本过低（"
            + versionLabel
            + "），GKD Rule Studio 需要 Chromium "
            + MIN_SUPPORTED_CHROMIUM_MAJOR
            + " 及以上版本才能保证正常渲染与交互。\n\n"
            + "建议先在应用商店或系统更新中升级「Android System WebView」后再打开；"
            + "若暂不便更新，也可点击「仍要继续」尝试启动（可能出现页面错位或黑屏）。";
    }

    public static String buildDiagnosticSummary(
        String appVersion,
        String systemVersion,
        WebViewVersionInfo info,
        String extraNote
    ) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("GKD Rule Studio 启动诊断\n");
        sb.append("App 版本: ").append(nonEmptyOrUnknown(appVersion)).append('\n');
        sb.append("系统设备: ").append(nonEmptyOrUnknown(systemVersion)).append('\n');
        sb.append("WebView 包名: ")
            .append(info != null && !info.packageName.isEmpty() ? info.packageName : "unknown")
            .append('\n');
        sb.append("WebView 版本: ")
            .append(info != null && !info.versionName.isEmpty() ? info.versionName : "unknown")
            .append('\n');
        sb.append("Chromium 主版本: ")
            .append(info != null && info.chromiumMajor > 0 ? info.chromiumMajor : "unknown")
            .append(" (最低要求 ")
            .append(MIN_SUPPORTED_CHROMIUM_MAJOR)
            .append(")\n");
        sb.append("检测来源: ").append(info != null ? info.source : "unknown");
        if (extraNote != null && !extraNote.trim().isEmpty()) {
            sb.append("\n补充说明: ").append(extraNote.trim());
        }
        return sb.toString();
    }

    public static String formatVersionLabel(WebViewVersionInfo info) {
        if (info == null) return "未知版本";
        if (!info.versionName.isEmpty() && info.chromiumMajor > 0) {
            if (info.versionName.toLowerCase(Locale.ROOT).startsWith("chrome/")) {
                return "Chromium " + info.chromiumMajor;
            }
            return "Chromium " + info.chromiumMajor + " / " + info.versionName;
        }
        if (info.chromiumMajor > 0) {
            return "Chromium " + info.chromiumMajor;
        }
        if (!info.versionName.isEmpty()) {
            return info.versionName;
        }
        return "未知版本";
    }

    private static String nonEmptyOrUnknown(String value) {
        if (value == null) return "unknown";
        String trimmed = value.trim();
        return trimmed.isEmpty() ? "unknown" : trimmed;
    }

    private static String jsonQuote(String value) {
        if (value == null || value.isEmpty()) return "\"\"";
        StringBuilder result = new StringBuilder(value.length() + 16);
        result.append('"');
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '"': result.append("\\\""); break;
                case '\\': result.append("\\\\"); break;
                case '\b': result.append("\\b"); break;
                case '\f': result.append("\\f"); break;
                case '\n': result.append("\\n"); break;
                case '\r': result.append("\\r"); break;
                case '\t': result.append("\\t"); break;
                default:
                    if (character < 0x20) {
                        result.append(String.format(Locale.US, "\\u%04x", (int) character));
                    } else {
                        result.append(character);
                    }
            }
        }
        return result.append('"').toString();
    }
}
