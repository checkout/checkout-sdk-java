package com.checkout;

import org.apache.http.HttpRequest;
import org.apache.http.client.methods.HttpRequestWrapper;
import org.apache.http.client.methods.HttpUriRequest;
import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.http.protocol.HttpContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.concurrent.atomic.AtomicReference;

import static com.checkout.TestHelper.INVALID_DEFAULT_PK;
import static com.checkout.TestHelper.INVALID_DEFAULT_SK;
import static com.checkout.TestHelper.VALID_DEFAULT_PK;
import static com.checkout.TestHelper.VALID_DEFAULT_SK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class CheckoutSdkBuilderTest {

    @Test
    void shouldCreateStaticKeysCheckoutSdks() {

        final CheckoutApi checkoutApi1 = new CheckoutSdkBuilder().staticKeys()
                .publicKey(VALID_DEFAULT_PK)
                .secretKey(VALID_DEFAULT_SK)
                .environment(Environment.SANDBOX)
                .environmentSubdomain("1234doma")
                .build();

        assertNotNull(checkoutApi1);

        final CheckoutApi checkoutApi2 = new CheckoutSdkBuilder().staticKeys()
                .secretKey(VALID_DEFAULT_SK)
                .environment(Environment.SANDBOX)
                .environmentSubdomain("1234doma")
                .build();

        assertNotNull(checkoutApi2);

    }

    @Test
    void shouldCreateStaticKeysCheckoutWithSubdomainSdks() {

        final CheckoutApi checkoutApi1 = new CheckoutSdkBuilder().staticKeys()
                .publicKey(VALID_DEFAULT_PK)
                .secretKey(VALID_DEFAULT_SK)
                .environment(Environment.SANDBOX)
                .environmentSubdomain("123dmain")
                .build();

        assertNotNull(checkoutApi1);

        final CheckoutApi checkoutApi2 = new CheckoutSdkBuilder().staticKeys()
                .secretKey(VALID_DEFAULT_SK)
                .environment(Environment.SANDBOX)
                .environmentSubdomain("123dmain")
                .build();

        assertNotNull(checkoutApi2);

    }

    @Test
    void shouldFailToCreateOAuthSdkWithBothAuthorizationUriAndSubdomain() throws URISyntaxException {

        final URI authorizationUri = new URI("https://access.sandbox.checkout.com/connect/token");

        final CheckoutArgumentException exception = assertThrows(CheckoutArgumentException.class,
                () -> new CheckoutSdkBuilder().oAuth()
                        .clientCredentials(authorizationUri, "client_id", "client_secret")
                        .scopes(OAuthScope.GATEWAY)
                        .environment(Environment.SANDBOX)
                        .environmentSubdomain("1234doma")
                        .build());

        assertEquals("AuthorizationUri and environmentSubdomain cannot both be set - the token endpoint is derived from your subdomain. Combine authorizationUri with useLegacyDomain() if you need a custom token host.", exception.getMessage());

    }

    @ParameterizedTest
    @CsvSource({
            "SANDBOX, vkuhvk4v, https://vkuhvk4v.access.sandbox.checkout.com/connect/token",
            "SANDBOX, pl-vkuhvk4v, https://vkuhvk4v.access.sandbox.checkout.com/connect/token",
            "PRODUCTION, vkuhvk4v, https://vkuhvk4v.access.checkout.com/connect/token",
            "PRODUCTION, pl-vkuhvk4v, https://vkuhvk4v.access.checkout.com/connect/token"
    })
    void shouldSendTheOAuthTokenRequestToTheSubdomainWithoutThePrivateLinkPrefix(final Environment environment,
                                                                                 final String subdomain,
                                                                                 final String expectedTokenUri) {
        final AtomicReference<URI> tokenRequestUri = new AtomicReference<>();
        final HttpClientBuilder httpClientBuilder = HttpClientBuilder.create()
                .addInterceptorFirst((final HttpRequest request, final HttpContext context) -> {
                    final HttpRequest original = request instanceof HttpRequestWrapper
                            ? ((HttpRequestWrapper) request).getOriginal() : request;
                    tokenRequestUri.set(((HttpUriRequest) original).getURI());
                    throw new IOException("token request captured, not sent");
                });

        assertThrows(CheckoutAuthorizationException.class, () -> new CheckoutSdkBuilder().oAuth()
                .clientCredentials("client_id", "client_secret")
                .scopes(OAuthScope.GATEWAY)
                .environment(environment)
                .environmentSubdomain(subdomain)
                .httpClientBuilder(httpClientBuilder)
                .build());

        assertNotNull(tokenRequestUri.get());
        assertEquals(expectedTokenUri, tokenRequestUri.get().toString());
    }

    @SuppressWarnings("deprecation")
    @Test
    void shouldCreateOAuthSdkWithExplicitAuthorizationUriAndLegacyDomain() throws URISyntaxException {

        final int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            closedPort = socket.getLocalPort();
        } catch (final IOException e) {
            throw new IllegalStateException(e);
        }
        try {
            new CheckoutSdkBuilder().oAuth()
                    .clientCredentials(new URI("https://127.0.0.1:" + closedPort + "/connect/token"), "client_id", "client_secret")
                    .scopes(OAuthScope.GATEWAY)
                    .environment(Environment.SANDBOX)
                    .useLegacyDomain()
                    .build();
            fail();
        } catch (final CheckoutException e) {
            // The generic failure (no invalid_client from the shared sandbox host) proves the
            // token request was sent to the explicit authorization URI, not the environment default
            assertEquals("OAuth client_credentials authentication failed", e.getMessage());
        }

    }

    @Test
    void shouldCreateOAuthSdkWithSubdomain() throws URISyntaxException {

        try {
            new CheckoutSdkBuilder().oAuth()
                    .clientCredentials("client_id", "client_secret")
                    .scopes(OAuthScope.GATEWAY)
                    .environment(Environment.SANDBOX)
                    .environmentSubdomain("1234doma")
                    .build();
            fail();
        } catch (final CheckoutException e) {
            assertEquals("OAuth client_credentials authentication failed with error: invalid_client", e.getMessage());
            // This test verifies that OAuth credentials are created with the subdomain-aware authorization URI
            // The failure is expected since we're using fake credentials, but the important part is that
            // the subdomain logic is triggered in the OAuth flow
        }

    }

    @SuppressWarnings("deprecation")
    @Test
    void shouldCreateStaticKeysCheckoutSdkWithLegacyDomain() {

        final CheckoutApi checkoutApi = new CheckoutSdkBuilder().staticKeys()
                .publicKey(VALID_DEFAULT_PK)
                .secretKey(VALID_DEFAULT_SK)
                .environment(Environment.SANDBOX)
                .useLegacyDomain()
                .build();

        assertNotNull(checkoutApi);

    }

    @Test
    void shouldFailToCreateCheckoutSdkWithoutSubdomainOrLegacyDomain() {

        final CheckoutArgumentException exception = assertThrows(CheckoutArgumentException.class,
                () -> new CheckoutSdkBuilder().staticKeys()
                        .publicKey(VALID_DEFAULT_PK)
                        .secretKey(VALID_DEFAULT_SK)
                        .environment(Environment.SANDBOX)
                        .build());

        assertTrue(exception.getMessage().contains("environmentSubdomain is required"));

    }

    @Test
    void shouldTreatNullSubdomainAsUnsetAndFailAtBuildTime() {

        final CheckoutArgumentException exception = assertThrows(CheckoutArgumentException.class,
                () -> new CheckoutSdkBuilder().staticKeys()
                        .publicKey(VALID_DEFAULT_PK)
                        .secretKey(VALID_DEFAULT_SK)
                        .environment(Environment.SANDBOX)
                        .environmentSubdomain(null)
                        .build());

        assertTrue(exception.getMessage().contains("environmentSubdomain is required"));

    }

    @SuppressWarnings("deprecation")
    @Test
    void shouldFailToCreateCheckoutSdkWithBothSubdomainAndLegacyDomain() {

        final CheckoutArgumentException exception = assertThrows(CheckoutArgumentException.class,
                () -> new CheckoutSdkBuilder().staticKeys()
                        .publicKey(VALID_DEFAULT_PK)
                        .secretKey(VALID_DEFAULT_SK)
                        .environment(Environment.SANDBOX)
                        .environmentSubdomain("1234doma")
                        .useLegacyDomain()
                        .build());

        assertTrue(exception.getMessage().contains("cannot both be set"));

    }

    @Test
    void shouldFailToCreateCheckoutSdkWithInvalidSubdomain() {

        final CheckoutArgumentException exception = assertThrows(CheckoutArgumentException.class,
                () -> new CheckoutSdkBuilder().staticKeys()
                        .publicKey(VALID_DEFAULT_PK)
                        .secretKey(VALID_DEFAULT_SK)
                        .environment(Environment.SANDBOX)
                        .environmentSubdomain("not a subdomain")
                        .build());

        assertTrue(exception.getMessage().contains("invalid environment subdomain"));

    }

    @Test
    void shouldCreatePreviousSdkWithoutSubdomain() {

        assertNotNull(new CheckoutSdkBuilder().previous().staticKeys()
                .publicKey(TestHelper.VALID_PREVIOUS_PK)
                .secretKey(TestHelper.VALID_PREVIOUS_SK)
                .environment(Environment.SANDBOX)
                .build());

    }

    @Test
    void shouldFailToCreateCheckoutSdks() {

        try {
            new CheckoutSdkBuilder().staticKeys()
                    .publicKey(INVALID_DEFAULT_PK)
                    .secretKey(VALID_DEFAULT_SK)
                    .environment(Environment.SANDBOX)
                    .environmentSubdomain("1234doma")
                    .build();
        } catch (final Exception e) {
            assertTrue(e instanceof CheckoutArgumentException);
            assertEquals("invalid public key", e.getMessage());
        }

        try {
            new CheckoutSdkBuilder().staticKeys()
                    .publicKey(VALID_DEFAULT_PK)
                    .secretKey(INVALID_DEFAULT_SK)
                    .environment(Environment.SANDBOX)
                    .environmentSubdomain("1234doma")
                    .build();
        } catch (final Exception e) {
            assertTrue(e instanceof CheckoutArgumentException);
            assertEquals("invalid secret key", e.getMessage());
        }

        try {
            new CheckoutSdkBuilder().staticKeys()
                    .publicKey(VALID_DEFAULT_PK)
                    .secretKey(VALID_DEFAULT_SK)
                    .environmentSubdomain("1234doma")
                    .build();
        } catch (final Exception e) {
            assertTrue(e instanceof CheckoutArgumentException);
            assertEquals("environment must be specified", e.getMessage());
        }

    }

}