package com.gkdrulebuilder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FeedbackDiagnosticsTest {
    @Test
    public void systemVersionContainsOnlyExpectedBuildFields() {
        assertEquals(
            "Google Pixel 9; Android 16 (SDK 36)",
            FeedbackDiagnostics.formatSystemVersion(" Google ", "Pixel 9", "16", 36)
        );
    }

    @Test
    public void crashRetentionExpiresAtSevenDays() {
        long modifiedAt = 1_000L;
        assertFalse(
            FeedbackDiagnostics.isExpired(
                modifiedAt,
                modifiedAt + FeedbackDiagnostics.CRASH_RETENTION_MILLIS - 1
            )
        );
        assertTrue(
            FeedbackDiagnostics.isExpired(
                modifiedAt,
                modifiedAt + FeedbackDiagnostics.CRASH_RETENTION_MILLIS
            )
        );
    }

    @Test
    public void utf8TruncationDropsACharacterThatWouldExceedTheByteLimit() {
        assertEquals("A", FeedbackDiagnostics.truncateUtf8("A\uD83D\uDE00B", 4));
        assertEquals("A\uD83D\uDE00", FeedbackDiagnostics.truncateUtf8("A\uD83D\uDE00B", 5));
    }

    @Test
    public void diagnosticsJsonEscapesStackTextAndKeepsBothFields() {
        assertEquals(
            "{\"systemVersion\":\"Pixel 9\\nAndroid 16\",\"lastCrash\":\"bad \\\"value\\\"\"}",
            FeedbackDiagnostics.diagnosticsJson(
                "Pixel 9\nAndroid 16",
                "bad \"value\""
            )
        );
    }

    @Test
    public void crashSummaryStartsWithTheException() {
        String crash = FeedbackDiagnostics.formatCrash(
            new IllegalStateException("diagnostic test")
        );
        assertTrue(crash.startsWith("java.lang.IllegalStateException: diagnostic test"));
        assertTrue(crash.contains("FeedbackDiagnosticsTest"));
    }

    @Test
    public void diagnosticsJsonIncludesWebViewAndDisplayMetricsFields() {
        WebViewCompatHelper.WebViewVersionInfo webViewInfo = WebViewCompatHelper.resolveWebViewVersion(
            "com.google.android.webview",
            "119.0.6045.193",
            ""
        );
        String json = FeedbackDiagnostics.diagnosticsJson(
            "Xiaomi 22041211AC; Android 13 (SDK 33)",
            "",
            webViewInfo,
            1.15f,
            440,
            320
        );
        assertEquals(
            "{\"systemVersion\":\"Xiaomi 22041211AC; Android 13 (SDK 33)\""
                + ",\"lastCrash\":\"\""
                + ",\"webViewPackage\":\"com.google.android.webview\""
                + ",\"webViewVersion\":\"119.0.6045.193\""
                + ",\"webViewMajor\":119"
                + ",\"fontScale\":1.15"
                + ",\"densityDpi\":440"
                + ",\"smallestScreenWidthDp\":320}",
            json
        );
    }

    @Test
    public void diagnosticsJsonHandlesMissingWebViewAndInvalidMetricsSafely() {
        String json = FeedbackDiagnostics.diagnosticsJson(
            "Generic Phone; Android 7 (SDK 24)",
            "",
            null,
            Float.NaN,
            -10,
            -1
        );
        assertEquals(
            "{\"systemVersion\":\"Generic Phone; Android 7 (SDK 24)\""
                + ",\"lastCrash\":\"\""
                + ",\"webViewPackage\":\"\""
                + ",\"webViewVersion\":\"\""
                + ",\"webViewMajor\":-1"
                + ",\"fontScale\":0"
                + ",\"densityDpi\":0"
                + ",\"smallestScreenWidthDp\":0}",
            json
        );
    }
}
