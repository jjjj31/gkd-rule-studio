package com.gkdrulebuilder.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public class BridgeHttpHelperTest {
    @Test
    public void clampsTimeoutWithinExpectedBounds() {
        assertEquals(BridgeHttpHelper.MIN_TIMEOUT_MS, BridgeHttpHelper.clampTimeoutMs(-100));
        assertEquals(BridgeHttpHelper.MIN_TIMEOUT_MS, BridgeHttpHelper.clampTimeoutMs(0));
        assertEquals(BridgeHttpHelper.MIN_TIMEOUT_MS, BridgeHttpHelper.clampTimeoutMs(1200));
        assertEquals(15000, BridgeHttpHelper.clampTimeoutMs(15000));
        assertEquals(BridgeHttpHelper.MAX_TIMEOUT_MS, BridgeHttpHelper.clampTimeoutMs(999999));
    }

    @Test
    public void detectsRetriableNetworkAborts() {
        assertFalse(BridgeHttpHelper.isRetriableNetworkAbort(null));
        assertFalse(BridgeHttpHelper.isRetriableNetworkAbort(new IOException((String) null)));
        assertFalse(BridgeHttpHelper.isRetriableNetworkAbort(new IOException("HTTP 400")));
        assertTrue(BridgeHttpHelper.isRetriableNetworkAbort(new IOException("Software caused connection abort")));
        assertTrue(BridgeHttpHelper.isRetriableNetworkAbort(new IOException("Connection reset by peer")));
        assertTrue(BridgeHttpHelper.isRetriableNetworkAbort(new IOException("Broken pipe")));
    }

    @Test
    public void rejectsInvalidUrlsAndUnsupportedMethods() throws Exception {
        assertIllegalArgument(() ->
            BridgeHttpHelper.executeJsonRequest("GET", "", null, null, 5000, null)
        );
        assertIllegalArgument(() ->
            BridgeHttpHelper.executeJsonRequest("GET", "file:///etc/passwd", null, null, 5000, null)
        );
        assertIllegalArgument(() ->
            BridgeHttpHelper.executeJsonRequest("DELETE", "http://127.0.0.1:8080/models", null, null, 5000, null)
        );
    }

    @Test
    public void getJsonFetchesModelsPayloadWithHeadersAndPreservesGetMethod() throws Exception {
        final String responseJson = "{\"object\":\"list\",\"data\":[{\"id\":\"gpt-4o\"},{\"id\":\"deepseek-chat\"}]}";
        try (TestHttpServer server = TestHttpServer.startSingleRequest(200, "OK", responseJson)) {
            String url = server.baseUrl() + "/v1/models";
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Authorization", "Bearer sk-test-123");
            headers.put("X-Client", "gkd-rule-studio");
            AtomicReference<HttpURLConnection> activeConnection = new AtomicReference<>();

            BridgeHttpHelper.HttpResult result = BridgeHttpHelper.executeJsonRequest(
                "get",
                url,
                headers,
                null,
                10000,
                activeConnection
            );

            RecordedRequest req = server.awaitRequest();
            assertEquals("GET", req.method);
            assertEquals("/v1/models", req.path);
            assertEquals("Bearer sk-test-123", req.headers.get("authorization"));
            assertEquals("gkd-rule-studio", req.headers.get("x-client"));
            assertEquals("", req.body);
            assertTrue(result.ok);
            assertEquals(200, result.status);
            assertEquals("", result.error);
            assertEquals(responseJson, result.body);
            assertNull(activeConnection.get());
        }
    }

    @Test
    public void getJsonReturnsHttpErrorBodyOn4xxAnd5xx() throws Exception {
        String unauthorizedJson = "{\"error\":{\"message\":\"invalid api key\"}}";
        try (TestHttpServer server = TestHttpServer.startSingleRequest(401, "Unauthorized", unauthorizedJson)) {
            BridgeHttpHelper.HttpResult unauthorized = BridgeHttpHelper.executeJsonRequest(
                "GET",
                server.baseUrl() + "/v1/models",
                null,
                null,
                5000,
                null
            );
            assertFalse(unauthorized.ok);
            assertEquals(401, unauthorized.status);
            assertEquals("HTTP 401", unauthorized.error);
            assertEquals(unauthorizedJson, unauthorized.body);
        }

        try (TestHttpServer server = TestHttpServer.startSingleRequest(502, "Bad Gateway", "bad gateway")) {
            BridgeHttpHelper.HttpResult gatewayError = BridgeHttpHelper.executeJsonRequest(
                "GET",
                server.baseUrl() + "/v1/models",
                null,
                null,
                5000,
                null
            );
            assertFalse(gatewayError.ok);
            assertEquals(502, gatewayError.status);
            assertEquals("HTTP 502", gatewayError.error);
            assertEquals("bad gateway", gatewayError.body);
        }
    }

    @Test
    public void postJsonSendsUtf8BodyAndReadsResponse() throws Exception {
        String responseJson = "{\"id\":\"chatcmpl-1\"}";
        String requestBody = "{\"model\":\"gpt-4o\",\"prompt\":\"跳过广告\"}";
        try (TestHttpServer server = TestHttpServer.startSingleRequest(200, "OK", responseJson)) {
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Content-Type", "application/json");

            BridgeHttpHelper.HttpResult result = BridgeHttpHelper.executeJsonRequest(
                "POST",
                server.baseUrl() + "/v1/chat/completions",
                headers,
                requestBody,
                10000,
                null
            );

            RecordedRequest req = server.awaitRequest();
            assertEquals("POST", req.method);
            assertEquals("/v1/chat/completions", req.path);
            assertEquals("application/json", req.headers.get("content-type"));
            assertEquals(requestBody, req.body);
            assertTrue(result.ok);
            assertEquals(200, result.status);
            assertEquals(responseJson, result.body);
        }
    }

    @Test
    public void readStreamHandlesNullAndUtf8Lines() throws Exception {
        assertEquals("", BridgeHttpHelper.readStream(null));
        ByteArrayInputStream stream = new ByteArrayInputStream(
            "line1\n中文\n".getBytes(StandardCharsets.UTF_8)
        );
        assertEquals("line1\n中文", BridgeHttpHelper.readStream(stream));
    }

    @Test
    public void gatesWebViewCallbacksOnBridgeAndHostLifecycle() {
        assertTrue(BridgeHttpHelper.canDeliverWebViewCallback(false, true, false, false));
        assertFalse(BridgeHttpHelper.canDeliverWebViewCallback(true, true, false, false));
        assertFalse(BridgeHttpHelper.canDeliverWebViewCallback(false, false, false, false));
        assertFalse(BridgeHttpHelper.canDeliverWebViewCallback(false, true, true, false));
        assertFalse(BridgeHttpHelper.canDeliverWebViewCallback(false, true, false, true));
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static void assertIllegalArgument(ThrowingRunnable action) throws Exception {
        try {
            action.run();
            fail("Expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage() != null && !expected.getMessage().isEmpty());
        }
    }

    private static final class RecordedRequest {
        final String method;
        final String path;
        final Map<String, String> headers;
        final String body;

        RecordedRequest(String method, String path, Map<String, String> headers, String body) {
            this.method = method;
            this.path = path;
            this.headers = headers;
            this.body = body;
        }
    }

    private static final class TestHttpServer implements AutoCloseable {
        private final ServerSocket serverSocket;
        private final Thread worker;
        private final AtomicReference<RecordedRequest> recorded = new AtomicReference<>();
        private final AtomicReference<Throwable> workerError = new AtomicReference<>();

        private TestHttpServer(ServerSocket serverSocket, int statusCode, String reason, String responseBody) {
            this.serverSocket = serverSocket;
            this.worker = new Thread(() -> {
                try (Socket socket = serverSocket.accept()) {
                    RecordedRequest req = readHttpRequest(socket.getInputStream());
                    recorded.set(req);
                    byte[] bodyBytes = responseBody.getBytes(StandardCharsets.UTF_8);
                    String header = "HTTP/1.1 " + statusCode + " " + reason + "\r\n"
                        + "Content-Type: application/json; charset=utf-8\r\n"
                        + "Content-Length: " + bodyBytes.length + "\r\n"
                        + "Connection: close\r\n\r\n";
                    OutputStream out = socket.getOutputStream();
                    out.write(header.getBytes(StandardCharsets.US_ASCII));
                    out.write(bodyBytes);
                    out.flush();
                } catch (Throwable t) {
                    workerError.set(t);
                }
            }, "test-http-server");
            this.worker.setDaemon(true);
            this.worker.start();
        }

        static TestHttpServer startSingleRequest(int statusCode, String reason, String responseBody)
            throws IOException {
            ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
            return new TestHttpServer(socket, statusCode, reason, responseBody);
        }

        String baseUrl() {
            return "http://127.0.0.1:" + serverSocket.getLocalPort();
        }

        RecordedRequest awaitRequest() throws Exception {
            worker.join(5000);
            if (workerError.get() != null) {
                throw new AssertionError("Test HTTP server failed", workerError.get());
            }
            return recorded.get();
        }

        @Override
        public void close() throws IOException {
            serverSocket.close();
        }

        private static RecordedRequest readHttpRequest(InputStream raw) throws IOException {
            BufferedInputStream in = new BufferedInputStream(raw);
            String requestLine = readAsciiLine(in);
            String[] parts = requestLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "";
            String path = parts.length > 1 ? parts[1] : "";

            Map<String, String> headers = new LinkedHashMap<>();
            int contentLength = 0;
            while (true) {
                String line = readAsciiLine(in);
                if (line.isEmpty()) break;
                int colon = line.indexOf(':');
                if (colon > 0) {
                    String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                    String value = line.substring(colon + 1).trim();
                    headers.put(name, value);
                    if ("content-length".equals(name)) {
                        contentLength = Integer.parseInt(value);
                    }
                }
            }

            String body = "";
            if (contentLength > 0) {
                byte[] buf = new byte[contentLength];
                int offset = 0;
                while (offset < contentLength) {
                    int n = in.read(buf, offset, contentLength - offset);
                    if (n < 0) break;
                    offset += n;
                }
                body = new String(buf, 0, offset, StandardCharsets.UTF_8);
            }
            return new RecordedRequest(method, path, headers, body);
        }

        private static String readAsciiLine(InputStream in) throws IOException {
            StringBuilder sb = new StringBuilder();
            int b;
            while ((b = in.read()) != -1) {
                if (b == '\n') break;
                if (b != '\r') sb.append((char) b);
            }
            return sb.toString();
        }
    }
}
