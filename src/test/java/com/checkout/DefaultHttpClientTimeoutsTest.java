package com.checkout;

import static com.checkout.TestHelper.VALID_DEFAULT_SK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import org.apache.http.HttpRequestInterceptor;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.Configurable;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.client.methods.HttpUriRequest;
import org.apache.http.client.protocol.HttpClientContext;
import org.apache.http.config.SocketConfig;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClientBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mockito;

import com.sun.net.httpserver.HttpServer;

/**
 * Timeouts of the HTTP client: the builder the SDK creates has bounded connect, connection request and socket
 * timeouts, used by the API and the OAuth token requests; a builder given through
 * {@link AbstractCheckoutSdkBuilder#httpClientBuilder(HttpClientBuilder)} is used unchanged, and an OAuth token request
 * with a client that does not bound every wait is aborted at its deadline.
 */
class DefaultHttpClientTimeoutsTest {

    private static final int CONNECT_TIMEOUT = 10_000;
    private static final int CONNECTION_REQUEST_TIMEOUT = 60_000;
    private static final int SOCKET_TIMEOUT = 60_000;

    private static RequestConfig configOf(final HttpClientBuilder httpClientBuilder) throws IOException {
        try (CloseableHttpClient client = httpClientBuilder.build()) {
            return ((Configurable) client).getConfig();
        }
    }

    private static void assertDefaultTimeouts(final RequestConfig config) {
        assertEquals(CONNECT_TIMEOUT, config.getConnectTimeout());
        assertEquals(CONNECTION_REQUEST_TIMEOUT, config.getConnectionRequestTimeout());
        assertEquals(SOCKET_TIMEOUT, config.getSocketTimeout());
    }

    @Test
    void shouldSetTheDefaultTimeoutsOnTheHttpClientTheSdkCreates() throws IOException {
        assertDefaultTimeouts(configOf(CheckoutSdk.builder().staticKeys().httpClientBuilder));
        assertDefaultTimeouts(configOf(CheckoutSdk.builder().oAuth().httpClientBuilder));
        assertDefaultTimeouts(configOf(new CheckoutPreviousSdkBuilder().staticKeys().httpClientBuilder));
    }

    @Test
    void shouldKeepTheDefaultTimeoutsAfterTheSdkIsBuilt() throws IOException {
        final CheckoutSdkBuilder.CheckoutStaticKeysSdkBuilder builder = CheckoutSdk.builder().staticKeys();
        builder.secretKey(VALID_DEFAULT_SK)
                .environment(Environment.SANDBOX)
                .environmentSubdomain("123dmain")
                .build();

        assertDefaultTimeouts(configOf(builder.httpClientBuilder));
    }

    @Test
    void shouldUseACustomHttpClientBuilderWithoutTheDefaultTimeouts() throws IOException {
        final HttpClientBuilder custom = HttpClientBuilder.create();
        final CheckoutSdkBuilder.CheckoutStaticKeysSdkBuilder builder = CheckoutSdk.builder().staticKeys();
        builder.secretKey(VALID_DEFAULT_SK)
                .environment(Environment.SANDBOX)
                .environmentSubdomain("123dmain")
                .httpClientBuilder(custom)
                .build();

        assertSame(custom, builder.httpClientBuilder);
        final RequestConfig config = configOf(custom);
        assertEquals(RequestConfig.DEFAULT.getConnectTimeout(), config.getConnectTimeout());
        assertEquals(RequestConfig.DEFAULT.getConnectionRequestTimeout(), config.getConnectionRequestTimeout());
        assertEquals(RequestConfig.DEFAULT.getSocketTimeout(), config.getSocketTimeout());
    }

    @Test
    void shouldKeepTheRequestConfigurationOfACustomHttpClientBuilder() throws IOException {
        final RequestConfig merchantConfig = RequestConfig.custom().setSocketTimeout(1234).build();
        final HttpClientBuilder custom = HttpClientBuilder.create().setDefaultRequestConfig(merchantConfig);
        final CheckoutSdkBuilder.CheckoutStaticKeysSdkBuilder builder = CheckoutSdk.builder().staticKeys();
        builder.secretKey(VALID_DEFAULT_SK)
                .environment(Environment.SANDBOX)
                .environmentSubdomain("123dmain")
                .httpClientBuilder(custom)
                .build();

        final RequestConfig config = configOf(builder.httpClientBuilder);
        assertEquals(1234, config.getSocketTimeout());
        assertEquals(RequestConfig.DEFAULT.getConnectTimeout(), config.getConnectTimeout());
        assertEquals(RequestConfig.DEFAULT.getConnectionRequestTimeout(), config.getConnectionRequestTimeout());
    }

    // Builds against a local server without a subdomain, so the legacy domain switch is needed here.
    @Test
    @SuppressWarnings("deprecation")
    void shouldSendTheOAuthTokenAndApiRequestsWithTheDefaultTimeouts() throws IOException {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            final String body = exchange.getRequestURI().getPath().endsWith("/connect/token")
                    ? "{\"access_token\":\"tok_1\",\"token_type\":\"Bearer\",\"expires_in\":3600}"
                    : "{}";
            final byte[] response = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        server.start();
        try {
            final URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
            final List<String> paths = Collections.synchronizedList(new ArrayList<>());
            final List<RequestConfig> configs = Collections.synchronizedList(new ArrayList<>());
            final CheckoutSdkBuilder.CheckoutOAuthSdkBuilder builder = CheckoutSdk.builder().oAuth();
            builder.httpClientBuilder.addInterceptorFirst((HttpRequestInterceptor) (request, context) -> {
                paths.add(((HttpUriRequest) request).getURI().getPath());
                configs.add(HttpClientContext.adapt(context).getRequestConfig());
            });

            final CheckoutApi checkoutApi = builder
                    .clientCredentials("client_id", "client_secret")
                    .environment(CustomEnvironment.builder()
                            .checkoutApi(base)
                            .filesApi(base)
                            .transfersApi(base)
                            .balancesApi(base)
                            .forwardApi(base)
                            .identityApi(base)
                            .oAuthAuthorizationApi(base.resolve("connect/token"))
                            .sandbox(true)
                            .build())
                    .useLegacyDomain()
                    .recordTelemetry(false)
                    .build();
            checkoutApi.customersClient().getSync("cus_123");

            assertEquals(2, configs.size());
            assertEquals("/connect/token", paths.get(0));
            assertEquals("/customers/cus_123", paths.get(1));
            assertDefaultTimeouts(configs.get(0));
            assertFalse(configs.get(0).isRedirectsEnabled());
            assertDefaultTimeouts(configs.get(1));
        } finally {
            server.stop(0);
        }
    }

    // A socket that accepts the connection and never answers: the builder the SDK creates, with a short socket
    // timeout to keep the test fast, fails the request within the bound.
    @Test
    @SuppressWarnings("deprecation")
    void shouldFailWithAnApiExceptionWhenTheServerNeverAnswers() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            final URI base = URI.create("http://127.0.0.1:" + socket.getLocalPort() + "/");
            final CheckoutApi checkoutApi = CheckoutSdk.builder().staticKeys()
                    .secretKey(VALID_DEFAULT_SK)
                    .environment(localEnvironment(base))
                    .useLegacyDomain()
                    .httpClientBuilder(AbstractCheckoutSdkBuilder.defaultHttpClientBuilder(shortSocketTimeout()))
                    .recordTelemetry(false)
                    .build();

            final CheckoutException exception = assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> assertThrows(CheckoutException.class,
                            () -> checkoutApi.customersClient().getSync("cus_123")));
            assertInstanceOf(CheckoutApiException.class, exception);
        }
    }

    /**
     * The deadline aborts the request while it waits for the response: the connection is shut down and the read fails
     * with a {@link SocketException}, unlike the client's own socket timeout ({@link SocketTimeoutException}).
     */
    private static void assertAbortedAtTheDeadline(final CheckoutAuthorizationException exception) {
        assertInstanceOf(SocketException.class, exception.getCause());
    }

    static RequestConfig shortSocketTimeout() {
        return AbstractCheckoutSdkBuilder.timeouts(CONNECT_TIMEOUT, CONNECTION_REQUEST_TIMEOUT, 300);
    }

    static CustomEnvironment localEnvironment(final URI base) {
        return CustomEnvironment.builder()
                .checkoutApi(base)
                .filesApi(base)
                .transfersApi(base)
                .balancesApi(base)
                .forwardApi(base)
                .identityApi(base)
                .oAuthAuthorizationApi(base.resolve("connect/token"))
                .sandbox(true)
                .build();
    }

    // OAuth: a token endpoint that accepts the connection and never answers. The token request deadline is 60 s, so
    // the tests that need it to fire pass a short one through the package-private constructor; the code is the same.

    // Case 1: the builder the SDK creates bounds every wait itself (short socket timeout to keep the test fast).
    @Test
    void shouldFailTheTokenRequestWithinTheBoundOfTheBuilderTheSdkCreates() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            final OAuthSdkCredentials credentials = new OAuthSdkCredentials(
                    AbstractCheckoutSdkBuilder.defaultHttpClientBuilder(shortSocketTimeout()),
                    tokenUri(socket), "client_id", "client_secret", EnumSet.of(OAuthScope.ACCOUNTS));

            assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> assertThrows(CheckoutAuthorizationException.class, credentials::initOAuthAccess));
        }
    }

    // Case 2: a merchant builder without timeouts: the token request deadline aborts the request.
    @Test
    void shouldAbortTheTokenRequestAtTheDeadlineWithACustomHttpClientBuilderWithoutTimeouts() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            final OAuthSdkCredentials credentials = new OAuthSdkCredentials(HttpClientBuilder.create(),
                    tokenUri(socket), "client_id", "client_secret", EnumSet.of(OAuthScope.ACCOUNTS), 300);

            final CheckoutAuthorizationException exception = assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> assertThrows(CheckoutAuthorizationException.class, credentials::initOAuthAccess));
            assertAbortedAtTheDeadline(exception);
        }
    }

    // A timeout of 0 means no limit, so the deadline applies as well.
    @Test
    void shouldAbortTheTokenRequestAtTheDeadlineWithZeroTimeouts() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            final OAuthSdkCredentials credentials = new OAuthSdkCredentials(
                    HttpClientBuilder.create().setDefaultRequestConfig(AbstractCheckoutSdkBuilder.timeouts(0, 0, 0)),
                    tokenUri(socket), "client_id", "client_secret", EnumSet.of(OAuthScope.ACCOUNTS), 300);

            final CheckoutAuthorizationException exception = assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> assertThrows(CheckoutAuthorizationException.class, credentials::initOAuthAccess));
            assertAbortedAtTheDeadline(exception);
        }
    }

    // A timeout above the deadline does not lift it while another timeout is unset: the deadline aborts the request
    // before the 120 s socket timeout.
    @Test
    void shouldAbortTheTokenRequestAtTheDeadlineWhenATimeoutIsUnsetAndAnotherIsLonger() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            final OAuthSdkCredentials credentials = new OAuthSdkCredentials(
                    HttpClientBuilder.create().setDefaultRequestConfig(
                            RequestConfig.custom().setSocketTimeout(120_000).build()),
                    tokenUri(socket), "client_id", "client_secret", EnumSet.of(OAuthScope.ACCOUNTS), 300);

            final CheckoutAuthorizationException exception = assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> assertThrows(CheckoutAuthorizationException.class, credentials::initOAuthAccess));
            assertAbortedAtTheDeadline(exception);
        }
    }

    // Each of the three timeouts is checked: with exactly one unset and the other two at 120 s, the deadline aborts the
    // request before them.
    @ParameterizedTest
    @CsvSource({"-1, 120000, 120000", "120000, -1, 120000", "120000, 120000, -1"})
    void shouldAbortTheTokenRequestAtTheDeadlineWhenOneTimeoutIsUnset(final int connectMillis,
                                                                     final int connectionRequestMillis,
                                                                     final int socketMillis) throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            final OAuthSdkCredentials credentials = new OAuthSdkCredentials(
                    HttpClientBuilder.create().setDefaultRequestConfig(
                            AbstractCheckoutSdkBuilder.timeouts(connectMillis, connectionRequestMillis, socketMillis)),
                    tokenUri(socket), "client_id", "client_secret", EnumSet.of(OAuthScope.ACCOUNTS), 300);

            final CheckoutAuthorizationException exception = assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> assertThrows(CheckoutAuthorizationException.class, credentials::initOAuthAccess));
            assertAbortedAtTheDeadline(exception);
        }
    }

    // The deadline thread does not keep the JVM or a redeployed application alive: it is a daemon without a context
    // class loader, and it ends when no deadline is pending.
    @Test
    void shouldCreateADeadlineSchedulerThatDoesNotOutliveTheApplication() {
        final ScheduledThreadPoolExecutor deadlines = OAuthSdkCredentials.deadlineScheduler();
        try {
            assertTrue(deadlines.allowsCoreThreadTimeOut());
            assertTrue(deadlines.getRemoveOnCancelPolicy());
            final Thread thread = deadlines.getThreadFactory().newThread(() -> {
            });
            assertTrue(thread.isDaemon());
            assertNull(thread.getContextClassLoader());
        } finally {
            deadlines.shutdownNow();
        }
    }

    // A client that bounds every wait gets no deadline: with a 100 ms deadline the request still ends on its own
    // 300 ms socket timeout, not on an abort.
    @Test
    void shouldNotSetADeadlineWhenTheClientBoundsEveryWait() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            final OAuthSdkCredentials credentials = new OAuthSdkCredentials(
                    HttpClientBuilder.create().setDefaultRequestConfig(shortSocketTimeout()),
                    tokenUri(socket), "client_id", "client_secret", EnumSet.of(OAuthScope.ACCOUNTS), 100);

            final CheckoutAuthorizationException exception = assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> assertThrows(CheckoutAuthorizationException.class, credentials::initOAuthAccess));
            assertInstanceOf(SocketTimeoutException.class, exception.getCause());
        }
    }

    // A deadline is cancelled when the token request ends first, so it does not keep the request until it expires.
    @Test
    void shouldCancelTheDeadlineWhenTheTokenRequestEnds() throws IOException {
        final HttpServer server = tokenServer();
        final ScheduledThreadPoolExecutor deadlines = OAuthSdkCredentials.deadlineScheduler();
        server.start();
        try {
            final URI tokenUri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/connect/token");
            new OAuthSdkCredentials(HttpClientBuilder.create(), tokenUri, "client_id", "client_secret",
                    EnumSet.of(OAuthScope.ACCOUNTS), 60_000, deadlines).initOAuthAccess();

            assertEquals(0, deadlines.getQueue().size());
        } finally {
            deadlines.shutdownNow();
            server.stop(0);
        }
    }

    // Case 3: a merchant timeout is kept (shorter than the real 60 s deadline, so the test would hang otherwise).
    @Test
    void shouldKeepTheMerchantTimeoutWhenTheTokenEndpointNeverAnswers() throws IOException {
        assertTokenRequestFailsFastWith(HttpClientBuilder.create().setDefaultRequestConfig(
                RequestConfig.custom().setSocketTimeout(300).build()));
    }

    // A socket timeout set only through SocketConfig is kept too (the request configuration is not changed).
    @Test
    void shouldKeepASocketConfigTimeoutWhenTheTokenEndpointNeverAnswers() throws IOException {
        assertTokenRequestFailsFastWith(HttpClientBuilder.create()
                .setDefaultSocketConfig(SocketConfig.custom().setSoTimeout(300).build()));
    }

    // The token request is sent with the merchant configuration unchanged, redirects off.
    @Test
    void shouldSendTheOAuthTokenRequestWithTheConfigurationOfACustomHttpClientBuilder() throws IOException {
        final HttpClientBuilder custom = HttpClientBuilder.create()
                .setDefaultRequestConfig(RequestConfig.custom().setSocketTimeout(1234).build());
        final List<RequestConfig> configs = recordTokenRequestConfigs(custom);

        assertEquals(1, configs.size());
        assertEquals(1234, configs.get(0).getSocketTimeout());
        assertEquals(RequestConfig.DEFAULT.getConnectTimeout(), configs.get(0).getConnectTimeout());
        assertEquals(RequestConfig.DEFAULT.getConnectionRequestTimeout(), configs.get(0).getConnectionRequestTimeout());
        assertFalse(configs.get(0).isRedirectsEnabled());
    }

    // A client that does not expose its configuration: the request falls back to the default one, redirects off.
    @Test
    void shouldSendTheOAuthTokenRequestWithoutRedirectsWhenTheClientHasNoConfiguration() throws IOException {
        final CloseableHttpClient client = Mockito.mock(CloseableHttpClient.class);
        final List<RequestConfig> configs = Collections.synchronizedList(new ArrayList<>());
        Mockito.when(client.execute(Mockito.any(HttpUriRequest.class))).thenAnswer(invocation -> {
            configs.add(((HttpPost) invocation.getArgument(0)).getConfig());
            throw new IOException("no answer");
        });
        final HttpClientBuilder custom = new HttpClientBuilder() {
            @Override
            public CloseableHttpClient build() {
                return client;
            }
        };
        final OAuthSdkCredentials credentials = new OAuthSdkCredentials(custom,
                URI.create("https://access.sandbox.checkout.com/connect/token"), "client_id", "client_secret",
                EnumSet.of(OAuthScope.ACCOUNTS));

        assertThrows(CheckoutAuthorizationException.class, credentials::initOAuthAccess);
        assertEquals(1, configs.size());
        assertEquals(RequestConfig.DEFAULT.getSocketTimeout(), configs.get(0).getSocketTimeout());
        assertFalse(configs.get(0).isRedirectsEnabled());
    }

    @SuppressWarnings("deprecation")
    private static void assertTokenRequestFailsFastWith(final HttpClientBuilder custom) throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            final URI base = URI.create("http://127.0.0.1:" + socket.getLocalPort() + "/");
            final CheckoutSdkBuilder.CheckoutOAuthSdkBuilder builder = CheckoutSdk.builder().oAuth();
            builder.clientCredentials("client_id", "client_secret")
                    .environment(localEnvironment(base))
                    .useLegacyDomain()
                    .httpClientBuilder(custom)
                    .recordTelemetry(false);

            assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> assertThrows(CheckoutAuthorizationException.class, builder::build));
        }
    }

    /**
     * A local server that answers every request with a valid token response; not started.
     */
    private static HttpServer tokenServer() throws IOException {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            final byte[] response = "{\"access_token\":\"tok_1\",\"token_type\":\"Bearer\",\"expires_in\":3600}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        return server;
    }

    private static URI tokenUri(final ServerSocket socket) {
        return URI.create("http://127.0.0.1:" + socket.getLocalPort() + "/connect/token");
    }

    /**
     * Builds an OAuth SDK with the given builder against a local token endpoint and returns the request
     * configuration of each token request sent.
     */
    @SuppressWarnings("deprecation")
    private static List<RequestConfig> recordTokenRequestConfigs(final HttpClientBuilder custom) throws IOException {
        final HttpServer server = tokenServer();
        server.start();
        try {
            final URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
            final List<RequestConfig> configs = Collections.synchronizedList(new ArrayList<>());
            custom.addInterceptorFirst((HttpRequestInterceptor) (request, context) -> {
                if (((HttpUriRequest) request).getURI().getPath().endsWith("/connect/token")) {
                    configs.add(HttpClientContext.adapt(context).getRequestConfig());
                }
            });
            CheckoutSdk.builder().oAuth()
                    .clientCredentials("client_id", "client_secret")
                    .environment(localEnvironment(base))
                    .useLegacyDomain()
                    .httpClientBuilder(custom)
                    .recordTelemetry(false)
                    .build();
            return configs;
        } finally {
            server.stop(0);
        }
    }
}
