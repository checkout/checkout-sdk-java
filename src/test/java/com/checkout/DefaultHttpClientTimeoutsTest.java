package com.checkout;

import static com.checkout.TestHelper.VALID_DEFAULT_SK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.apache.http.HttpRequestInterceptor;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.Configurable;
import org.apache.http.client.methods.HttpUriRequest;
import org.apache.http.client.protocol.HttpClientContext;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClientBuilder;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

/**
 * Timeouts of the HTTP client: the builder the SDK creates has bounded connect, connection request and socket
 * timeouts, used by the API and the OAuth token requests; a builder given through
 * {@link AbstractCheckoutSdkBuilder#httpClientBuilder(HttpClientBuilder)} is used unchanged.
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
}
