package com.checkout;

import static java.net.URI.create;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;

import org.apache.http.HttpStatus;
import org.apache.http.impl.client.HttpClientBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

class DefaultCheckoutConfigurationTest {

    private static final HttpClientBuilder DEFAULT_CLIENT_BUILDER = HttpClientBuilder.create();
    private static final Executor DEFAULT_EXECUTOR = ForkJoinPool.commonPool();
    private static final TransportConfiguration DEFAULT_TRANSPORT_CONFIGURATION = new DefaultTransportConfiguration();

    @Test
    void shouldFailCreatingConfiguration() {
        try {
            final StaticKeysSdkCredentials credentials = Mockito.mock(StaticKeysSdkCredentials.class);
            new DefaultCheckoutConfiguration(credentials, null, null, null, null, false);
            fail();
        } catch (final Exception e) {
            assertTrue(e instanceof CheckoutArgumentException);
            assertEquals("environment cannot be null", e.getMessage());
        }
    }

    @Test
    void shouldCreateConfiguration() {

        final StaticKeysSdkCredentials credentials = Mockito.mock(StaticKeysSdkCredentials.class);

        final CheckoutConfiguration configuration = new DefaultCheckoutConfiguration(credentials, Environment.PRODUCTION, DEFAULT_CLIENT_BUILDER, DEFAULT_EXECUTOR, DEFAULT_TRANSPORT_CONFIGURATION, false);
        assertEquals(Environment.PRODUCTION, configuration.getEnvironment());

    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "ab", "abc", "abc1", "12345domain", "a1b2c3d4", "12345678", "abcdefgh", "1234doma", "vkuhvk4v"})
    void shouldCreateConfigurationWithSubdomain(String subdomain) {

        final StaticKeysSdkCredentials credentials = Mockito.mock(StaticKeysSdkCredentials.class);
        final EnvironmentSubdomain environmentSubdomain = new EnvironmentSubdomain(Environment.SANDBOX, subdomain);

        final CheckoutConfiguration configuration = new DefaultCheckoutConfiguration(credentials, Environment.SANDBOX, environmentSubdomain, DEFAULT_CLIENT_BUILDER, DEFAULT_EXECUTOR, DEFAULT_TRANSPORT_CONFIGURATION, false);
        assertEquals("https://" + subdomain + ".api.sandbox.checkout.com/", configuration.getEnvironmentSubdomain().getCheckoutApi().toString());
        assertEquals("https://" + subdomain + ".access.sandbox.checkout.com/connect/token", configuration.getEnvironmentSubdomain().getOAuthAuthorizationApi().toString());
    }

    @ParameterizedTest
    @CsvSource({
            "pl-abc123, https://pl-abc123.api.sandbox.checkout.com/, https://abc123.access.sandbox.checkout.com/connect/token",
            "pl-loquesea, https://pl-loquesea.api.sandbox.checkout.com/, https://loquesea.access.sandbox.checkout.com/connect/token",
            "pl-vkuhvk4v, https://pl-vkuhvk4v.api.sandbox.checkout.com/, https://vkuhvk4v.access.sandbox.checkout.com/connect/token"
    })
    void shouldCreateConfigurationWithPrivateLinkSubdomain(final String subdomain,
                                                           final String expectedCheckoutApi,
                                                           final String expectedAuthorizationApi) {

        final StaticKeysSdkCredentials credentials = Mockito.mock(StaticKeysSdkCredentials.class);
        final EnvironmentSubdomain environmentSubdomain = new EnvironmentSubdomain(Environment.SANDBOX, subdomain);

        final CheckoutConfiguration configuration = new DefaultCheckoutConfiguration(credentials, Environment.SANDBOX, environmentSubdomain, DEFAULT_CLIENT_BUILDER, DEFAULT_EXECUTOR, DEFAULT_TRANSPORT_CONFIGURATION, false);
        assertEquals(expectedCheckoutApi, configuration.getEnvironmentSubdomain().getCheckoutApi().toString());
        assertEquals(expectedAuthorizationApi, configuration.getEnvironmentSubdomain().getOAuthAuthorizationApi().toString());
    }

    @ParameterizedTest
    @CsvSource({
            "SANDBOX, vkuhvk4v, https://vkuhvk4v.api.sandbox.checkout.com/, https://vkuhvk4v.access.sandbox.checkout.com/connect/token",
            "SANDBOX, pl-vkuhvk4v, https://pl-vkuhvk4v.api.sandbox.checkout.com/, https://vkuhvk4v.access.sandbox.checkout.com/connect/token",
            "PRODUCTION, vkuhvk4v, https://vkuhvk4v.api.checkout.com/, https://vkuhvk4v.access.checkout.com/connect/token",
            "PRODUCTION, pl-vkuhvk4v, https://pl-vkuhvk4v.api.checkout.com/, https://vkuhvk4v.access.checkout.com/connect/token"
    })
    void shouldKeepThePrivateLinkPrefixOnTheApiHostOnly(final Environment environment,
                                                        final String subdomain,
                                                        final String expectedCheckoutApi,
                                                        final String expectedAuthorizationApi) {

        final EnvironmentSubdomain environmentSubdomain = new EnvironmentSubdomain(environment, subdomain);

        assertEquals(expectedCheckoutApi, environmentSubdomain.getCheckoutApi().toString());
        assertEquals(expectedAuthorizationApi, environmentSubdomain.getOAuthAuthorizationApi().toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "  ", " - ", "a b", "ab c1", "foo-", "-foo", "ABC123", "FOO", "test-123", "foo-bar", "pl-"})
    void shouldFailWithBadSubdomain(String subdomain) {

        final CheckoutArgumentException exception = assertThrows(CheckoutArgumentException.class,
                () -> new EnvironmentSubdomain(Environment.SANDBOX, subdomain));
        assertTrue(exception.getMessage().contains("invalid environment subdomain"));
    }

    @Test
    void shouldCreateConfigurationWithSubdomainForProduction() {

        final String subdomain = "1234prod";
        final StaticKeysSdkCredentials credentials = Mockito.mock(StaticKeysSdkCredentials.class);
        final EnvironmentSubdomain environmentSubdomain = new EnvironmentSubdomain(Environment.PRODUCTION, subdomain);

        final CheckoutConfiguration configuration = new DefaultCheckoutConfiguration(credentials, Environment.PRODUCTION, environmentSubdomain, DEFAULT_CLIENT_BUILDER, DEFAULT_EXECUTOR, DEFAULT_TRANSPORT_CONFIGURATION, false);
        assertEquals("https://" + subdomain + ".api.checkout.com/", configuration.getEnvironmentSubdomain().getCheckoutApi().toString());
        assertEquals("https://" + subdomain + ".access.checkout.com/connect/token", configuration.getEnvironmentSubdomain().getOAuthAuthorizationApi().toString());
    }

    @Test
    void shouldHaveCorrectSandboxUrls() {

        assertEquals(create("https://api.sandbox.checkout.com/"), Environment.SANDBOX.getCheckoutApi());
        assertEquals(create("https://files.sandbox.checkout.com/"), Environment.SANDBOX.getFilesApi());
        assertEquals(create("https://transfers.sandbox.checkout.com/"), Environment.SANDBOX.getTransfersApi());
        assertEquals(create("https://balances.sandbox.checkout.com/"), Environment.SANDBOX.getBalancesApi());
        assertEquals(create("https://forward.sandbox.checkout.com/"), Environment.SANDBOX.getForwardApi());
        assertEquals(create("https://identity-verification.sandbox.checkout.com/"), Environment.SANDBOX.getIdentityApi());
    }

    @Test
    void shouldHaveCorrectProductionUrls() {

        assertEquals(create("https://api.checkout.com/"), Environment.PRODUCTION.getCheckoutApi());
        assertEquals(create("https://files.checkout.com/"), Environment.PRODUCTION.getFilesApi());
        assertEquals(create("https://transfers.checkout.com/"), Environment.PRODUCTION.getTransfersApi());
        assertEquals(create("https://balances.checkout.com/"), Environment.PRODUCTION.getBalancesApi());
        assertEquals(create("https://forward.checkout.com/"), Environment.PRODUCTION.getForwardApi());
        assertEquals(create("https://identity-verification.checkout.com/"), Environment.PRODUCTION.getIdentityApi());
    }

    @Test
    void shouldCreateConfiguration_defaultHttpClientBuilderAndExecutor() {

        final StaticKeysSdkCredentials credentials = Mockito.mock(StaticKeysSdkCredentials.class);

        final CheckoutConfiguration configuration = new DefaultCheckoutConfiguration(credentials, Environment.PRODUCTION, DEFAULT_CLIENT_BUILDER, DEFAULT_EXECUTOR, DEFAULT_TRANSPORT_CONFIGURATION, false);

        assertEquals(Environment.PRODUCTION, configuration.getEnvironment());
        assertNotNull(configuration.getHttpClientBuilder());
        assertEquals(ForkJoinPool.commonPool(), configuration.getExecutor());
    }

    @Test
    void shouldCreateConfiguration_customHttpClientBuilderAndExecutor() {

        final StaticKeysSdkCredentials credentials = Mockito.mock(StaticKeysSdkCredentials.class);

        final HttpClientBuilder httpClientBuilder = HttpClientBuilder.create();
        final ExecutorService executorService = Executors.newFixedThreadPool(4);
        final TransportConfiguration transportConfiguration = CustomTransportConfiguration.builder()
                .defaultHttpStatusCode(HttpStatus.SC_INTERNAL_SERVER_ERROR)
                .build();

        final CheckoutConfiguration configuration = new DefaultCheckoutConfiguration(credentials, Environment.PRODUCTION, httpClientBuilder, executorService, transportConfiguration, false);

        assertEquals(Environment.PRODUCTION, configuration.getEnvironment());
        assertEquals(httpClientBuilder, configuration.getHttpClientBuilder());
        assertEquals(executorService, configuration.getExecutor());
    }

    @Test
    void shouldCreateConfigurationForProd() {

        final StaticKeysSdkCredentials credentials = Mockito.mock(StaticKeysSdkCredentials.class);

        final CheckoutConfiguration configuration = new DefaultCheckoutConfiguration(credentials, Environment.PRODUCTION, DEFAULT_CLIENT_BUILDER, DEFAULT_EXECUTOR, DEFAULT_TRANSPORT_CONFIGURATION, false);
        assertEquals(Environment.PRODUCTION, configuration.getEnvironment());
    }

    @Test
    void shouldCreateConfigurationWithCustomEnvironment() {

        final CustomEnvironment environment = CustomEnvironment.builder()
                .checkoutApi(create("https://the.base.uri/"))
                .oAuthAuthorizationApi(create("https://the.oauth.uri/connect/token"))
                .filesApi(create("https://the.files.uri/"))
                .transfersApi(create("https://the.transfers.uri/"))
                .balancesApi(create("https://the.balances.uri/"))
                .forwardApi(create("https://the.forward.uri/"))
                .identityApi(create("https://the.identity.uri/"))
                .build();

        final StaticKeysSdkCredentials credentials = Mockito.mock(StaticKeysSdkCredentials.class);

        final CheckoutConfiguration configuration = new DefaultCheckoutConfiguration(credentials, environment, DEFAULT_CLIENT_BUILDER, DEFAULT_EXECUTOR, DEFAULT_TRANSPORT_CONFIGURATION, false);
        assertEquals(environment, configuration.getEnvironment());
        assertEquals(environment.getCheckoutApi(), configuration.getEnvironment().getCheckoutApi());
        assertEquals(environment.getOAuthAuthorizationApi(), configuration.getEnvironment().getOAuthAuthorizationApi());
        assertEquals(environment.getFilesApi(), configuration.getEnvironment().getFilesApi());
        assertEquals(environment.getTransfersApi(), configuration.getEnvironment().getTransfersApi());
        assertEquals(environment.getBalancesApi(), configuration.getEnvironment().getBalancesApi());
        assertEquals(environment.getForwardApi(), configuration.getEnvironment().getForwardApi());
        assertEquals(environment.getIdentityApi(), configuration.getEnvironment().getIdentityApi());
    }

    /**
     * Test concurrent creation of configurations to ensure thread-safety or at least no exceptions.
     * This is a simple concurrency test that tries to create multiple configurations in parallel.
     */
    @Test
    void shouldCreateConfigurationsConcurrently() throws InterruptedException, ExecutionException {
        final StaticKeysSdkCredentials credentials = Mockito.mock(StaticKeysSdkCredentials.class);
        int numberOfThreads = 10;
        ExecutorService executorService = Executors.newFixedThreadPool(numberOfThreads);

        List<Future<CheckoutConfiguration>> futures = new ArrayList<>();
        for (int i = 0; i < numberOfThreads; i++) {
            futures.add(executorService.submit(() -> new DefaultCheckoutConfiguration(
                    credentials, Environment.PRODUCTION, DEFAULT_CLIENT_BUILDER, DEFAULT_EXECUTOR, DEFAULT_TRANSPORT_CONFIGURATION, true)));
        }

        for (Future<CheckoutConfiguration> future : futures) {
            CheckoutConfiguration config = future.get();
            assertNotNull(config);
            assertEquals(Environment.PRODUCTION, config.getEnvironment());
        }

        executorService.shutdown();
    }

    /**
     * Test to ensure telemetry flag works in concurrency as well.
     * This test tries to create configurations with different telemetry flags and checks them.
     */
    @Test
    void shouldHandleTelemetryFlagConcurrently() throws InterruptedException, ExecutionException {
        final StaticKeysSdkCredentials credentials = Mockito.mock(StaticKeysSdkCredentials.class);
        int numberOfThreads = 10;
        ExecutorService executorService = Executors.newFixedThreadPool(numberOfThreads);

        List<Future<Boolean>> futures = new ArrayList<>();
        for (int i = 0; i < numberOfThreads; i++) {
            final boolean flag = (i % 2 == 0);
            futures.add(executorService.submit(() -> {
                CheckoutConfiguration config = new DefaultCheckoutConfiguration(
                        credentials, Environment.PRODUCTION, DEFAULT_CLIENT_BUILDER, DEFAULT_EXECUTOR, DEFAULT_TRANSPORT_CONFIGURATION, flag);
                return config.isTelemetryEnabled();
            }));
        }

        for (int i = 0; i < numberOfThreads; i++) {
            Boolean result = futures.get(i).get();
            if (i % 2 == 0) {
                assertTrue(result, "Expected telemetry to be enabled for even i=" + i);
            } else {
                assertFalse(result, "Expected telemetry to be disabled for odd i=" + i);
            }
        }

        executorService.shutdown();
    }

    @Test
    void shouldCreateConfigurationWithSynchronousFlag() {
        final StaticKeysSdkCredentials credentials = Mockito.mock(StaticKeysSdkCredentials.class);

        final CheckoutConfiguration configuration = new DefaultCheckoutConfiguration(
                credentials, Environment.PRODUCTION, DEFAULT_CLIENT_BUILDER, DEFAULT_EXECUTOR,
                DEFAULT_TRANSPORT_CONFIGURATION, false, true, null);

        assertEquals(Environment.PRODUCTION, configuration.getEnvironment());
        assertTrue(configuration.isSynchronous());
        assertNull(configuration.getResilience4jConfiguration());
    }

    @Test
    void shouldCreateConfigurationWithResilience4jConfiguration() {
        final StaticKeysSdkCredentials credentials = Mockito.mock(StaticKeysSdkCredentials.class);
        final Resilience4jConfiguration resilience4jConfig = Resilience4jConfiguration.builder()
                .withDefaultCircuitBreaker()
                .build();

        final CheckoutConfiguration configuration = new DefaultCheckoutConfiguration(
                credentials, Environment.PRODUCTION, DEFAULT_CLIENT_BUILDER, DEFAULT_EXECUTOR,
                DEFAULT_TRANSPORT_CONFIGURATION, false, false, resilience4jConfig);

        assertEquals(Environment.PRODUCTION, configuration.getEnvironment());
        assertFalse(configuration.isSynchronous());
        assertNotNull(configuration.getResilience4jConfiguration());
        assertTrue(configuration.getResilience4jConfiguration().hasCircuitBreaker());
    }

    @Test
    void shouldCreateConfigurationWithAllNewParameters() {
        final StaticKeysSdkCredentials credentials = Mockito.mock(StaticKeysSdkCredentials.class);
        final Resilience4jConfiguration resilience4jConfig = Resilience4jConfiguration.defaultConfiguration();

        final CheckoutConfiguration configuration = new DefaultCheckoutConfiguration(
                credentials, Environment.PRODUCTION, DEFAULT_CLIENT_BUILDER, DEFAULT_EXECUTOR,
                DEFAULT_TRANSPORT_CONFIGURATION, false, true, resilience4jConfig);

        assertEquals(Environment.PRODUCTION, configuration.getEnvironment());
        assertTrue(configuration.isSynchronous());
        assertNotNull(configuration.getResilience4jConfiguration());
    }

    @Test
    void shouldMaintainBackwardCompatibility() {
        final StaticKeysSdkCredentials credentials = Mockito.mock(StaticKeysSdkCredentials.class);

        // Old constructor signature should still work
        final CheckoutConfiguration config1 = new DefaultCheckoutConfiguration(
                credentials, Environment.PRODUCTION, DEFAULT_CLIENT_BUILDER, DEFAULT_EXECUTOR,
                DEFAULT_TRANSPORT_CONFIGURATION, false);

        // Should have default values for new parameters
        assertFalse(config1.isSynchronous()); // Default is false
        assertNull(config1.getResilience4jConfiguration()); // Default is null

        // Constructor with subdomain should also work
        final EnvironmentSubdomain subdomain = new EnvironmentSubdomain(Environment.SANDBOX, "test");
        final CheckoutConfiguration config2 = new DefaultCheckoutConfiguration(
                credentials, Environment.SANDBOX, subdomain, DEFAULT_CLIENT_BUILDER, DEFAULT_EXECUTOR,
                DEFAULT_TRANSPORT_CONFIGURATION, false);

        assertFalse(config2.isSynchronous());
        assertNull(config2.getResilience4jConfiguration());
    }

}
