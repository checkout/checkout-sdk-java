package com.checkout;

import org.apache.http.client.config.RequestConfig;
import org.apache.http.impl.client.HttpClientBuilder;

import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;

/**
 * Common settings of the SDK builders: environment, merchant-specific subdomain, HTTP client, executor, transport,
 * telemetry, operation mode and resilience. The credentials are set by each concrete builder.
 *
 * @param <T> the type of API client this builder creates
 */
public abstract class AbstractCheckoutSdkBuilder<T extends CheckoutApiClient> {

    /**
     * Connect timeout of the HTTP client the SDK creates: 10 seconds, in milliseconds.
     */
    private static final int DEFAULT_CONNECT_TIMEOUT_MILLIS = 10_000;

    /**
     * Timeout to obtain a connection from the pool of the HTTP client the SDK creates: 60 seconds, in milliseconds, the
     * same as the socket timeout, so a request queued behind slow requests for a free connection is not failed sooner
     * than one that is already waiting for the server.
     */
    private static final int DEFAULT_CONNECTION_REQUEST_TIMEOUT_MILLIS = 60_000;

    /**
     * Socket (read) timeout of the HTTP client the SDK creates, the longest wait between two data packets: 60 seconds,
     * in milliseconds.
     */
    private static final int DEFAULT_SOCKET_TIMEOUT_MILLIS = 60_000;

    /**
     * The builder of the HTTP client used for the API requests and, with OAuth, for the token requests. Unless
     * {@link #httpClientBuilder(HttpClientBuilder)} replaces it, it is created by the SDK with a connect timeout of
     * 10 seconds, a connection request timeout of 60 seconds and a socket timeout of 60 seconds.
     */
    protected HttpClientBuilder httpClientBuilder = defaultHttpClientBuilder();
    private IEnvironment environment;
    private String subdomain;
    private boolean useLegacyDomain;
    private Executor executor = ForkJoinPool.commonPool();
    private TransportConfiguration transportConfiguration;
    private Boolean recordTelemetry = true;
    private Boolean synchronous = false;
    private Resilience4jConfiguration resilience4jConfiguration;

    /**
     * Sets the environment (sandbox, production or a custom one) whose base URIs the requests use. Required.
     *
     * @param environment the environment
     * @return this builder
     */
    public AbstractCheckoutSdkBuilder<T> environment(final IEnvironment environment) {
        this.environment = environment;
        return this;
    }

    /**
     * Sets the merchant-specific subdomain the base URIs of the environment are moved to (the first 8 characters of
     * the client ID, excluding {@code cli_}). Required unless {@link #useLegacyDomain()} is called or the builder is for the
     * Previous platform. A Private Link {@code pl-} prefix applies to the API host only: the OAuth token request
     * goes to the subdomain without it.
     *
     * @param subdomain the merchant-specific subdomain
     * @return this builder
     */
    public AbstractCheckoutSdkBuilder<T> environmentSubdomain(final String subdomain) {
        this.subdomain = subdomain;
        return this;
    }

    /**
     * Opts out of the merchant-specific subdomain, sending every request to the shared
     * hosts instead ({@code api.checkout.com} and {@code access.checkout.com}, or their
     * sandbox equivalents).
     *
     * @deprecated this is an emergency fallback for the rare case where the
     * merchant-specific subdomain cannot be used, and will be removed in a future release.
     * Call {@link #environmentSubdomain(String)} instead.
     * See <a href="https://api-reference.checkout.com/#section/Base-URLs">Base URLs</a>.
     * @return this builder
     */
    @Deprecated
    public AbstractCheckoutSdkBuilder<T> useLegacyDomain() {
        this.useLegacyDomain = true;
        return this;
    }

    /**
     * Replaces the HTTP client builder the SDK creates. The builder is used as given: the SDK default timeouts
     * (connect 10 seconds, connection request 60 seconds, socket 60 seconds) are not applied to it, so set your own
     * with {@link HttpClientBuilder#setDefaultRequestConfig(RequestConfig)}; without them a request can wait for a
     * response with no limit. With OAuth, the token requests use the same builder and its timeouts; when it does not
     * set a positive connect, connection request and socket timeout, a token request is also aborted after 60 seconds
     * in total (a DNS lookup still running is not interrupted), even when one of the timeouts it sets is longer. With
     * any builder, a token request that has run for 60 seconds is also aborted, and a new one sent, by the next call
     * that needs a token, even when the timeouts it sets are longer.
     *
     * @param httpClientBuilder the builder of the HTTP client for the API and OAuth token requests
     * @return this builder
     */
    public AbstractCheckoutSdkBuilder<T> httpClientBuilder(final HttpClientBuilder httpClientBuilder) {
        this.httpClientBuilder = httpClientBuilder;
        return this;
    }

    /**
     * Sets the executor that runs the asynchronous requests. Defaults to {@link ForkJoinPool#commonPool()}.
     *
     * @param executor the executor
     * @return this builder
     */
    public AbstractCheckoutSdkBuilder<T> executor(final Executor executor) {
        this.executor = executor;
        return this;
    }

    /**
     * Sets the transport configuration. Defaults to {@link DefaultTransportConfiguration}.
     *
     * @param transportConfiguration the transport configuration
     * @return this builder
     */
    public AbstractCheckoutSdkBuilder<T> transportConfiguration(final TransportConfiguration transportConfiguration) {
        this.transportConfiguration = transportConfiguration;
        return this;
    }

    /**
     * The environment set with {@link #environment(IEnvironment)}.
     *
     * @return the environment, or {@code null} when none is set
     */
    protected IEnvironment getEnvironment() {
        return environment;
    }

    /**
     * The merchant-specific subdomain set with {@link #environmentSubdomain(String)}, applied to the environment.
     *
     * @return the environment subdomain, or {@code null} when no subdomain is set
     */
    protected EnvironmentSubdomain getEnvironmentSubdomain() {
        return subdomain != null ? new EnvironmentSubdomain(environment, subdomain) : null;
    }

    /**
     * Whether this builder requires the merchant-specific subdomain to be configured.
     * The Previous (ABC) platform predates merchant-specific subdomains, so it overrides
     * this to {@code false}.
     *
     * @return {@code true} when the subdomain is required
     */
    protected boolean requiresEnvironmentSubdomain() {
        return true;
    }

    /**
     * Sets whether request telemetry (including request latency) is sent to Checkout.com. Enabled by default.
     *
     * @param recordTelemetry {@code false} to opt out of request telemetry
     * @return this builder
     */
    public AbstractCheckoutSdkBuilder<T> recordTelemetry(final Boolean recordTelemetry) {
        this.recordTelemetry = recordTelemetry;
        return this;
    }

    /**
     * Sets the operation mode. Asynchronous by default; in synchronous mode every operation, including the asynchronous
     * ones, sends its request through the blocking path, where the Resilience4j configuration applies, on the executor
     * of {@link #executor(Executor)}; the methods still return a {@link java.util.concurrent.CompletableFuture}.
     *
     * @param synchronous {@code true} for synchronous mode
     * @return this builder
     */
    public AbstractCheckoutSdkBuilder<T> synchronous(final Boolean synchronous) {
        this.synchronous = synchronous;
        return this;
    }

    /**
     * Sets the Resilience4j configuration (retry, rate limiter, circuit breaker) used in synchronous mode. None by
     * default.
     *
     * @param resilience4jConfiguration the Resilience4j configuration
     * @return this builder
     */
    public AbstractCheckoutSdkBuilder<T> resilience4jConfiguration(final Resilience4jConfiguration resilience4jConfiguration) {
        this.resilience4jConfiguration = resilience4jConfiguration;
        return this;
    }

    /**
     * The credentials of the concrete builder (static keys or OAuth).
     *
     * @return the SDK credentials
     */
    protected abstract SdkCredentials getSdkCredentials();

    /**
     * Validates the settings and builds the configuration the API clients use.
     *
     * @return the checkout configuration
     * @throws CheckoutArgumentException if the environment is missing or the subdomain settings are invalid
     */
    protected CheckoutConfiguration getCheckoutConfiguration() {
        if (environment == null) {
            throw new CheckoutArgumentException("environment must be specified");
        }
        validateEnvironmentSettings();
        final SdkCredentials sdkCredentials = getSdkCredentials();
        if (transportConfiguration == null) {
            transportConfiguration = new DefaultTransportConfiguration();
        }
        return buildCheckoutConfiguration(sdkCredentials);
    }

    private void validateEnvironmentSettings() {
        if (subdomain != null && useLegacyDomain) {
            throw new CheckoutArgumentException("environmentSubdomain and useLegacyDomain cannot both be set - provide only your merchant-specific subdomain");
        }
        if (subdomain == null && !useLegacyDomain && requiresEnvironmentSubdomain()) {
            throw new CheckoutArgumentException("environmentSubdomain is required - provide your merchant-specific subdomain (typically your client ID excluding the cli_ prefix, see https://api-reference.checkout.com/#section/Base-URLs), or call useLegacyDomain() to opt out only if merchant specific sub domains are causing issues");
        }
    }

    private CheckoutConfiguration buildCheckoutConfiguration(final SdkCredentials sdkCredentials) {
        return new DefaultCheckoutConfiguration(sdkCredentials, getEnvironment(), getEnvironmentSubdomain(), httpClientBuilder, executor, transportConfiguration, recordTelemetry, synchronous, resilience4jConfiguration);
    }

    /**
     * Builds the API client with the settings of this builder.
     *
     * @return the API client
     * @throws CheckoutArgumentException if a required setting is missing or invalid
     * @throws CheckoutAuthorizationException with OAuth, if the first token request, sent while building, fails or
     *                                        its response is invalid
     */
    public abstract T build();

    /**
     * The HTTP client builder the SDK creates when none is given, with bounded connect, connection request and socket
     * timeouts so a request that gets no response fails instead of waiting with no limit.
     */
    private static HttpClientBuilder defaultHttpClientBuilder() {
        return defaultHttpClientBuilder(defaultTimeouts());
    }

    /**
     * The HTTP client builder the SDK creates, with the given timeouts. Package-private so tests can use a short
     * bound on the same path.
     */
    static HttpClientBuilder defaultHttpClientBuilder(final RequestConfig timeouts) {
        return HttpClientBuilder.create().setDefaultRequestConfig(timeouts);
    }

    /**
     * The default connect, connection request and socket timeouts of the HTTP client the SDK creates.
     */
    private static RequestConfig defaultTimeouts() {
        return timeouts(DEFAULT_CONNECT_TIMEOUT_MILLIS, DEFAULT_CONNECTION_REQUEST_TIMEOUT_MILLIS,
                DEFAULT_SOCKET_TIMEOUT_MILLIS);
    }

    /**
     * A request configuration with the given connect, connection request and socket timeouts, in milliseconds.
     */
    static RequestConfig timeouts(final int connectMillis, final int connectionRequestMillis, final int socketMillis) {
        return RequestConfig.custom()
                .setConnectTimeout(connectMillis)
                .setConnectionRequestTimeout(connectionRequestMillis)
                .setSocketTimeout(socketMillis)
                .build();
    }

}
