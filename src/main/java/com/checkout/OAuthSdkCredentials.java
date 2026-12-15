package com.checkout;

import com.google.gson.JsonParseException;
import com.google.gson.annotations.SerializedName;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.codec.Charsets;
import org.apache.http.HttpHeaders;
import org.apache.http.HttpStatus;
import org.apache.http.NameValuePair;
import org.apache.http.ParseException;
import org.apache.http.client.ClientProtocolException;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.entity.UrlEncodedFormEntity;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.Configurable;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.client.utils.URIUtils;
import org.apache.http.entity.ContentType;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.http.message.BasicNameValuePair;
import org.apache.http.util.EntityUtils;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import static com.checkout.common.CheckoutUtils.validateParams;
import static java.lang.String.format;
import static java.time.LocalDateTime.now;

/**
 * OAuth client credentials: requests an access token from the authorization URI with the client id, secret and
 * scopes, caches it and renews it when it expires.
 */
@Slf4j
final class OAuthSdkCredentials extends SdkCredentials {

    private static final String INVALID_AUTHORIZATION_URI = "OAuth authorization URI is invalid";
    private static final String TOKEN_REQUEST_FAILED = "OAuth token request failed with status ";
    private static final String INVALID_TOKEN_RESPONSE = "OAuth token response is invalid";
    private static final String AUTHENTICATION_FAILED = "OAuth client_credentials authentication failed";
    private static final String AUTHENTICATION_FAILED_WITH_ERROR = "OAuth client_credentials authentication failed with error: %s";

    /**
     * The error codes of RFC 6749 section 5.2.
     */
    private static final Set<String> OAUTH_ERROR_CODES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "invalid_request", "invalid_client", "invalid_grant", "unauthorized_client", "unsupported_grant_type",
            "invalid_scope")));

    /**
     * The longest a token request can take, in milliseconds, when the client configuration does not bound every wait
     * itself (a connect, connection request or socket timeout that is not positive): 60 seconds. The abort does not
     * interrupt a DNS lookup that is still running. Whatever the client configuration, it is also the longest a caller
     * waits for the token request of another caller, counted from when that request started; a request still running
     * after it is aborted by the next caller that needs a token.
     */
    private static final long TOKEN_REQUEST_DEADLINE_MILLIS = 60_000;

    /**
     * Aborts the token requests that reach their deadline. At most one daemon thread, shared by every instance, which
     * ends 5 seconds after the last pending deadline.
     */
    private static final ScheduledThreadPoolExecutor DEADLINES = deadlineScheduler();

    private final URI authorizationUri;
    /**
     * The token request deadline in milliseconds: the abort of a token request whose client does not bound every
     * wait, and the longest a caller waits for the token request of another caller.
     */
    private final long tokenRequestDeadlineMillis;
    private final ScheduledExecutorService deadlines;
    private final String clientId;
    private final String clientSecret;
    private final Set<OAuthScope> scopes;

    private CloseableHttpClient client;
    private GsonSerializer serializer;

    /**
     * The cached token. Read without a lock; written under {@link #renewalLock}.
     */
    private volatile OAuthAccessToken accessToken;

    /**
     * Guards {@link #renewal} and the writes of {@link #accessToken}. Never held during a token request.
     */
    private final Object renewalLock = new Object();

    /**
     * The token request in flight, shared by every caller that needs a new token while it runs, or {@code null}.
     * Guarded by {@link #renewalLock}.
     */
    private Renewal renewal;

    /**
     * Creates the credentials. No token is requested until {@link #initOAuthAccess()} or the first request.
     *
     * @param httpClientBuilder the builder of the client that sends the token requests
     * @param authorizationUri  the OAuth token endpoint: an absolute https URI, or http to a loopback host
     * @param clientId          the OAuth client id
     * @param clientSecret      the OAuth client secret
     * @param scopes            the scopes requested
     * @throws CheckoutArgumentException if a parameter is null or the authorization URI is not accepted
     */
    OAuthSdkCredentials(final HttpClientBuilder httpClientBuilder,
                        final URI authorizationUri,
                        final String clientId,
                        final String clientSecret,
                        final Set<OAuthScope> scopes) {
        this(httpClientBuilder, authorizationUri, clientId, clientSecret, scopes, TOKEN_REQUEST_DEADLINE_MILLIS);
    }

    /**
     * Creates the credentials with the given token request deadline, which is also the bound of a caller waiting for
     * another caller's token request. Package-private so tests can use a short bound on the same path.
     */
    OAuthSdkCredentials(final HttpClientBuilder httpClientBuilder,
                        final URI authorizationUri,
                        final String clientId,
                        final String clientSecret,
                        final Set<OAuthScope> scopes,
                        final long tokenRequestDeadlineMillis) {
        this(httpClientBuilder, authorizationUri, clientId, clientSecret, scopes, tokenRequestDeadlineMillis, DEADLINES);
    }

    /**
     * Creates the credentials with the given token request deadline and the scheduler that runs it. Package-private
     * so a test can read the pending deadlines of its own scheduler.
     */
    OAuthSdkCredentials(final HttpClientBuilder httpClientBuilder,
                        final URI authorizationUri,
                        final String clientId,
                        final String clientSecret,
                        final Set<OAuthScope> scopes,
                        final long tokenRequestDeadlineMillis,
                        final ScheduledExecutorService deadlines) {
        super(PlatformType.DEFAULT_OAUTH);
        validateParams("httpClientBuilder", httpClientBuilder, "authorizationUri", authorizationUri,
                "clientId", clientId, "clientSecret", clientSecret, "scopes", scopes);
        this.authorizationUri = validateAuthorizationUri(authorizationUri);
        this.client = httpClientBuilder.build();
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.scopes = scopes;
        this.serializer = new GsonSerializer();
        this.tokenRequestDeadlineMillis = tokenRequestDeadlineMillis;
        this.deadlines = deadlines;
    }

    /**
     * Requests the first access token, so a configuration error shows when the SDK is built.
     *
     * @throws CheckoutAuthorizationException if the token request fails or the token response is invalid
     */
    void initOAuthAccess() {
        getAccessToken();
    }

    /**
     * Returns the OAuth authorization for an operation that accepts OAuth, requesting a new token when the cached one
     * has expired.
     *
     * @param authorizationType the authorization type the operation needs
     * @return the authorization with the access token
     * @throws CheckoutAuthorizationException if the operation does not accept OAuth, the token request fails or the
     *                                        token response is invalid
     */
    @Override
    public SdkAuthorization getAuthorization(final SdkAuthorizationType authorizationType) {
        switch (authorizationType) {
            case SECRET_KEY_OR_OAUTH:
            case PUBLIC_KEY_OR_OAUTH:
            case OAUTH:
                return new SdkAuthorization(platformType, getAccessToken().getToken());
            default:
                throw CheckoutAuthorizationException.invalidAuthorization(authorizationType);
        }
    }

    /**
     * Returns the cached token while it is valid, without waiting. Otherwise one caller sends the token request and
     * the callers that arrive while it runs wait for its result, failure included, until the token request deadline
     * counted from when that request started, or until interrupted. The next call after a failure sends a new
     * request; the next call after that deadline, while the request still runs, aborts it and sends a new one.
     *
     * @return the access token
     * @throws CheckoutAuthorizationException if the token request fails, the token response is invalid, or the wait
     *                                        for another caller's token request ends without a token
     */
    private OAuthAccessToken getAccessToken() {
        final OAuthAccessToken cached = accessToken;
        if (cached != null && cached.isValid()) {
            log.debug("Using cached OAuth token");
            return cached;
        }
        final Renewal shared;
        final Renewal replaced;
        final boolean sender;
        final long waitNanos;
        synchronized (renewalLock) {
            final OAuthAccessToken current = accessToken;
            if (current != null && current.isValid()) {
                return current;
            }
            final long now = System.nanoTime();
            final long boundNanos = TimeUnit.MILLISECONDS.toNanos(tokenRequestDeadlineMillis);
            if (renewal != null && now - renewal.startNanos < boundNanos) {
                shared = renewal;
                replaced = null;
                sender = false;
                waitNanos = shared.startNanos + boundNanos - now;
            } else {
                // No renewal, or one still running past the deadline: its waiters have given up, so it is aborted
                // (giving its connection back) and this caller sends a new request.
                replaced = renewal;
                shared = new Renewal(now, new HttpPost(authorizationUri));
                renewal = shared;
                sender = true;
                waitNanos = 0;
            }
        }
        return sender ? renew(shared, replaced) : awaitRenewal(shared.result, waitNanos);
    }

    /**
     * Sends the token request without holding the lock, caches the token, and hands the result or the failure to the
     * callers waiting on {@code shared}. The renewal is cleared, when it is still the current one, before it is
     * completed, so the next call after a failure sends a new request.
     *
     * @param shared   the renewal this caller started
     * @param replaced the renewal it replaced, still running past the deadline, whose request is aborted first; or
     *                 {@code null}
     * @return the new access token
     * @throws CheckoutAuthorizationException if the token request fails or the token response is invalid
     * @throws RuntimeException               unchanged, when the HTTP client or one of its components (an interceptor,
     *                                        a connection manager) throws one; an {@link Error}, or a checked exception
     *                                        such a component throws without declaring it, is also passed on unchanged
     */
    private OAuthAccessToken renew(final Renewal shared, final Renewal replaced) {
        OAuthAccessToken token = null;
        Throwable failure = null;
        try {
            if (replaced != null) {
                replaced.abort();
            }
            token = requestAccessToken(shared);
            return token;
        } catch (final Throwable e) {
            failure = e;
            throw e;
        } finally {
            // Whatever ends the request, a checked exception thrown by a client component included, the renewal is
            // cleared and its waiters are released, even if clearing it fails; the next call sends a new request.
            try {
                endRenewal(shared, token);
            } finally {
                if (token != null) {
                    shared.result.complete(token);
                } else {
                    shared.result.completeExceptionally(
                            failure != null ? failure : new CheckoutAuthorizationException(AUTHENTICATION_FAILED));
                }
            }
        }
    }

    /**
     * Clears the renewal and caches its token, when there is one, if it is still the current renewal: a renewal that
     * was replaced changes nothing.
     *
     * @param shared the renewal that ended
     * @param token  its token, or {@code null} when it failed
     */
    private void endRenewal(final Renewal shared, final OAuthAccessToken token) {
        synchronized (renewalLock) {
            if (renewal == shared) {
                renewal = null;
                if (token != null) {
                    accessToken = token;
                }
            }
        }
    }

    /**
     * Waits for another caller's token request, at most {@code waitNanos}: what is left of the token request deadline
     * counted from when that request started. A failed request is reported with its own message; a wait that times
     * out, or a thread that is interrupted while it waits or already was when it started waiting (the interrupt
     * status is kept), is reported with a fixed message and no cause.
     *
     * @param shared    the renewal another caller started
     * @param waitNanos the longest wait, in nanoseconds
     * @return the access token of that renewal
     * @throws CheckoutAuthorizationException if that renewal fails, or the wait times out or is interrupted
     */
    private OAuthAccessToken awaitRenewal(final CompletableFuture<OAuthAccessToken> shared, final long waitNanos) {
        try {
            return shared.get(waitNanos, TimeUnit.NANOSECONDS);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CheckoutAuthorizationException(AUTHENTICATION_FAILED);
        } catch (final TimeoutException e) {
            throw new CheckoutAuthorizationException(AUTHENTICATION_FAILED);
        } catch (final ExecutionException e) {
            final Throwable failure = e.getCause();
            if (failure instanceof CheckoutAuthorizationException) {
                throw new CheckoutAuthorizationException(failure.getMessage(), failure);
            }
            throw new CheckoutAuthorizationException(AUTHENTICATION_FAILED);
        }
    }

    /**
     * Sends one token request and returns the new token.
     *
     * @param renewal the renewal whose request is sent; a replacing caller can abort it
     * @return the access token
     * @throws CheckoutAuthorizationException if the token request fails or the token response is invalid
     */
    private OAuthAccessToken requestAccessToken(final Renewal renewal) {
        final HttpPost httpPost = renewal.request;
        final RequestConfig requestConfig = withoutRedirects(client);
        httpPost.setConfig(requestConfig);
        httpPost.setHeader(HttpHeaders.CONTENT_TYPE, ContentType.APPLICATION_FORM_URLENCODED.getMimeType());
        try {
            final List<NameValuePair> data = Arrays.asList(
                    new BasicNameValuePair("grant_type", "client_credentials"),
                    new BasicNameValuePair("client_id", clientId),
                    new BasicNameValuePair("client_secret", clientSecret),
                    new BasicNameValuePair("scope", scopes.stream().map(OAuthScope::getScope).collect(Collectors.joining(" "))));
            httpPost.setEntity(new UrlEncodedFormEntity(data));
        } catch (final UnsupportedEncodingException ignore) {
            throw new CheckoutException("failed to encode oAuth URI");
        }
        log.debug("requesting OAuth token using client_credentials flow");
        // A client that does not bound every wait gets a deadline for the whole request; its own timeouts, including
        // a socket timeout set through a SocketConfig, still apply and end the request first when they are shorter.
        final ScheduledFuture<?> deadline = boundsEveryWait(requestConfig) ? null
                : deadlines.schedule(httpPost::abort, tokenRequestDeadlineMillis, TimeUnit.MILLISECONDS);
        try (final CloseableHttpResponse response = client.execute(httpPost)) {
            final int statusCode = response.getStatusLine().getStatusCode();
            final String json = readBody(response);
            final OAuthServiceResponse oAuthServiceResponse = parseResponse(json);

            if (oAuthServiceResponse != null && isOAuthErrorCode(oAuthServiceResponse.error)) {
                throw new CheckoutAuthorizationException(format(AUTHENTICATION_FAILED_WITH_ERROR, oAuthServiceResponse.error));
            }

            if (statusCode != HttpStatus.SC_OK) {
                throw new CheckoutAuthorizationException(TOKEN_REQUEST_FAILED + statusCode);
            }

            final LocalDateTime expirationDate = oAuthServiceResponse == null ? null
                    : expirationDate(oAuthServiceResponse.expiresIn);
            if (oAuthServiceResponse == null
                    || oAuthServiceResponse.error != null
                    || oAuthServiceResponse.accessToken == null
                    || oAuthServiceResponse.accessToken.isEmpty()
                    || expirationDate == null) {
                throw new CheckoutAuthorizationException(INVALID_TOKEN_RESPONSE);
            }

            final OAuthAccessToken token = new OAuthAccessToken(
                    oAuthServiceResponse.accessToken,
                    oAuthServiceResponse.tokenType,
                    expirationDate
            );

            log.debug("OAuth token successfully retrieved, expires at: {}", token.getExpirationDate());
            return token;

        } catch (final ClientProtocolException e) {
            throw new CheckoutAuthorizationException(INVALID_TOKEN_RESPONSE);
        } catch (final IOException e) {
            throw new CheckoutAuthorizationException(AUTHENTICATION_FAILED, e);
        } finally {
            if (deadline != null) {
                deadline.cancel(false);
            }
        }

    }

    /**
     * Whether the connect, connection request and socket timeouts are all positive, so the client bounds every wait
     * of the request itself.
     */
    private static boolean boundsEveryWait(final RequestConfig config) {
        return config.getConnectTimeout() > 0
                && config.getConnectionRequestTimeout() > 0
                && config.getSocketTimeout() > 0;
    }

    /**
     * The scheduler of the token request deadlines: one daemon thread without a context class loader that ends 5
     * seconds after the last pending deadline, so it does not outlive a redeployed application; cancelled deadlines
     * removed at once. Package-private so a test can create its own with the same settings.
     */
    static ScheduledThreadPoolExecutor deadlineScheduler() {
        final ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, runnable -> {
            final Thread thread = new Thread(runnable, "checkout-sdk-oauth-token-deadline");
            thread.setDaemon(true);
            thread.setContextClassLoader(null);
            return thread;
        });
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.setKeepAliveTime(5, TimeUnit.SECONDS);
        scheduler.allowCoreThreadTimeOut(true);
        return scheduler;
    }

    /**
     * Reads the token endpoint response body. A body that cannot be read or decoded is an invalid token response.
     * A token request aborted at its deadline, or by a replacing request, while the body is being read also ends
     * here, as an invalid token response without a cause.
     */
    private static String readBody(final CloseableHttpResponse response) {
        if (response.getEntity() == null) {
            return "";
        }
        try {
            return EntityUtils.toString(response.getEntity(), Charsets.UTF_8);
        } catch (final IOException | ParseException | IllegalArgumentException e) {
            throw new CheckoutAuthorizationException(INVALID_TOKEN_RESPONSE);
        }
    }

    /**
     * Parses the token endpoint response. A body that is not a JSON object yields {@code null}.
     */
    private OAuthServiceResponse parseResponse(final String json) {
        try {
            return serializer.fromJson(json, OAuthServiceResponse.class);
        } catch (final JsonParseException e) {
            return null;
        }
    }

    /**
     * Whether the value is one of the error codes of RFC 6749 section 5.2.
     */
    private static boolean isOAuthErrorCode(final String error) {
        return error != null && OAUTH_ERROR_CODES.contains(error);
    }

    /**
     * The expiration date of a token that lasts {@code expiresIn} seconds from now, or {@code null} when the value
     * is missing, not positive or too large for a date.
     */
    private static LocalDateTime expirationDate(final Long expiresIn) {
        if (expiresIn == null || expiresIn <= 0) {
            return null;
        }
        try {
            return now().plusSeconds(expiresIn);
        } catch (final DateTimeException | ArithmeticException e) {
            return null;
        }
    }

    /**
     * The request configuration of the client with redirects turned off, so the token request is sent only to the
     * checked authorization URI. A request configuration replaces the client one, so the client one is copied.
     */
    private static RequestConfig withoutRedirects(final CloseableHttpClient client) {
        final RequestConfig clientConfig = client instanceof Configurable ? ((Configurable) client).getConfig() : null;
        return RequestConfig.copy(clientConfig == null ? RequestConfig.DEFAULT : clientConfig)
                .setRedirectsEnabled(false)
                .build();
    }

    /**
     * The token endpoint must be an absolute https URI; http is accepted for loopback hosts only (localhost,
     * 127.0.0.0/8 and ::1), for local mock servers. As for the base URIs, the authority holds visible ASCII
     * characters only, no user information and no "%", and an optional port from 1 to 65535.
     *
     * @param authorizationUri the OAuth token endpoint
     * @return the same URI
     * @throws CheckoutArgumentException if the URI is not https, or http to a host other than loopback, or its
     *                                   authority holds a character that is not visible ASCII, user
     *                                   information, a "%" or a port out of range
     */
    static URI validateAuthorizationUri(final URI authorizationUri) {
        final String scheme = authorizationUri.getScheme();
        final String authority = authorizationUri.getRawAuthority();
        if (authorizationUri.isAbsolute() && !authorizationUri.isOpaque() && scheme != null && authority != null
                && authority.indexOf('@') < 0 && authority.indexOf('%') < 0 && BaseUri.isVisibleAscii(authority)
                && BaseUri.hostOf(authority) != null) {
            if ("https".equalsIgnoreCase(scheme) && URIUtils.extractHost(authorizationUri) != null) {
                return authorizationUri;
            }
            final String host = authorizationUri.getHost();
            if ("http".equalsIgnoreCase(scheme) && host != null && isLoopbackHost(host)) {
                return authorizationUri;
            }
        }
        throw new CheckoutArgumentException(INVALID_AUTHORIZATION_URI);
    }

    /**
     * Whether the host is localhost (any case), [::1] or an IPv4 address in 127.0.0.0/8 written in canonical form.
     */
    private static boolean isLoopbackHost(final String host) {
        if ("localhost".equalsIgnoreCase(host) || "[::1]".equals(host)) {
            return true;
        }
        final String[] parts = host.split("\\.", -1);
        if (parts.length != 4 || !"127".equals(parts[0])) {
            return false;
        }
        for (final String part : parts) {
            if (!part.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(part) > 255) {
                return false;
            }
        }
        return true;
    }

    /**
     * Replaces the cached access token (tests).
     *
     * @param accessToken the token to cache
     */
    void setAccessToken(final OAuthAccessToken accessToken) {
        synchronized (renewalLock) {
            this.accessToken = accessToken;
        }
    }

    /**
     * Replaces the client that sends the token requests (tests).
     *
     * @param client the client
     */
    void setClient(final CloseableHttpClient client) {
        this.client = client;
    }

    /**
     * Replaces the serializer of the token responses (tests).
     *
     * @param serializer the serializer
     */
    void setSerializer(final GsonSerializer serializer) {
        this.serializer = serializer;
    }

    /**
     * The cached access token, or {@code null} before the first token request.
     *
     * @return the cached token
     */
    OAuthAccessToken getOAuthAccessToken() {
        return accessToken;
    }

    /**
     * One token request and the callers waiting for its result.
     */
    private static final class Renewal {

        /**
         * The token, or the failure, of the request.
         */
        final CompletableFuture<OAuthAccessToken> result = new CompletableFuture<>();

        /**
         * When the renewal started, from {@link System#nanoTime()}.
         */
        final long startNanos;

        /**
         * The token request, created with the renewal so a replacing caller can always abort it. Aborted before it is
         * sent, it fails at once when executed.
         */
        final HttpPost request;

        /**
         * Creates the renewal.
         *
         * @param startNanos when it starts, from {@link System#nanoTime()}
         * @param request    its token request, not sent yet
         */
        Renewal(final long startNanos, final HttpPost request) {
            this.startNanos = startNanos;
            this.request = request;
        }

        /**
         * Aborts the request, so it gives its connection back. A runtime exception of the abort (for example from a
         * custom connection manager) is ignored, so it does not stop the new request; anything else ends the new
         * renewal like a failed token request.
         */
        void abort() {
            try {
                request.abort();
            } catch (final RuntimeException e) {
                log.debug("Abort of a replaced OAuth token request failed: {}", e.getClass().getName());
            }
        }

    }

    /**
     * The token endpoint response ({@code POST /connect/token}).
     */
    private static class OAuthServiceResponse {

        /**
         * The access token. [Optional]
         */
        @SerializedName("access_token")
        String accessToken;

        /**
         * The token type. [Optional]
         */
        @SerializedName("token_type")
        String tokenType;

        /**
         * The token lifetime in seconds. [Optional]
         */
        @SerializedName("expires_in")
        Long expiresIn;

        /**
         * The OAuth error code of a failed request. [Optional]
         * Enum: "invalid_request" "invalid_client" "invalid_grant" "unauthorized_client" "unsupported_grant_type"
         * "invalid_scope"
         */
        String error;

    }

}

