package com.gkdrulebuilder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WebViewCompatHelperTest {
    @Test
    public void parsesChromiumMajorFromPackageVersionAndUserAgent() {
        assertEquals(83, WebViewCompatHelper.parseMajorFromVersionName("83.0.4103.106"));
        assertEquals(124, WebViewCompatHelper.parseMajorFromVersionName(" 124.0.6367.82-arm64 "));
        assertEquals(-1, WebViewCompatHelper.parseMajorFromVersionName(""));
        assertEquals(-1, WebViewCompatHelper.parseMajorFromVersionName("unknown"));

        String ua = "Mozilla/5.0 (Linux; Android 13; 22041211AC) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Version/4.0 Chrome/86.0.4240.198 Mobile Safari/537.36";
        assertEquals(86, WebViewCompatHelper.parseChromiumMajorFromUserAgent(ua));
        assertEquals(-1, WebViewCompatHelper.parseChromiumMajorFromUserAgent("CustomUA/1.0"));
    }

    @Test
    public void flagsVersionsBelowChromium74AndAllows74AndAbove() {
        WebViewCompatHelper.WebViewVersionInfo oldPkg = WebViewCompatHelper.resolveWebViewVersion(
            "com.google.android.webview",
            "73.0.3683.90",
            ""
        );
        assertTrue(oldPkg.isKnown());
        assertTrue(oldPkg.isBelowMinimum());
        assertFalse(oldPkg.isSupported());
        assertEquals(73, oldPkg.chromiumMajor);
        assertEquals("package", oldPkg.source);

        WebViewCompatHelper.WebViewVersionInfo minPkg = WebViewCompatHelper.resolveWebViewVersion(
            "com.google.android.webview",
            "74.0.3729.136",
            ""
        );
        assertTrue(minPkg.isKnown());
        assertFalse(minPkg.isBelowMinimum());
        assertTrue(minPkg.isSupported());
        assertEquals(74, minPkg.chromiumMajor);

        WebViewCompatHelper.WebViewVersionInfo android10Pkg = WebViewCompatHelper.resolveWebViewVersion(
            "com.google.android.webview",
            "83.0.4103.106",
            ""
        );
        assertTrue(android10Pkg.isKnown());
        assertFalse(android10Pkg.isBelowMinimum());
        assertTrue(android10Pkg.isSupported());
        assertEquals(83, android10Pkg.chromiumMajor);
    }

    @Test
    public void fallsBackToUserAgentForAndroid6To7AndOemNonChromiumPackageVersions() {
        String ua73 = "Mozilla/5.0 (Linux; Android 7.0) AppleWebKit/537.36 Chrome/73.0.3683.90 Mobile Safari/537.36";
        WebViewCompatHelper.WebViewVersionInfo api24 = WebViewCompatHelper.resolveWebViewVersion(
            null,
            null,
            ua73
        );
        assertEquals(73, api24.chromiumMajor);
        assertTrue(api24.isBelowMinimum());
        assertEquals("userAgent", api24.source);
        assertEquals(WebViewCompatHelper.DEFAULT_WEBVIEW_PACKAGE, WebViewCompatHelper.resolveUpdateTargetPackage(api24));

        String ua83 = "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/83.0.4103.106 Mobile Safari/537.36";
        WebViewCompatHelper.WebViewVersionInfo android10 = WebViewCompatHelper.resolveWebViewVersion(
            null,
            null,
            ua83
        );
        assertEquals(83, android10.chromiumMajor);
        assertFalse(android10.isBelowMinimum());
        assertTrue(android10.isSupported());

        // OEM WebView with non-Chromium package version like 2.1.0 must trust Chrome/108 in UA.
        String ua108 = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/108.0.5359.128 Mobile Safari/537.36";
        WebViewCompatHelper.WebViewVersionInfo oem = WebViewCompatHelper.resolveWebViewVersion(
            "com.oem.webview",
            "2.1.0",
            ua108
        );
        assertEquals(108, oem.chromiumMajor);
        assertFalse(oem.isBelowMinimum());
        assertEquals("userAgent", oem.source);
    }

    @Test
    public void unknownVersionDoesNotTriggerFalsePositiveBlock() {
        WebViewCompatHelper.WebViewVersionInfo unknown = WebViewCompatHelper.resolveWebViewVersion(
            "",
            "",
            ""
        );
        assertFalse(unknown.isKnown());
        assertFalse(unknown.isBelowMinimum());
        assertEquals("unknown", unknown.source);
    }

    @Test
    public void buildsUpgradeMessageDiagnosticsAndJson() {
        WebViewCompatHelper.WebViewVersionInfo info = WebViewCompatHelper.resolveWebViewVersion(
            "com.google.android.webview",
            "73.0.3683.90",
            ""
        );
        String msg = WebViewCompatHelper.buildUpgradeDialogMessage(info);
        assertTrue(msg.contains("73"));
        assertTrue(msg.contains("74"));

        String summary = WebViewCompatHelper.buildDiagnosticSummary(
            "0.2.7 (207)",
            "Xiaomi 22041211AC; Android 13 (SDK 33)",
            info,
            "startup-check"
        );
        assertTrue(summary.contains("com.google.android.webview"));
        assertTrue(summary.contains("73.0.3683.90"));
        assertTrue(summary.contains("最低要求 74"));
        assertTrue(summary.contains("startup-check"));

        String json = info.toJson();
        assertTrue(json.contains("\"chromiumMajor\":73"));
        assertTrue(json.contains("\"minSupportedMajor\":74"));
        assertTrue(json.contains("\"belowMinimum\":true"));
    }
}
