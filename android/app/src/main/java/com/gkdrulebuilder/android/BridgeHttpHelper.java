package com.gkdrulebuilder.android;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Pure Java HTTP helper shared by {@code AndroidBridge.getJson} and
 * {@code AndroidBridge.postJson}.
 *
 * Kept free of android.* and org.json.* dependencies so JUnit 4 tests run directly on the JVM.
 */
public final class BridgeHttpHelper {
    public static final int MIN_TIMEOUT_MS = 5000;
    public static final int MAX_TIMEOUT_MS = 300000;

    private BridgeHttpHelper() {}

    public static final class HttpResult {
        public final boolean ok;
        public final int status;
        public final String body;
        public final String error;

        public HttpResult(boolean ok, int status, String body, String error) {
            this.ok = ok;
            this.status = status;
            this.body = body == null ? "" : body;
            this.error = error == null ? "" : error;
        }
    }

    public static int clampTimeoutMs(int timeoutMs) {
        return Math.max(MIN_TIMEOUT_MS, Math.min(timeoutMs, MAX_TIMEOUT_MS));
    }

    public static boolean isRetriableNetworkAbort(Throwable cause) {
        if (cause == null) return false;
        String message = cause.getMessage();
        if (message == null) return false;
        String lower = message.toLowerCase(Locale.ROOT);
        return lower.contains("software caused connection abort")
            || lower.contains("connection reset")
            || lower.contains("broken pipe");
    }

    public static boolean canDeliverWebViewCallback(
        boolean bridgeClosed,
        boolean hasWebView,
        boolean hostFinishing,
        boolean hostDestroyed
    ) {
        return !bridgeClosed && hasWebView && !hostFinishing && !hostDestroyed;
    }

    public static HttpResult executeJsonRequest(
        String method,
        String urlValue,
        Map<String, String> headers,
        String bodyJson,
        int timeoutMs,
        AtomicReference<HttpURLConnection> activeConnection
    ) throws Exception {
        String normalizedMethod = normalizeMethod(method);
        URL url = parseHttpUrl(urlValue);
        int safeTimeoutMs = clampTimeoutMs(timeoutMs);

        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        if (activeConnection != null) {
            activeConnection.set(connection);
        }
        try {
            connection.setRequestMethod(normalizedMethod);
            connection.setConnectTimeout(safeTimeoutMs);
            connection.setReadTimeout(safeTimeoutMs);
            connection.setInstanceFollowRedirects("GET".equals(normalizedMethod));

            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    String key = entry.getKey();
                    if (key != null && !key.isEmpty()) {
                        connection.setRequestProperty(
                            key,
                            entry.getValue() == null ? "" : entry.getValue()
                        );
                    }
                }
            }

            if ("POST".equals(normalizedMethod)) {
                connection.setDoOutput(true);
                byte[] bytes = (bodyJson == null ? "" : bodyJson).getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream outputStream = connection.getOutputStream()) {
                    outputStream.write(bytes);
                }
            }

            int status = connection.getResponseCode();
            InputStream stream = status >= 200 && status < 400
                ? connection.getInputStream()
                : connection.getErrorStream();
            String body = readStream(stream);
            boolean ok = status >= 200 && status < 300;
            return new HttpResult(ok, status, body, ok ? "" : ("HTTP " + status));
        } finally {
            if (activeConnection != null) {
                activeConnection.compareAndSet(connection, null);
            }
            connection.disconnect();
        }
    }

    static String readStream(InputStream stream) throws Exception {
        if (stream == null) return "";
        StringBuilder builder = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
            new InputStreamReader(stream, StandardCharsets.UTF_8)
        )) {
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line).append('\n');
            }
        }
        return builder.toString().trim();
    }

    private static String normalizeMethod(String method) {
        String normalized = method == null ? "" : method.trim().toUpperCase(Locale.ROOT);
        if ("GET".equals(normalized) || "POST".equals(normalized)) {
            return normalized;
        }
        throw new IllegalArgumentException("不支持的请求方法: " + method);
    }

    private static URL parseHttpUrl(String urlValue) throws Exception {
        String trimmed = urlValue == null ? "" : urlValue.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("请求地址不能为空");
        }
        URL url = new URL(trimmed);
        String protocol = url.getProtocol();
        if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol)) {
            throw new IllegalArgumentException("仅支持 HTTP/HTTPS 请求");
        }
        return url;
    }
}
