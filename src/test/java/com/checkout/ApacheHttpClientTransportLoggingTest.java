package com.checkout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.sun.net.httpserver.HttpServer;

class ApacheHttpClientTransportLoggingTest {

    private static final String QUERY_VALUE = "jane.doe%40example.com";
    private static final String COOKIE = "session=ck_hardening_77";
    private static final String UNLISTED_HEADER = "X-Unlisted-Header";
    private static final String HEADER_VALUE = "hv_hardening_value_91";
    private static final String REDIRECT_QUERY_VALUE = "rd_hardening_value_37";

    private final SdkAuthorization authorization = new SdkAuthorization(PlatformType.DEFAULT, "sk_test");
    private final List<String> messages = Collections.synchronizedList(new ArrayList<>());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private HttpServer server;
    private Logger transportLogger;
    private AbstractAppender appender;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            final byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.getResponseHeaders().add("Cko-Request-Id", "req_hardening_1");
            exchange.getResponseHeaders().add("Cko-Version", "1.0.0");
            exchange.getResponseHeaders().add("Set-Cookie", COOKIE);
            exchange.getResponseHeaders().add(UNLISTED_HEADER, "unlisted-value");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/loop", exchange -> {
            exchange.getResponseHeaders().add("Location", "/loop?reference=" + REDIRECT_QUERY_VALUE);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/bad-location", exchange -> {
            exchange.getResponseHeaders().add("Location", "http://exa mple.com/?reference=" + REDIRECT_QUERY_VALUE);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();

        appender = new AbstractAppender("capture", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(final LogEvent event) {
                final StringBuilder text = new StringBuilder(event.getMessage().getFormattedMessage());
                for (Throwable t = event.getThrown(); t != null; t = t.getCause()) {
                    text.append("\n").append(t);
                }
                messages.add(text.toString());
            }
        };
        appender.start();
        transportLogger = (Logger) LogManager.getLogger(ApacheHttpClientTransport.class);
        transportLogger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        transportLogger.removeAppender(appender);
        appender.stop();
        server.stop(0);
        executor.shutdownNow();
    }

    private ApacheHttpClientTransport transport() {
        return new ApacheHttpClientTransport(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"),
                "checkoutApi", HttpClientBuilder.create(), executor, new DefaultTransportConfiguration(), mock(CheckoutConfiguration.class));
    }

    private String allMessages() {
        return String.join("\n", messages);
    }

    @Test
    void shouldLogTheRequestPathWithoutTheQueryParameters() {
        final Response response = transport().invokeSync(ClientOperation.QUERY, "payments", authorization, null, null,
                Collections.singletonMap("reference", "jane.doe@example.com"));

        assertEquals(200, response.getStatusCode());
        assertTrue(messages.contains("QUERY: /payments"), allMessages());
        assertFalse(allMessages().contains("jane.doe"), allMessages());
        assertFalse(allMessages().contains("reference="), allMessages());
    }

    @Test
    void shouldLogTheRequestPathWithoutAQueryBuiltIntoThePath() {
        transport().invokeSync(ClientOperation.GET, "payments?reference=" + QUERY_VALUE, authorization, null, null, null);

        assertTrue(messages.contains("GET: /payments"), allMessages());
        assertFalse(allMessages().contains(QUERY_VALUE), allMessages());
    }

    @Test
    void shouldMaskAnEmailAddressInTheLoggedPath() {
        transport().invokeSync(ClientOperation.GET, "customers/jane.doe%40example.com", authorization, null, null, null);

        assertTrue(messages.contains("GET: /customers/***"), allMessages());
        assertFalse(allMessages().contains("jane.doe"), allMessages());
    }

    @Test
    void shouldFormatTheLoggedPath() {
        assertEquals("/customers/***", ApacheHttpClientTransport.loggablePath("/customers/jane.doe%40example.com"));
        assertEquals("/customers/***", ApacheHttpClientTransport.loggablePath("/customers/jane.doe%40EXAMPLE.com"));
        assertEquals("/customers/***/x", ApacheHttpClientTransport.loggablePath("/customers/a@b/x"));
        assertEquals("/customers/***", ApacheHttpClientTransport.loggablePath("/customers/jane%2540example.com"));
        assertEquals("/customers/***", ApacheHttpClientTransport.loggablePath("/customers/jane%252540example.com"));
        assertEquals("/customers/***", ApacheHttpClientTransport.loggablePath("/customers/jane%EF%BC%A0example.com"));
        assertEquals("/customers/***", ApacheHttpClientTransport.loggablePath("/customers/jane\uff20example.com"));
        assertEquals("/customers/***", ApacheHttpClientTransport.loggablePath("/customers/jane\ufe6bexample.com"));
        assertEquals("/customers/***", ApacheHttpClientTransport.loggablePath("/customers/jane%EF%B9%ABexample.com"));
        assertEquals("/customers/***", ApacheHttpClientTransport.loggablePath("/customers/jane%25252525252540x"));
        assertEquals("/customers/cus_1%25", ApacheHttpClientTransport.loggablePath("/customers/cus_1%25"));
        assertEquals("/customers/cus_%zz", ApacheHttpClientTransport.loggablePath("/customers/cus_%zz"));
        assertEquals("/payments/pay_1", ApacheHttpClientTransport.loggablePath("/payments/pay_1"));
        assertEquals("/a%E2%80%AEb", ApacheHttpClientTransport.loggablePath("/a\u202eb"));
        assertEquals("/a%E2%80%A8b%0D%0A", ApacheHttpClientTransport.loggablePath("/a\u2028b\r\n"));
        assertEquals("/a%C2%85%00", ApacheHttpClientTransport.loggablePath("/a\u0085\u0000"));
        assertEquals("/%0D%0A", ApacheHttpClientTransport.loggablePath("/%0D%0A"));
        assertEquals("/caf\u00e9", ApacheHttpClientTransport.loggablePath("/caf\u00e9"));
        assertEquals("/a%E2%80%A9b", ApacheHttpClientTransport.loggablePath("/a\u2029b"));
        assertEquals("/a\u00a0b", ApacheHttpClientTransport.loggablePath("/a\u00a0b"));
        assertEquals("/files/***/x", ApacheHttpClientTransport.loggablePath("/files/release@v2/x"));
        assertEquals("/files/f%2525F0%25259F%252598%252580",
                ApacheHttpClientTransport.loggablePath("/files/f%2525F0%25259F%252598%252580"));
        assertEquals("/files/\uD83D\uDE00", ApacheHttpClientTransport.loggablePath("/files/\uD83D\uDE00"));
        assertEquals("/customers/***", ApacheHttpClientTransport.loggablePath("/customers/\uD83D\uDE00%252540x"));
        assertEquals("", ApacheHttpClientTransport.loggablePath(""));
        assertEquals(null, ApacheHttpClientTransport.loggablePath(null));
    }

    @Test
    void shouldEscapeControlAndFormatCharactersInTheLoggedResponseHeaders() throws Exception {
        final byte[] value = "req_\u001b[2J\u0007\u0000\u202ex".getBytes(StandardCharsets.UTF_8);
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            final Thread thread = new Thread(() -> {
                try (Socket client = socket.accept()) {
                    final InputStream in = client.getInputStream();
                    final StringBuilder head = new StringBuilder();
                    int read;
                    while (head.indexOf("\r\n\r\n") < 0 && (read = in.read()) != -1) {
                        head.append((char) read);
                    }
                    final OutputStream out = client.getOutputStream();
                    out.write("HTTP/1.1 204 No Content\r\nCko-Request-Id: ".getBytes(StandardCharsets.US_ASCII));
                    out.write(value);
                    out.write("\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                } catch (final IOException ignore) {
                    // the test fails on the client side
                }
            });
            thread.setDaemon(true);
            thread.start();
            new ApacheHttpClientTransport(URI.create("http://127.0.0.1:" + socket.getLocalPort() + "/"),
                    "checkoutApi", HttpClientBuilder.create(), executor, new DefaultTransportConfiguration(), mock(CheckoutConfiguration.class))
                    .invokeSync(ClientOperation.GET, "payments", authorization, null, null, null);
        }

        final String responseLine = messages.stream().filter(it -> it.startsWith("Response: ")).findFirst().orElse("");
        assertTrue(responseLine.startsWith("Response: 204 ["), allMessages());
        assertTrue(responseLine.contains("req_%1B[2J%07%00"), responseLine);
        responseLine.codePoints().forEach(c -> {
            final int type = Character.getType(c);
            assertFalse(Character.isISOControl(c) || type == Character.FORMAT, responseLine);
        });
    }

    @Test
    void shouldLogOnlyAllowlistedResponseHeaders() {
        transport().invokeSync(ClientOperation.GET, "payments/pay_1", authorization, null, null, null);

        // com.sun.net.httpserver sends header names as "Cko-request-id", so names are compared in lower case.
        final String responseLine = messages.stream().filter(it -> it.startsWith("Response: ")).findFirst().orElse("");
        final String lowerCase = responseLine.toLowerCase(Locale.ROOT);
        final String everything = allMessages().toLowerCase(Locale.ROOT);
        assertTrue(responseLine.startsWith("Response: 200 ["), allMessages());
        assertTrue(lowerCase.contains("cko-request-id: req_hardening_1"), responseLine);
        assertTrue(lowerCase.contains("cko-version: 1.0.0"), responseLine);
        assertTrue(lowerCase.contains("content-type: application/json"), responseLine);
        assertTrue(lowerCase.contains("content-length: 2"), responseLine);
        assertTrue(lowerCase.contains("date: "), responseLine);
        assertFalse(everything.contains(COOKIE), allMessages());
        assertFalse(everything.contains("set-cookie"), allMessages());
        assertFalse(everything.contains(UNLISTED_HEADER.toLowerCase(Locale.ROOT)), allMessages());
        assertFalse(everything.contains("unlisted-value"), allMessages());
    }

    /**
     * Custom headers from name and value pairs, in order.
     */
    private static IHeaders headers(final String... namesAndValues) {
        if (namesAndValues.length % 2 != 0) {
            throw new IllegalArgumentException("headers takes name and value pairs");
        }
        final Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < namesAndValues.length; i += 2) {
            map.put(namesAndValues[i], namesAndValues[i + 1]);
        }
        return () -> map;
    }

    private String requestLine() {
        return messages.stream().filter(it -> it.startsWith("Request: ")).findFirst().orElse("");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Authorization", "authorization", "AUTHORIZATION", "AuThOrIzAtIoN", "Signature",
            "signature", "SIGNATURE", "\u017Fignature"})
    void shouldNotLogACredentialHeaderWhateverTheCaseOfItsName(final String name) {
        transport().invokeSync(ClientOperation.GET, "payments/pay_1", authorization, null, null, null,
                headers(name, HEADER_VALUE));

        assertTrue(requestLine().startsWith("Request: ["), allMessages());
        assertFalse(allMessages().contains(HEADER_VALUE), allMessages());
        assertFalse(allMessages().contains("sk_test"), allMessages());
        assertFalse(requestLine().toLowerCase(Locale.ROOT).contains(name.toLowerCase(Locale.ROOT)), requestLine());
    }

    @Test
    void shouldLogTheNameButNotTheValueOfAHeaderTheSdkDoesNotSet() {
        transport().invokeSync(ClientOperation.GET, "payments/pay_1", authorization, null, null, null,
                headers("Encryption-Key", HEADER_VALUE, "Cookie", "c_" + HEADER_VALUE, "if-match", "e_" + HEADER_VALUE,
                        "Proxy-Authorization", "p_" + HEADER_VALUE));

        final String requestLine = requestLine();
        assertFalse(allMessages().contains(HEADER_VALUE), allMessages());
        assertTrue(requestLine.contains("Encryption-Key: ***"), requestLine);
        assertTrue(requestLine.contains("Cookie: ***"), requestLine);
        assertTrue(requestLine.contains("if-match: ***"), requestLine);
        assertTrue(requestLine.contains("Proxy-Authorization: ***"), requestLine);
    }

    @Test
    void shouldLogTheValuesOfTheHeadersTheSdkSets() {
        transport().invokeSync(ClientOperation.POST, "payments", authorization, null, "idem_hardening_1", null);

        final String requestLine = requestLine();
        assertTrue(requestLine.contains("User-Agent: checkout-sdk-java/"), requestLine);
        assertTrue(requestLine.contains("Accept: application/json"), requestLine);
        assertTrue(requestLine.contains("Cko-Idempotency-Key: idem_hardening_1"), requestLine);
    }

    @Test
    void shouldEscapeControlAndFormatCharactersInTheLoggedRequestHeaders() {
        transport().invokeSync(ClientOperation.POST, "payments", authorization, null,
                "idem_\u001b[2J\u0007\u0000\u007f\u0085\u2028\u2029\u202e\ufeffx", null,
                headers("X-\u202eName\r\n", "v"));

        final String requestLine = requestLine();
        assertTrue(requestLine.contains("Cko-Idempotency-Key: idem_%1B[2J%07%00%7F%C2%85%E2%80%A8%E2%80%A9%E2%80%AE%EF%BB%BFx"),
                requestLine);
        assertTrue(requestLine.contains("X-%E2%80%AEName%0D%0A: ***"), requestLine);
        requestLine.codePoints().forEach(c -> {
            final int type = Character.getType(c);
            assertFalse(Character.isISOControl(c) || type == Character.FORMAT || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR, requestLine);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"loop", "bad-location"})
    void shouldLogAFailedRequestWithoutTheExceptionMessage(final String path) {
        final Response response = transport().invokeSync(ClientOperation.GET, path, authorization, null, null, null);

        assertEquals(new DefaultTransportConfiguration().getDefaultHttpStatusCode(), response.getStatusCode());
        final String error = messages.stream()
                .filter(it -> it.startsWith("Exception occurred during the execution of the client"))
                .findFirst().orElse("");
        assertTrue(error.contains("org.apache.http.client.ClientProtocolException"), allMessages());
        assertFalse(allMessages().contains(REDIRECT_QUERY_VALUE), allMessages());
        assertFalse(allMessages().contains("reference="), allMessages());
        assertFalse(allMessages().contains("127.0.0.1"), allMessages());
        assertFalse(allMessages().contains("exa mple"), allMessages());
    }

    @Test
    void shouldLogAFailedConnectionWithoutTheExceptionMessage() throws IOException {
        final int port;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        new ApacheHttpClientTransport(URI.create("http://127.0.0.1:" + port + "/"), "checkoutApi",
                HttpClientBuilder.create(), executor, new DefaultTransportConfiguration(), mock(CheckoutConfiguration.class))
                .invokeSync(ClientOperation.GET, "payments", authorization, null, null, null);

        final String error = messages.stream()
                .filter(it -> it.startsWith("Exception occurred during the execution of the client"))
                .findFirst().orElse("");
        assertTrue(error.contains("HttpHostConnectException"), allMessages());
        assertFalse(error.contains("127.0.0.1"), allMessages());
        assertFalse(error.contains(String.valueOf(port)), allMessages());
    }

    /**
     * A header value with a line break is sent as one header line: httpcore turns CR and LF into spaces.
     */
    @ParameterizedTest
    @ValueSource(strings = {"v\r\nX-Extra: 1", "v\rX-Extra: 1", "v\nX-Extra: 1", "v\r\n X-Extra: 1"})
    void shouldNotSendALineBreakOfAHeaderValue(final String value) throws Exception {
        final StringBuilder head = new StringBuilder();
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            final Thread thread = new Thread(() -> {
                try (Socket client = socket.accept()) {
                    final InputStream in = client.getInputStream();
                    int read;
                    while (head.indexOf("\r\n\r\n") < 0 && (read = in.read()) != -1) {
                        head.append((char) read);
                    }
                    final OutputStream out = client.getOutputStream();
                    out.write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                } catch (final IOException ignore) {
                    // the test fails on the client side
                }
            });
            thread.setDaemon(true);
            thread.start();
            final Response response = new ApacheHttpClientTransport(URI.create("http://127.0.0.1:" + socket.getLocalPort() + "/"),
                    "checkoutApi", HttpClientBuilder.create(), executor, new DefaultTransportConfiguration(), mock(CheckoutConfiguration.class))
                    .invokeSync(ClientOperation.GET, "payments", new SdkAuthorization(PlatformType.CUSTOM, value), null, null, null,
                            headers("X-Custom", value));
            thread.join(5000);
            assertFalse(thread.isAlive(), "server thread did not end");
            assertEquals(204, response.getStatusCode(), allMessages());
        }

        for (final String line : head.toString().split("\r\n")) {
            assertFalse(line.toLowerCase(Locale.ROOT).startsWith("x-extra"), head.toString());
            assertFalse(line.contains("\r") || line.contains("\n"), head.toString());
        }
        final String lower = head.toString().toLowerCase(Locale.ROOT);
        assertTrue(lower.contains("\r\nx-custom: v"), head.toString());
        assertTrue(lower.contains("\r\nauthorization: v"), head.toString());
    }

    @Test
    void shouldLogTheTelemetryHeaderValue() {
        final CheckoutConfiguration configuration = mock(CheckoutConfiguration.class);
        when(configuration.isTelemetryEnabled()).thenReturn(true);
        new ApacheHttpClientTransport(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"),
                "checkoutApi", HttpClientBuilder.create(), executor, new DefaultTransportConfiguration(), configuration)
                .invokeSync(ClientOperation.GET, "payments/pay_1", authorization, null, null, null);

        final String requestLine = requestLine();
        assertTrue(requestLine.contains("cko-sdk-telemetry: {"), requestLine);
        assertFalse(requestLine.contains("cko-sdk-telemetry: ***"), requestLine);
    }

    @Test
    void shouldListTheExceptionClassesWithoutTheirMessages() {
        final IOException cause = new IOException("cause text");
        final IllegalStateException exception = new IllegalStateException("outer text", cause);

        assertEquals("java.lang.IllegalStateException, caused by java.io.IOException",
                ApacheHttpClientTransport.exceptionClasses(exception));
    }

    @Test
    void shouldListAtMostTenCausesOfALongOrCyclicChain() {
        final Throwable[] chain = new Throwable[12];
        chain[11] = new IOException("last");
        for (int i = 10; i >= 0; i--) {
            chain[i] = new IOException("level " + i, chain[i + 1]);
        }
        final Throwable first = new IllegalStateException("a");
        final Throwable second = new IllegalArgumentException("b", first);
        first.initCause(second);

        final String longChain = ApacheHttpClientTransport.exceptionClasses(chain[0]);
        final String cycle = ApacheHttpClientTransport.exceptionClasses(first);

        assertEquals(11, longChain.split(", caused by ", -1).length, longChain);
        assertEquals(11, cycle.split(", caused by ", -1).length, cycle);
        assertTrue(cycle.startsWith("java.lang.IllegalStateException, caused by java.lang.IllegalArgumentException"), cycle);
    }

    @Test
    void shouldNotLogTheValueOfACustomHeaderThatReplacesAnSdkHeader() {
        transport().invokeSync(ClientOperation.POST, "payments", authorization, null, "idem_hardening_1", null,
                headers("Accept", "a_" + HEADER_VALUE, "user-agent", "u_" + HEADER_VALUE,
                        "cko-sdk-telemetry", "t_" + HEADER_VALUE, "Cko-Idempotency-\u212Aey", "k_" + HEADER_VALUE));

        final String requestLine = requestLine();
        assertFalse(allMessages().contains(HEADER_VALUE), allMessages());
        assertFalse(allMessages().contains("idem_hardening_1"), allMessages());
        assertTrue(requestLine.contains("Accept: ***"), requestLine);
        assertTrue(requestLine.contains("user-agent: ***"), requestLine);
        assertTrue(requestLine.contains("cko-sdk-telemetry: ***"), requestLine);
    }

    @Test
    void shouldNotLogACustomHeaderValueWhenTheSameRequestIsSentAgain() {
        final CheckoutConfiguration configuration = mock(CheckoutConfiguration.class);
        when(configuration.getResilience4jConfiguration()).thenReturn(Resilience4jConfiguration.builder()
                .withRetry(io.github.resilience4j.retry.RetryConfig.<Response>custom()
                        .maxAttempts(2)
                        .waitDuration(java.time.Duration.ofMillis(1))
                        .retryOnResult(response -> true)
                        .build())
                .build());
        new ApacheHttpClientTransport(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"),
                "checkoutApi", HttpClientBuilder.create(), executor, new DefaultTransportConfiguration(), configuration)
                .invokeSync(ClientOperation.POST, "payments", authorization, null, "idem_hardening_2", null,
                        headers("Accept", "a_" + HEADER_VALUE, "X-Custom", "x_" + HEADER_VALUE));

        final List<String> requestLines = new ArrayList<>();
        messages.stream().filter(it -> it.startsWith("Request: ")).forEach(requestLines::add);
        assertEquals(2, requestLines.size(), allMessages());
        for (final String requestLine : requestLines) {
            assertTrue(requestLine.contains("Cko-Idempotency-Key: idem_hardening_2"), requestLine);
            assertTrue(requestLine.contains("Accept: ***"), requestLine);
            assertTrue(requestLine.contains("X-Custom: ***"), requestLine);
        }
        assertFalse(allMessages().contains(HEADER_VALUE), allMessages());
    }

    /**
     * Format characters of recent Unicode versions are escaped whatever the Unicode version of the JDK.
     */
    @ParameterizedTest
    @ValueSource(ints = {0x00AD, 0x0600, 0x061C, 0x06DD, 0x070F, 0x0890, 0x0891, 0x08E2, 0x180E, 0x200B, 0x200F, 0x202A,
            0x2060, 0x2064, 0x2066, 0x2069, 0x206F, 0xFEFF, 0xFFF9, 0xFFFB, 0x110BD, 0x110CD, 0x13430, 0x1343F, 0x1BCA0,
            0x1BCA3, 0x1D173, 0x1D17A, 0xE0001, 0xE0020, 0xE007F})
    void shouldEscapeEveryUnicodeFormatCharacter(final int codePoint) {
        final String character = new String(Character.toChars(codePoint));
        final StringBuilder expected = new StringBuilder("a");
        for (final byte b : character.getBytes(StandardCharsets.UTF_8)) {
            expected.append('%').append(String.format("%02X", b & 0xFF));
        }
        expected.append('b');

        assertEquals(expected.toString(), ApacheHttpClientTransport.escapeForLog("a" + character + "b"));
    }

}
