package com.checkout;

import com.checkout.accounts.AccountsFileRequest;
import com.checkout.common.AbstractFileRequest;
import com.checkout.common.CheckoutUtils;
import com.checkout.common.FileRequest;
import lombok.extern.slf4j.Slf4j;
import org.apache.http.Header;
import org.apache.http.HttpEntity;
import org.apache.http.HttpEntityEnclosingRequest;
import org.apache.http.HttpStatus;
import org.apache.http.NameValuePair;
import org.apache.http.NoHttpResponseException;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpDelete;
import org.apache.http.client.methods.HttpEntityEnclosingRequestBase;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpPatch;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.client.methods.HttpPut;
import org.apache.http.client.entity.UrlEncodedFormEntity;
import org.apache.http.client.methods.HttpUriRequest;
import org.apache.http.client.utils.URIBuilder;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.StringEntity;
import org.apache.http.entity.mime.HttpMultipartMode;
import org.apache.http.entity.mime.MultipartEntityBuilder;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.http.message.BasicHeader;
import org.apache.http.message.BasicNameValuePair;
import org.apache.http.util.EntityUtils;

import java.io.ByteArrayOutputStream;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.stream.Collectors;
import java.util.function.Supplier;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.retry.Retry;

import static com.checkout.ClientOperation.POST;
import static com.checkout.common.CheckoutUtils.ACCEPT_JSON;
import static com.checkout.common.CheckoutUtils.PROJECT_NAME;
import static com.checkout.common.CheckoutUtils.getVersionFromManifest;
import static org.apache.http.HttpHeaders.ACCEPT;
import static org.apache.http.HttpHeaders.AUTHORIZATION;
import static org.apache.http.HttpHeaders.CONTENT_TYPE;
import static org.apache.http.HttpHeaders.USER_AGENT;

/**
 * The Apache HttpClient transport: builds and sends every API request with the SDK headers, retries and telemetry,
 * and logs each request and response.
 */
@Slf4j
class ApacheHttpClientTransport implements Transport {

    private static final String ACCEPT_CSV = "text/csv";
    private static final String CKO_IDEMPOTENCY_KEY = "Cko-Idempotency-Key";
    /**
     * The telemetry header the SDK sets when telemetry is enabled.
     */
    private static final String CKO_SDK_TELEMETRY = "cko-sdk-telemetry";
    private static final String FILE = "file";
    private static final String PURPOSE = "purpose";
    private static final String PATH = "path";
    private static final String INVALID_REQUEST_PATH = "Invalid request path";
    private static final int MAX_DECODING_ROUNDS = 3;
    private static final Set<String> LOGGED_RESPONSE_HEADERS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "cko-request-id", "cko-version", "content-type", "content-length", "date")));
    /**
     * Request headers left out of the request log line, compared ignoring case as the HTTP client does.
     */
    private static final Set<String> UNLOGGED_REQUEST_HEADERS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "authorization", "signature")));
    /**
     * The text written in a log line in place of a value that is not logged.
     */
    private static final String MASKED_VALUE = "***";
    /**
     * The format characters (general category Cf) of Unicode 16.0.0, as inclusive {first, last} code point ranges
     * (DerivedGeneralCategory.txt, 170 code points). Older JDKs (Java 8 knows Unicode 6.2) do not report all of them as
     * {@link Character#FORMAT}.
     */
    private static final int[][] FORMAT_CHARACTERS = {
            {0x00AD, 0x00AD},
            {0x0600, 0x0605},
            {0x061C, 0x061C},
            {0x06DD, 0x06DD},
            {0x070F, 0x070F},
            {0x0890, 0x0891},
            {0x08E2, 0x08E2},
            {0x180E, 0x180E},
            {0x200B, 0x200F},
            {0x202A, 0x202E},
            {0x2060, 0x2064},
            {0x2066, 0x206F},
            {0xFEFF, 0xFEFF},
            {0xFFF9, 0xFFFB},
            {0x110BD, 0x110BD},
            {0x110CD, 0x110CD},
            {0x13430, 0x1343F},
            {0x1BCA0, 0x1BCA3},
            {0x1D173, 0x1D17A},
            {0xE0001, 0xE0001},
            {0xE0020, 0xE007F}};
    /**
     * The most causes whose class names are written for a failed request.
     */
    private static final int MAX_LOGGED_CAUSES = 10;

    private final URI baseUri;
    private final String baseDirectory;
    private final CloseableHttpClient httpClient;
    private final Executor executor;
    private final TransportConfiguration transportConfiguration;
    private final CheckoutConfiguration configuration;
    private final Serializer serializer;

    private static final ThreadLocal<RequestMetrics> telemetryData = ThreadLocal.withInitial(RequestMetrics::new);

    /**
     * @param baseUri                the base URI every request path is resolved against
     * @param baseUriSetting         the name of the setting the base URI comes from ("filesApi"), used in
     *                               errors instead of the value
     * @param httpClientBuilder      the HTTP client builder
     * @param executor               the executor for asynchronous calls
     * @param transportConfiguration the transport configuration
     * @param configuration          the SDK configuration
     * @throws CheckoutArgumentException if the base URI is missing or invalid (see {@link BaseUri#normalise})
     */
    ApacheHttpClientTransport(
            final URI baseUri,
            final String baseUriSetting,
            final HttpClientBuilder httpClientBuilder,
            final Executor executor,
            final TransportConfiguration transportConfiguration,
            final CheckoutConfiguration configuration
    ) {
        CheckoutUtils.validateParams(baseUriSetting, baseUri, "httpClientBuilder", httpClientBuilder, "executor", executor);
        this.baseUri = BaseUri.normalise(baseUri, baseUriSetting);
        this.baseDirectory = directoryOf(this.baseUri);
        this.httpClient = httpClientBuilder
                .setRedirectStrategy(new CustomAwsRedirectStrategy())
                .build();
        this.executor = executor;
        this.transportConfiguration = transportConfiguration;
        this.configuration = configuration;
        this.serializer = new GsonSerializer();
    }

    @Override
    public CompletableFuture<Response> invoke(final ClientOperation clientOperation,
                                              final String path,
                                              final SdkAuthorization authorization,
                                              final Object requestObject,
                                              final String idempotencyKey,
                                              final Map<String, String> queryParams) {
        return invoke(clientOperation, path, authorization, requestObject, idempotencyKey, queryParams, null);
    }

    @Override
    public CompletableFuture<Response> invoke(final ClientOperation clientOperation,
                                              final String path,
                                              final SdkAuthorization authorization,
                                              final Object requestObject,
                                              final String idempotencyKey,
                                              final Map<String, String> queryParams,
                                              final IHeaders headers) {

        return CompletableFuture.supplyAsync(() -> {
            final HttpUriRequest request = buildRequest(clientOperation, path, queryParams);
            return performCall(authorization, requestObject, request, clientOperation, headers, idempotencyKey);
        }, executor);
    }

    @Override
    public CompletableFuture<Response> submitFile(final String path, final SdkAuthorization authorization, final AbstractFileRequest fileRequest) {
        return CompletableFuture.supplyAsync(() -> {
            final HttpPost request = new HttpPost(getRequestUrl(path));
            request.setEntity(getMultipartFileEntity(fileRequest));
            return performCall(authorization, null, request, POST);
        }, executor);
    }

    @Override
    public Response invokeSync(final ClientOperation clientOperation,
                               final String path,
                               final SdkAuthorization authorization,
                               final Object requestObject,
                               final String idempotencyKey,
                               final Map<String, String> queryParams) {
        return invokeSync(clientOperation, path, authorization, requestObject, idempotencyKey, queryParams, null);
    }

    @Override
    public Response invokeSync(final ClientOperation clientOperation,
                               final String path,
                               final SdkAuthorization authorization,
                               final Object requestObject,
                               final String idempotencyKey,
                               final Map<String, String> queryParams,
                               final IHeaders headers) {
        final HttpUriRequest request = buildRequest(clientOperation, path, queryParams);

        final Supplier<Response> callSupplier = () -> performCall(authorization, requestObject, request, clientOperation, headers, idempotencyKey);
        return executeWithResilience4j(callSupplier);
    }

    @Override
    public Response submitFileSync(final String path, final SdkAuthorization authorization, final AbstractFileRequest fileRequest) {
        final HttpPost request = new HttpPost(getRequestUrl(path));
        request.setEntity(getMultipartFileEntity(fileRequest));

        final Supplier<Response> callSupplier = () -> performCall(authorization, null, request, POST);
        return executeWithResilience4j(callSupplier);
    }

    /**
     * Executes a supplier function with Resilience4j components (Circuit Breaker, Retry, Rate Limiter)
     * if they are configured. Otherwise, executes the supplier directly.
     */
    private Response executeWithResilience4j(final Supplier<Response> supplier) {
        final Resilience4jConfiguration resilience4jConfig = configuration.getResilience4jConfiguration();
        
        if (resilience4jConfig == null) {
            return supplier.get();
        }
        
        Supplier<Response> decoratedSupplier = supplier;
        
        // Apply Rate Limiter if configured
        if (resilience4jConfig.hasRateLimiter()) {
            decoratedSupplier = RateLimiter.decorateSupplier(resilience4jConfig.getRateLimiter(), decoratedSupplier);
        }
        
        // Apply Retry if configured
        if (resilience4jConfig.hasRetry()) {
            decoratedSupplier = Retry.decorateSupplier(resilience4jConfig.getRetry(), decoratedSupplier);
        }
        
        // Apply Circuit Breaker if configured (should be last to wrap everything)
        if (resilience4jConfig.hasCircuitBreaker()) {
            decoratedSupplier = CircuitBreaker.decorateSupplier(resilience4jConfig.getCircuitBreaker(), decoratedSupplier);
        }
        
        return decoratedSupplier.get();
    }

    private HttpEntity getMultipartFileEntity(final AbstractFileRequest abstractFileRequest) {
        final MultipartEntityBuilder builder = MultipartEntityBuilder.create().setMode(HttpMultipartMode.BROWSER_COMPATIBLE);
        if (abstractFileRequest instanceof FileRequest) {
            final FileRequest fileRequest = (FileRequest) abstractFileRequest;
            builder.addBinaryBody(FILE, fileRequest.getFile(), fileRequest.getContentType(), fileRequest.getFile().getName())
                    .addTextBody(PURPOSE, fileRequest.getPurpose().getPurpose(), ContentType.DEFAULT_BINARY)
                    .build();
        } else if (abstractFileRequest instanceof AccountsFileRequest) {
            final AccountsFileRequest fileRequest = (AccountsFileRequest) abstractFileRequest;
            builder.addBinaryBody(PATH, fileRequest.getFile(), fileRequest.getContentType(), fileRequest.getFile().getName())
                    .addTextBody(PURPOSE, fileRequest.getPurpose().getPurpose(), ContentType.DEFAULT_TEXT)
                    .build();
        } else {
            throw new CheckoutException("Not supported request object");
        }
        return builder.build();
    }

    private Response performCall(final SdkAuthorization authorization,
                                 final Object requestBody,
                                 final HttpUriRequest request,
                                 final ClientOperation clientOperation) {
        return performCall(authorization, requestBody, request, clientOperation, null, null);
    }

    /**
     * Sends the request and logs the operation with its path, the request headers (see
     * {@link #loggableRequestHeaders(Header[], Set)}) and the response status with the allowlisted response headers.
     * The SDK headers are set on every call, so a retry of the same request sets them again before the custom ones.
     */
    private Response performCall(final SdkAuthorization authorization,
                                 final Object requestBody,
                                 final HttpUriRequest request,
                                 final ClientOperation clientOperation,
                                 final IHeaders customHeaders,
                                 final String idempotencyKey) {
        log.info("{}: {}", clientOperation, loggablePath(request.getURI().getRawPath()));
        final Set<Header> sdkHeaders = Collections.newSetFromMap(new IdentityHashMap<>());
        setSdkHeader(request, sdkHeaders, USER_AGENT, PROJECT_NAME + "/" + getVersionFromManifest());
        setSdkHeader(request, sdkHeaders, ACCEPT, getAcceptHeader(clientOperation));
        request.setHeader(AUTHORIZATION, authorization.getAuthorizationHeader());
        if (idempotencyKey != null) {
            setSdkHeader(request, sdkHeaders, CKO_IDEMPOTENCY_KEY, idempotencyKey);
        }

        addHeadersFromRequestBody(requestBody, request);
        applyHeaders(customHeaders, request);

        String currentRequestId = UUID.randomUUID().toString();

        addTelemetryHeader(request, sdkHeaders, currentRequestId);

        long startTime = System.currentTimeMillis();

        log.info("Request: {}", loggableRequestHeaders(request.getAllHeaders(), sdkHeaders));
        if (requestBody != null && request instanceof HttpEntityEnclosingRequest) {
            HttpEntity httpEntity = null;
            
            if (requestBody instanceof HttpEntity) {
                httpEntity = (HttpEntity) requestBody;
            } else if (requestBody instanceof MultipartEntityBuilder) {
                httpEntity = ((MultipartEntityBuilder) requestBody).build();
            } else if (requestBody instanceof UrlEncodedFormEntity) {
                // Ensure proper Content-Type header for form-encoded content
                request.setHeader(CONTENT_TYPE, ContentType.APPLICATION_FORM_URLENCODED.getMimeType());
                httpEntity = (UrlEncodedFormEntity) requestBody;
            } else {
                String json = serializer.toJson(requestBody);
                httpEntity = new StringEntity(json, ContentType.APPLICATION_JSON);
            }
            
            ((HttpEntityEnclosingRequestBase) request).setEntity(httpEntity);
        }

        try (final CloseableHttpResponse response = httpClient.execute(request)) {
            long elapsed = System.currentTimeMillis() - startTime;
            log.info("Response: " + response.getStatusLine().getStatusCode() + " "
                    + escapeForLog(Arrays.toString(loggableResponseHeaders(response.getAllHeaders()))));

            updateTelemetryData(currentRequestId, elapsed);

            final int statusCode = response.getStatusLine().getStatusCode();
            final Map<String, String> headers = Arrays.stream(response.getAllHeaders())
                    .collect(Collectors.toMap(Header::getName, Header::getValue, (first, ignored) -> first));

            if (statusCode != HttpStatus.SC_NOT_FOUND && response.getEntity() != null && response.getEntity().getContent() != null) {
                return Response.builder()
                        .statusCode(statusCode)
                        .body(EntityUtils.toString(response.getEntity()))
                        .headers(headers)
                        .build();
            }
            return Response.builder().statusCode(statusCode).headers(headers).build();
        } catch (final NoHttpResponseException e) {
            return handleException(e, "Target server failed to respond with a valid HTTP response.");
        } catch (final Exception e) {
            return handleException(e, "Exception occurred during the execution of the client...");
        }
    }

    private void addHeadersFromRequestBody(final Object requestBody, final HttpUriRequest request) {
        if (requestBody instanceof IHeaders) {
            applyHeaders((IHeaders) requestBody, request);
        }
    }

    private void applyHeaders(final IHeaders headers, final HttpUriRequest request) {
        if (headers == null) {
            return;
        }
        for (Map.Entry<String, String> entry : headers.getHeaders().entrySet()) {
            request.setHeader(entry.getKey(), entry.getValue());
        }
    }

    /**
     * Sets the telemetry header, when telemetry is enabled, as a header the SDK set (see {@link #setSdkHeader}).
     */
    private void addTelemetryHeader(final HttpUriRequest request, final Set<Header> sdkHeaders, final String currentRequestId) {
        if (configuration.isTelemetryEnabled()) {
            setSdkHeader(request, sdkHeaders, CKO_SDK_TELEMETRY, generateTelemetryHeader(currentRequestId));
        }
    }

    /**
     * Sets a header the SDK writes and records that exact header object, so the request log line writes its value
     * only while a custom header of the same name has not replaced it.
     */
    private static void setSdkHeader(final HttpUriRequest request, final Set<Header> sdkHeaders, final String name,
                                     final String value) {
        final Header header = new BasicHeader(name, value);
        request.setHeader(header);
        sdkHeaders.add(header);
    }

    private String generateTelemetryHeader(String currentRequestId) {
        RequestMetrics metrics = getTelemetryData();
        metrics.setRequestId(currentRequestId);
        return metrics.toTelemetryHeader();
    }

    private static void updateTelemetryData(String requestId, long duration) {
        RequestMetrics metrics = telemetryData.get();
        metrics.setPrevRequestId(requestId);
        metrics.setPrevRequestDuration(duration);
    }

    private static RequestMetrics getTelemetryData() {
        return telemetryData.get();
    }

    /**
     * Logs a failed request with its fixed message and the class names of the exception and its causes.
     */
    private Response handleException(final Exception e, final String errorMessage) {
        log.error("{} ({})", errorMessage, exceptionClasses(e));
        return Response.builder().statusCode(transportConfiguration.getDefaultHttpStatusCode()).build();
    }

    /**
     * The class names of an exception and of up to {@value #MAX_LOGGED_CAUSES} of its causes, escaped as
     * {@link #escapeForLog(String)} does. Package-private for the tests.
     */
    static String exceptionClasses(final Throwable exception) {
        final StringBuilder classes = new StringBuilder(exception.getClass().getName());
        Throwable cause = exception.getCause();
        for (int i = 0; i < MAX_LOGGED_CAUSES && cause != null; i++) {
            classes.append(", caused by ").append(cause.getClass().getName());
            cause = cause.getCause();
        }
        return escapeForLog(classes.toString());
    }

    /**
     * The request headers written to the log, as {@code [Name: value, ...]}: the {@code Authorization} and
     * {@code Signature} headers are left out (names compared ignoring case), the value of any header other than the
     * ones the SDK set itself ({@code sdkHeaders}, compared by identity) is replaced by {@value #MASKED_VALUE}, and the
     * line is escaped as {@link #escapeForLog(String)} does.
     */
    private static String loggableRequestHeaders(final Header[] headers, final Set<Header> sdkHeaders) {
        final List<String> logged = new ArrayList<>(headers.length);
        for (final Header header : headers) {
            if (UNLOGGED_REQUEST_HEADERS.stream().anyMatch(header.getName()::equalsIgnoreCase)) {
                continue;
            }
            logged.add(header.getName() + ": " + (sdkHeaders.contains(header) ? header.getValue() : MASKED_VALUE));
        }
        return escapeForLog(logged.toString());
    }

    /**
     * The request path written to the log: path segments that hold an at sign, as an email address does ("@", also
     * percent-encoded once or more, or its full-width or small form), are masked, and control characters, Unicode
     * format characters and line or paragraph separators are percent-encoded.
     */
    static String loggablePath(final String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            return rawPath;
        }
        final String[] segments = rawPath.split("/", -1);
        for (int i = 0; i < segments.length; i++) {
            if (holdsAtSign(segments[i])) {
                segments[i] = MASKED_VALUE;
            }
        }
        return escapeForLog(String.join("/", segments));
    }

    /**
     * Whether the segment, decoded up to {@value #MAX_DECODING_ROUNDS} times, contains an at sign ("@", full-width or
     * small form). A segment that still changes after the last decoding is treated as holding one.
     */
    private static boolean holdsAtSign(final String segment) {
        String value = segment;
        for (int round = 0; round <= MAX_DECODING_ROUNDS; round++) {
            if (value.indexOf('@') >= 0 || value.indexOf('\uFF20') >= 0 || value.indexOf('\uFE6B') >= 0) {
                return true;
            }
            final String decoded = percentDecode(value);
            if (decoded.equals(value)) {
                return false;
            }
            value = decoded;
        }
        return true;
    }

    /**
     * Decodes every "%XX" escape as UTF-8 and keeps any other character, malformed escapes included.
     */
    private static String percentDecode(final String value) {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream(value.length());
        int i = 0;
        while (i < value.length()) {
            final boolean escape = value.charAt(i) == '%' && i + 2 < value.length();
            final int high = escape ? Character.digit(value.charAt(i + 1), 16) : -1;
            final int low = high >= 0 ? Character.digit(value.charAt(i + 2), 16) : -1;
            if (low >= 0) {
                bytes.write(high * 16 + low);
                i += 3;
            } else {
                final int codePoint = value.codePointAt(i);
                final byte[] encoded = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8);
                bytes.write(encoded, 0, encoded.length);
                i += Character.charCount(codePoint);
            }
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    /**
     * Percent-encodes the control characters, Unicode format characters and line or paragraph separators of a log
     * value; any other character, a space included, is kept. Format characters are those the running JDK knows and
     * those of {@link #FORMAT_CHARACTERS}, so the result does not depend on the Unicode version of the JDK.
     */
    static String escapeForLog(final String value) {
        final StringBuilder escaped = new StringBuilder(value.length());
        value.codePoints().forEach(c -> {
            final int type = Character.getType(c);
            if (Character.isISOControl(c) || type == Character.FORMAT || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR || isFormatCharacter(c)) {
                for (final byte b : new String(Character.toChars(c)).getBytes(StandardCharsets.UTF_8)) {
                    escaped.append('%').append(String.format("%02X", b & 0xFF));
                }
            } else {
                escaped.appendCodePoint(c);
            }
        });
        return escaped.toString();
    }

    /**
     * Whether the code point is in {@link #FORMAT_CHARACTERS}.
     */
    private static boolean isFormatCharacter(final int codePoint) {
        if (codePoint < FORMAT_CHARACTERS[0][0]) {
            return false;
        }
        for (final int[] range : FORMAT_CHARACTERS) {
            if (codePoint >= range[0] && codePoint <= range[1]) {
                return true;
            }
        }
        return false;
    }

    /**
     * Response headers written to the log: only the headers of a fixed allowlist.
     */
    private static Header[] loggableResponseHeaders(final Header[] headers) {
        return Arrays.stream(headers)
                .filter(it -> LOGGED_RESPONSE_HEADERS.contains(it.getName().toLowerCase(Locale.ROOT)))
                .toArray(Header[]::new);
    }

    private String getAcceptHeader(final ClientOperation clientOperation) {
        switch (clientOperation) {
            case GET:
            case PUT:
            case POST:
            case DELETE:
            case PATCH:
            case QUERY:
                return ACCEPT_JSON;
            case GET_CSV_CONTENT:
                return ACCEPT_CSV;
            default:
                throw new IllegalStateException(String.format("Accept header not configured for client operation %s", clientOperation));
        }
    }

    /**
     * Builds the request for the operation, path and query; the headers are set when it is sent
     * ({@code performCall}).
     */
    private HttpUriRequest buildRequest(final ClientOperation clientOperation, final String path, final Map<String, String> queryParams) {
        final HttpUriRequest request;
        switch (clientOperation) {
            case GET:
            case GET_CSV_CONTENT:
                request = new HttpGet(getRequestUrl(path));
                break;
            case PUT:
                request = new HttpPut(getRequestUrl(path));
                break;
            case POST:
                request = new HttpPost(getRequestUrl(path));
                break;
            case DELETE:
                request = new HttpDelete(getRequestUrl(path));
                break;
            case PATCH:
                request = new HttpPatch(getRequestUrl(path));
                break;
            case QUERY:
                final List<NameValuePair> params = queryParams.entrySet().stream()
                        .map(entry -> new BasicNameValuePair(entry.getKey(), entry.getValue()))
                        .collect(Collectors.toList());
                try {
                    request = new HttpGet(new URIBuilder(getRequestUrl(path)).addParameters(params).build());
                } catch (final URISyntaxException e) {
                    throw new CheckoutException(e);
                }
                break;
            default:
                throw new UnsupportedOperationException("Unsupported HTTP Method: " + clientOperation);
        }
        return request;
    }

    /**
     * Resolves a request path against the base URI. The path must be relative and made of non-empty
     * segments of unreserved characters and "%XX" escapes, none of them "." or ".." (also when
     * percent-encoded) and none containing an encoded "/", {@code \} or ASCII control character. It may
     * end with an already encoded query ("?name=value&amp;..." made only of unreserved characters, "*",
     * "+", "=", "&amp;" and "%" followed by two hex digits), and never with a "#". The resolved URL keeps
     * the scheme and authority of the base URI, and its base directory (the path up to the last "/") is
     * kept: a base URI without a trailing slash has its last path segment replaced, as
     * {@link URI#resolve(String)} (RFC 3986) defines.
     *
     * @param path the request path, as built by {@code AbstractClient.buildPath}
     * @return the absolute request URL
     * @throws CheckoutArgumentException if the path is invalid or resolves outside the base URI
     */
    private String getRequestUrl(final String path) {
        validateRequestPath(path);
        final URI resolved = baseUri.resolve(path);
        if (!isUnderBaseUri(resolved)) {
            throw new CheckoutArgumentException(INVALID_REQUEST_PATH);
        }
        try {
            return resolved.toURL().toString();
        } catch (final MalformedURLException e) {
            throw new CheckoutException(e);
        }
    }

    /**
     * The base directory (the path up to the last "/") that {@link URI#resolve(String)} keeps, read from a resolved probe so it
     * matches resolve exactly (it drops the last segment and collapses empty ones). Used only by the
     * defence-in-depth check in {@link #isUnderBaseUri(URI)}.
     */
    private static String directoryOf(final URI baseUri) {
        final String probe = baseUri.resolve("probe").getRawPath();
        return probe.substring(0, probe.length() - "probe".length());
    }

    private static void validateRequestPath(final String path) {
        if (path == null || path.isEmpty() || path.indexOf('#') >= 0) {
            throw new CheckoutArgumentException(INVALID_REQUEST_PATH);
        }
        final int queryStart = path.indexOf('?');
        if (queryStart >= 0 && !UriCharacters.isPercentEncoded(path.substring(queryStart + 1), UriCharacters.QUERY_EXTRA)) {
            throw new CheckoutArgumentException(INVALID_REQUEST_PATH);
        }
        final String pathOnly = queryStart >= 0 ? path.substring(0, queryStart) : path;
        for (final String segment : pathOnly.split("/", -1)) {
            if (segment.isEmpty() || UriCharacters.isDotSegment(segment) || !UriCharacters.isPercentEncoded(segment, "")
                    || UriCharacters.hasEncodedSeparatorOrControl(segment)) {
                throw new CheckoutArgumentException(INVALID_REQUEST_PATH);
            }
        }
    }

    /**
     * True when the URL has the scheme and authority of the base URI and a path under the base URI's
     * directory. The raw authority is compared because {@link URI#getHost()} is null for host names
     * that are not valid DNS names, such as those with "_". Defence in depth: a path that passed
     * {@link #validateRequestPath(String)} always resolves under the base URI, so this check is not
     * expected to fail; it guards against a change to either rule.
     */
    private boolean isUnderBaseUri(final URI resolved) {
        return baseUri.getScheme().equalsIgnoreCase(resolved.getScheme())
                && baseUri.getRawAuthority().equalsIgnoreCase(resolved.getRawAuthority())
                && resolved.getRawPath() != null
                && resolved.getRawPath().startsWith(baseDirectory)
                && resolved.getRawFragment() == null;
    }
}
