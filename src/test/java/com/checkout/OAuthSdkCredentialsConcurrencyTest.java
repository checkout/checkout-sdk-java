package com.checkout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.http.HttpRequestInterceptor;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.http.impl.conn.PoolingHttpClientConnectionManager;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.Mockito;

import com.sun.net.httpserver.HttpServer;

/**
 * Token renewal with several callers on the same credentials.
 */
class OAuthSdkCredentialsConcurrencyTest {

    private static final String CLIENT_SECRET = "cs_concurrency_value_42";
    private static final String TOKEN_BODY = "{\"access_token\":\"tok_shared\",\"token_type\":\"Bearer\",\"expires_in\":3600}";
    private static final String ERROR_BODY = "{\"detail\":\"<html>tok_leak</html>\"}";
    private static final String TOKEN_REQUEST_FAILED = "OAuth token request failed with status ";
    private static final String AUTHENTICATION_FAILED = "OAuth client_credentials authentication failed";
    private static final int CALLERS = 6;

    private HttpServer server;
    private ExecutorService serverThreads;
    private final AtomicInteger requests = new AtomicInteger();
    private volatile CountDownLatch release = new CountDownLatch(0);
    private volatile int status = 200;
    private volatile String body = TOKEN_BODY;

    @BeforeEach
    void startServer() throws IOException {
        serverThreads = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(serverThreads);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            final byte[] response = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        release.countDown();
        server.stop(0);
        serverThreads.shutdownNow();
    }

    private URI tokenUri() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/connect/token");
    }

    /**
     * Credentials whose client bounds every wait itself (so no deadline is scheduled for the token request), with the
     * given bound for a caller that waits on another caller's token request.
     */
    private static OAuthSdkCredentials credentials(final URI uri, final int socketTimeoutMillis, final long boundMillis) {
        final RequestConfig timeouts = RequestConfig.custom().setConnectTimeout(5000)
                .setConnectionRequestTimeout(5000).setSocketTimeout(socketTimeoutMillis).build();
        return new OAuthSdkCredentials(HttpClientBuilder.create().setDefaultRequestConfig(timeouts), uri,
                "client_id", CLIENT_SECRET, EnumSet.of(OAuthScope.GATEWAY), boundMillis);
    }

    /**
     * Starts the callers, each calling getAuthorization once; the result is the header or the exception.
     */
    private static List<Thread> startCallers(final OAuthSdkCredentials credentials, final int count,
                                             final List<AtomicReference<Object>> results) {
        final List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            final AtomicReference<Object> result = new AtomicReference<>();
            results.add(result);
            final Thread thread = new Thread(() -> {
                try {
                    result.set(credentials.getAuthorization(SdkAuthorizationType.OAUTH).getAuthorizationHeader());
                } catch (final RuntimeException e) {
                    result.set(e);
                }
            }, "oauth-caller-" + i);
            thread.setDaemon(true);
            threads.add(thread);
            thread.start();
        }
        return threads;
    }

    private static boolean isWaiting(final Thread thread) {
        final Thread.State state = thread.getState();
        return state == Thread.State.BLOCKED || state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING;
    }

    /**
     * Waits until the token server has seen one request and every caller but the one sending it is waiting.
     */
    private void awaitOneRequestAndWaitingCallers(final List<Thread> threads) throws InterruptedException {
        final long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < end) {
            final long waiting = threads.stream().filter(OAuthSdkCredentialsConcurrencyTest::isWaiting).count();
            if (requests.get() >= 1 && waiting >= threads.size() - 1) {
                return;
            }
            Thread.sleep(10);
        }
        fail("callers did not reach the token request: requests=" + requests.get());
    }

    private static void joinAll(final List<Thread> threads) throws InterruptedException {
        for (final Thread thread : threads) {
            thread.join(15_000);
            assertFalse(thread.isAlive(), thread.getName() + " still running");
        }
    }

    private static void assertNoSecretOrBody(final Throwable thrown) {
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            final String text = t.getMessage() + " " + t;
            assertFalse(text.contains(CLIENT_SECRET), text);
            assertFalse(text.contains("tok_"), text);
            assertFalse(text.contains("<html>"), text);
        }
    }

    @Test
    void shouldReturnTheSameTokenToConcurrentCallers() throws InterruptedException {
        release = new CountDownLatch(1);
        final OAuthSdkCredentials credentials = credentials(tokenUri(), 5000, 10_000);
        final List<AtomicReference<Object>> results = new ArrayList<>();

        final List<Thread> threads = startCallers(credentials, CALLERS, results);
        awaitOneRequestAndWaitingCallers(threads);
        release.countDown();
        joinAll(threads);

        assertEquals(1, requests.get());
        for (final AtomicReference<Object> result : results) {
            assertEquals("Bearer tok_shared", result.get());
        }
    }

    @Test
    void shouldShareTheFailureOfOneTokenRequestBetweenConcurrentCallers() throws InterruptedException {
        release = new CountDownLatch(1);
        status = 500;
        body = ERROR_BODY;
        final OAuthSdkCredentials credentials = credentials(tokenUri(), 5000, 10_000);
        final List<AtomicReference<Object>> results = new ArrayList<>();

        final List<Thread> threads = startCallers(credentials, CALLERS, results);
        awaitOneRequestAndWaitingCallers(threads);
        release.countDown();
        joinAll(threads);

        assertEquals(1, requests.get());
        for (final AtomicReference<Object> result : results) {
            final CheckoutAuthorizationException exception =
                    assertInstanceOf(CheckoutAuthorizationException.class, result.get());
            assertEquals(TOKEN_REQUEST_FAILED + 500, exception.getMessage());
            assertNoSecretOrBody(exception);
        }
        assertNull(credentials.getOAuthAccessToken());
    }

    @Test
    void shouldSendANewTokenRequestAfterAFailedOne() {
        status = 500;
        body = ERROR_BODY;
        final OAuthSdkCredentials credentials = credentials(tokenUri(), 5000, 10_000);
        assertThrows(CheckoutAuthorizationException.class, () -> credentials.getAuthorization(SdkAuthorizationType.OAUTH));

        status = 200;
        body = TOKEN_BODY;

        assertEquals("Bearer tok_shared",
                credentials.getAuthorization(SdkAuthorizationType.OAUTH).getAuthorizationHeader());
        assertEquals(2, requests.get());
    }

    @Test
    void shouldEndTheWaitForAnotherCallersTokenRequestAtTheBound() throws Exception {
        try (ServerSocket tokenSocket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
            final URI uri = URI.create("http://127.0.0.1:" + tokenSocket.getLocalPort() + "/connect/token");
            final OAuthSdkCredentials credentials = credentials(uri, 3000, 200);
            final List<AtomicReference<Object>> first = new ArrayList<>();
            final List<Thread> sender = startCallers(credentials, 1, first);
            try (Socket accepted = tokenSocket.accept()) {
                awaitRequestSent(accepted);

                final CheckoutAuthorizationException exception = assertTimeoutPreemptively(Duration.ofSeconds(2),
                        () -> assertThrows(CheckoutAuthorizationException.class,
                                () -> credentials.getAuthorization(SdkAuthorizationType.OAUTH)));

                assertEquals(AUTHENTICATION_FAILED, exception.getMessage());
                assertNull(exception.getCause());
                assertTrue(sender.get(0).isAlive(), "the token request should still be waiting for its response");
            }
            joinAll(sender);
            assertInstanceOf(CheckoutAuthorizationException.class, first.get(0).get());
        }
    }

    @Test
    void shouldCountTheWaitFromWhenTheTokenRequestStarted() throws Exception {
        try (ServerSocket tokenSocket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
            final URI uri = URI.create("http://127.0.0.1:" + tokenSocket.getLocalPort() + "/connect/token");
            final OAuthSdkCredentials credentials = credentials(uri, 3000, 600);
            final List<AtomicReference<Object>> first = new ArrayList<>();
            final List<Thread> sender = startCallers(credentials, 1, first);
            try (Socket accepted = tokenSocket.accept()) {
                awaitRequestSent(accepted);
                Thread.sleep(400);

                final long started = System.nanoTime();
                final CheckoutAuthorizationException exception = assertThrows(CheckoutAuthorizationException.class,
                        () -> credentials.getAuthorization(SdkAuthorizationType.OAUTH));
                final long waitedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

                assertEquals(AUTHENTICATION_FAILED, exception.getMessage());
                assertTrue(waitedMillis < 600, "a late caller should wait only what is left of the bound: "
                        + waitedMillis + " ms");
            }
            joinAll(sender);
        }
    }

    @Test
    void shouldLetACallerWaitingOnATokenRequestBeInterrupted() throws Exception {
        try (ServerSocket tokenSocket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
            final URI uri = URI.create("http://127.0.0.1:" + tokenSocket.getLocalPort() + "/connect/token");
            final OAuthSdkCredentials credentials = credentials(uri, 3000, 10_000);
            final List<AtomicReference<Object>> first = new ArrayList<>();
            final List<Thread> sender = startCallers(credentials, 1, first);
            try (Socket accepted = tokenSocket.accept()) {
                awaitRequestSent(accepted);
                final AtomicReference<Object> result = new AtomicReference<>();
                final AtomicReference<Boolean> interrupted = new AtomicReference<>();
                final Thread waiter = new Thread(() -> {
                    try {
                        result.set(credentials.getAuthorization(SdkAuthorizationType.OAUTH));
                    } catch (final RuntimeException e) {
                        result.set(e);
                    }
                    interrupted.set(Thread.currentThread().isInterrupted());
                }, "oauth-waiter");
                waiter.setDaemon(true);
                waiter.start();
                final long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!isWaiting(waiter) && System.nanoTime() < end) {
                    Thread.sleep(10);
                }
                assertTrue(isWaiting(waiter), "the caller should wait for the token request");

                waiter.interrupt();
                waiter.join(1000);

                assertFalse(waiter.isAlive(), "an interrupted caller should stop waiting");
                final CheckoutAuthorizationException exception =
                        assertInstanceOf(CheckoutAuthorizationException.class, result.get());
                assertEquals(AUTHENTICATION_FAILED, exception.getMessage());
                assertTrue(interrupted.get(), "the interrupt status should be kept");
            }
            joinAll(sender);
        }
    }

    @Test
    void shouldFailAtOnceWhenTheWaitingThreadIsAlreadyInterrupted() throws Exception {
        try (ServerSocket tokenSocket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
            final URI uri = URI.create("http://127.0.0.1:" + tokenSocket.getLocalPort() + "/connect/token");
            final OAuthSdkCredentials credentials = credentials(uri, 3000, 10_000);
            final List<AtomicReference<Object>> first = new ArrayList<>();
            final List<Thread> sender = startCallers(credentials, 1, first);
            try (Socket accepted = tokenSocket.accept()) {
                awaitRequestSent(accepted);

                // Well under the 3 s socket timeout of the sender: the call must not wait for its request to end.
                assertTimeoutPreemptively(Duration.ofMillis(1000), () -> {
                    Thread.currentThread().interrupt();
                    try {
                        final CheckoutAuthorizationException exception = assertThrows(
                                CheckoutAuthorizationException.class,
                                () -> credentials.getAuthorization(SdkAuthorizationType.OAUTH));
                        assertEquals(AUTHENTICATION_FAILED, exception.getMessage());
                        assertTrue(Thread.currentThread().isInterrupted(), "the interrupt status should be kept");
                    } finally {
                        Thread.interrupted();
                    }
                });
            }
            joinAll(sender);
        }
    }

    @Test
    void shouldSendANewTokenRequestAfterTheSharedOneEnds() throws Exception {
        try (ServerSocket tokenSocket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
            final URI uri = URI.create("http://127.0.0.1:" + tokenSocket.getLocalPort() + "/connect/token");
            final OAuthSdkCredentials credentials = credentials(uri, 2000, 200);
            final List<AtomicReference<Object>> first = new ArrayList<>();
            final List<Thread> sender = startCallers(credentials, 1, first);
            try (Socket accepted = tokenSocket.accept()) {
                awaitRequestSent(accepted);
                assertThrows(CheckoutAuthorizationException.class,
                        () -> credentials.getAuthorization(SdkAuthorizationType.OAUTH));
                joinAll(sender);
            }
            assertInstanceOf(CheckoutAuthorizationException.class, first.get(0).get());

            final List<AtomicReference<Object>> second = new ArrayList<>();
            final List<Thread> retry = startCallers(credentials, 1, second);
            try (Socket accepted = tokenSocket.accept()) {
                awaitRequestSent(accepted);
                respond(accepted, TOKEN_BODY);
            }
            joinAll(retry);
            assertEquals("Bearer tok_shared", second.get(0).get());
        }
    }

    @Test
    void shouldReplaceATokenRequestThatOutlivesTheBound() throws Throwable {
        final List<String> warnings = renewalWarningsOf(this::replaceATokenRequestThatOutlivesTheBound);

        assertEquals(1, warnings.size(), "one warning for the aborted token request: " + warnings);
        assertEquals("OAuth token request reached its deadline and was aborted; a new token request is sent",
                warnings.get(0));
        assertFalse(warnings.get(0).contains(CLIENT_SECRET));
        assertFalse(warnings.get(0).contains("tok_"));
    }

    private void replaceATokenRequestThatOutlivesTheBound() throws Exception {
        try (ServerSocket tokenSocket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
            final URI uri = URI.create("http://127.0.0.1:" + tokenSocket.getLocalPort() + "/connect/token");
            final RequestConfig timeouts = RequestConfig.custom().setConnectTimeout(5000)
                    .setConnectionRequestTimeout(5000).setSocketTimeout(5000).build();
            // One connection in the pool: the new request gets it only when the replaced one gives it back.
            final OAuthSdkCredentials credentials = new OAuthSdkCredentials(HttpClientBuilder.create()
                    .setDefaultRequestConfig(timeouts).setMaxConnPerRoute(1).setMaxConnTotal(1), uri,
                    "client_id", CLIENT_SECRET, EnumSet.of(OAuthScope.GATEWAY), 1000);
            final List<AtomicReference<Object>> first = new ArrayList<>();
            final List<Thread> sender = startCallers(credentials, 1, first);
            try (Socket firstRequest = tokenSocket.accept()) {
                awaitRequestSent(firstRequest);
                Thread.sleep(1100);

                final List<AtomicReference<Object>> later = new ArrayList<>();
                final List<Thread> caller = startCallers(credentials, 1, later);
                tokenSocket.setSoTimeout(2000);
                try (Socket secondRequest = tokenSocket.accept()) {
                    awaitRequestSent(secondRequest);
                    assertClosedByClient(firstRequest);
                    // The replaced request has ended: a caller arriving now waits for the new one, sends nothing.
                    final List<AtomicReference<Object>> third = new ArrayList<>();
                    final List<Thread> thirdCaller = startCallers(credentials, 1, third);
                    final long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    while (!isWaiting(thirdCaller.get(0)) && System.nanoTime() < end) {
                        Thread.sleep(10);
                    }
                    assertTrue(isWaiting(thirdCaller.get(0)), "the third caller should wait for the new request");
                    tokenSocket.setSoTimeout(300);
                    assertThrows(SocketTimeoutException.class, tokenSocket::accept);
                    respond(secondRequest, TOKEN_BODY);
                    joinAll(thirdCaller);
                    assertEquals("Bearer tok_shared", third.get(0).get());
                }
                joinAll(caller);
                assertEquals("Bearer tok_shared", later.get(0).get());
            }
            sender.get(0).join(2000);
            assertFalse(sender.get(0).isAlive(), "the replaced request should end");
            final CheckoutAuthorizationException exception =
                    assertInstanceOf(CheckoutAuthorizationException.class, first.get(0).get());
            assertNoSecretOrBody(exception);
            assertEquals("Bearer tok_shared",
                    credentials.getAuthorization(SdkAuthorizationType.OAUTH).getAuthorizationHeader());
        }
    }

    @Test
    void shouldSendTheNewTokenRequestWhenAbortingTheReplacedOneFails() throws Throwable {
        final List<String> warnings = renewalWarningsOf(this::sendTheNewTokenRequestWhenAbortingTheReplacedOneFails);

        assertEquals(Collections.singletonList("OAuth token request reached its deadline and could not be aborted"
                + " (java.lang.IllegalStateException); a new token request is sent"), warnings);
    }

    private void sendTheNewTokenRequestWhenAbortingTheReplacedOneFails() throws Exception {
        try (ServerSocket tokenSocket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
            final URI uri = URI.create("http://127.0.0.1:" + tokenSocket.getLocalPort() + "/connect/token");
            final RequestConfig timeouts = RequestConfig.custom().setConnectTimeout(5000)
                    .setConnectionRequestTimeout(5000).setSocketTimeout(2000).build();
            final PoolingHttpClientConnectionManager manager = Mockito.spy(new PoolingHttpClientConnectionManager());
            final AtomicInteger releases = new AtomicInteger();
            Mockito.doAnswer(invocation -> {
                if (releases.getAndIncrement() == 0) {
                    throw new IllegalStateException("release");
                }
                return invocation.callRealMethod();
            }).when(manager).releaseConnection(Mockito.any(), Mockito.any(), Mockito.anyLong(), Mockito.any());
            final OAuthSdkCredentials credentials = new OAuthSdkCredentials(HttpClientBuilder.create()
                    .setDefaultRequestConfig(timeouts).setConnectionManager(manager), uri,
                    "client_id", CLIENT_SECRET, EnumSet.of(OAuthScope.GATEWAY), 300);
            final List<AtomicReference<Object>> first = new ArrayList<>();
            final List<Thread> sender = startCallers(credentials, 1, first);
            try (Socket firstRequest = tokenSocket.accept()) {
                awaitRequestSent(firstRequest);
                Thread.sleep(400);

                final List<AtomicReference<Object>> later = new ArrayList<>();
                final List<Thread> caller = startCallers(credentials, 1, later);
                tokenSocket.setSoTimeout(2000);
                try (Socket secondRequest = tokenSocket.accept()) {
                    awaitRequestSent(secondRequest);
                    respond(secondRequest, TOKEN_BODY);
                }
                joinAll(caller);
                assertEquals("Bearer tok_shared", later.get(0).get());
            }
            joinAll(sender);
        }
    }

    @Test
    void shouldSendANewTokenRequestAfterAbortingTheReplacedOneThrowsAnError() throws Exception {
        try (ServerSocket tokenSocket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
            final URI uri = URI.create("http://127.0.0.1:" + tokenSocket.getLocalPort() + "/connect/token");
            final RequestConfig timeouts = RequestConfig.custom().setConnectTimeout(5000)
                    .setConnectionRequestTimeout(5000).setSocketTimeout(2000).build();
            final PoolingHttpClientConnectionManager manager = Mockito.spy(new PoolingHttpClientConnectionManager());
            final AtomicInteger releases = new AtomicInteger();
            Mockito.doAnswer(invocation -> {
                if (releases.getAndIncrement() == 0) {
                    throw new InjectedError();
                }
                return invocation.callRealMethod();
            }).when(manager).releaseConnection(Mockito.any(), Mockito.any(), Mockito.anyLong(), Mockito.any());
            final OAuthSdkCredentials credentials = new OAuthSdkCredentials(HttpClientBuilder.create()
                    .setDefaultRequestConfig(timeouts).setConnectionManager(manager), uri,
                    "client_id", CLIENT_SECRET, EnumSet.of(OAuthScope.GATEWAY), 300);
            final List<AtomicReference<Object>> first = new ArrayList<>();
            final List<Thread> sender = startCallers(credentials, 1, first);
            try (Socket firstRequest = tokenSocket.accept()) {
                awaitRequestSent(firstRequest);
                Thread.sleep(400);

                assertThrows(InjectedError.class, () -> credentials.getAuthorization(SdkAuthorizationType.OAUTH));

                final List<AtomicReference<Object>> later = new ArrayList<>();
                final List<Thread> caller = startCallers(credentials, 1, later);
                tokenSocket.setSoTimeout(2000);
                try (Socket secondRequest = tokenSocket.accept()) {
                    awaitRequestSent(secondRequest);
                    respond(secondRequest, TOKEN_BODY);
                }
                joinAll(caller);
                assertEquals("Bearer tok_shared", later.get(0).get());
            }
            joinAll(sender);
        }
    }

    @Test
    void shouldEndTheSharedRenewalWhenTheClientThrowsAnUnexpectedException() throws InterruptedException {
        final AtomicInteger calls = new AtomicInteger();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch proceed = new CountDownLatch(1);
        final RequestConfig timeouts = RequestConfig.custom().setConnectTimeout(5000)
                .setConnectionRequestTimeout(5000).setSocketTimeout(5000).build();
        final HttpClientBuilder builder = HttpClientBuilder.create().setDefaultRequestConfig(timeouts)
                .addInterceptorFirst((HttpRequestInterceptor) (request, context) -> {
                    if (calls.getAndIncrement() == 0) {
                        entered.countDown();
                        awaitQuietly(proceed);
                        throwUnchecked(new TimeoutException("interceptor"));
                    }
                });
        final OAuthSdkCredentials credentials = new OAuthSdkCredentials(builder, tokenUri(), "client_id", CLIENT_SECRET,
                EnumSet.of(OAuthScope.GATEWAY), 10_000);
        final List<AtomicReference<Object>> waiterResult = new ArrayList<>();
        final AtomicReference<Throwable> senderThrown = new AtomicReference<>();
        final Thread sender = new Thread(() -> {
            try {
                credentials.getAuthorization(SdkAuthorizationType.OAUTH);
            } catch (final Throwable t) {
                senderThrown.set(t);
            }
        }, "oauth-sender");
        sender.setDaemon(true);
        sender.start();
        assertTrue(entered.await(5, TimeUnit.SECONDS), "the token request should reach the interceptor");
        final List<Thread> waiter = startCallers(credentials, 1, waiterResult);
        final long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!isWaiting(waiter.get(0)) && System.nanoTime() < end) {
            Thread.sleep(10);
        }
        assertTrue(isWaiting(waiter.get(0)), "the second caller should wait for the token request");

        proceed.countDown();
        sender.join(2000);
        waiter.get(0).join(2000);

        assertFalse(sender.isAlive(), "the sender should end");
        assertFalse(waiter.get(0).isAlive(), "the waiter should end with the sender, not at its bound");

        assertInstanceOf(TimeoutException.class, senderThrown.get());
        final CheckoutAuthorizationException waiterException =
                assertInstanceOf(CheckoutAuthorizationException.class, waiterResult.get(0).get());
        assertEquals(AUTHENTICATION_FAILED, waiterException.getMessage());
        assertNull(waiterException.getCause());
        assertEquals("Bearer tok_shared", assertTimeoutPreemptively(Duration.ofSeconds(2),
                () -> credentials.getAuthorization(SdkAuthorizationType.OAUTH).getAuthorizationHeader()));
        assertEquals(1, requests.get());
    }

    private static void awaitQuietly(final CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * An error a client component throws.
     */
    private static final class InjectedError extends Error {
        private static final long serialVersionUID = 1L;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void throwUnchecked(final Throwable throwable) throws T {
        throw (T) throwable;
    }

    @Test
    void shouldReturnAValidCachedTokenWithoutARequest() {
        final OAuthSdkCredentials credentials = credentials(tokenUri(), 5000, 10_000);
        credentials.setAccessToken(new OAuthAccessToken("tok_cached", "Bearer", LocalDateTime.now().plusMinutes(10)));

        assertEquals("Bearer tok_cached",
                credentials.getAuthorization(SdkAuthorizationType.OAUTH).getAuthorizationHeader());
        assertEquals(0, requests.get());
    }

    /**
     * Reads the request on the accepted connection up to the end of its headers, so the token request is in flight.
     */
    private static void awaitRequestSent(final Socket accepted) throws IOException {
        accepted.setSoTimeout(5000);
        final InputStream in = accepted.getInputStream();
        int matched = 0;
        final byte[] end = "\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
        while (matched < end.length) {
            final int read = in.read();
            if (read == -1) {
                fail("connection closed before the request was sent");
            }
            matched = read == end[matched] ? matched + 1 : (read == end[0] ? 1 : 0);
        }
    }

    /**
     * Reads what is left of the request (its body) and asserts the client then closes the connection, with an end of
     * stream or a reset; a read timeout means the connection is still open.
     */
    private static void assertClosedByClient(final Socket accepted) throws IOException {
        accepted.setSoTimeout(2000);
        final InputStream in = accepted.getInputStream();
        int bytes = 0;
        try {
            while (in.read() != -1) {
                bytes++;
                assertTrue(bytes < 10_000, "unexpected data on the replaced request");
            }
        } catch (final SocketTimeoutException e) {
            fail("the replaced request should be closed");
        } catch (final SocketException e) {
            assertEquals("Connection reset", e.getMessage());
        }
    }

    private static void respond(final Socket accepted, final String json) throws IOException {
        final byte[] payload = json.getBytes(StandardCharsets.UTF_8);
        final OutputStream out = accepted.getOutputStream();
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + payload.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(payload);
        out.flush();
        accepted.shutdownOutput();
        // Read the rest of the request until the client closes, so closing here does not reset the connection.
        final InputStream in = accepted.getInputStream();
        while (in.read() != -1) {
            // drain
        }
    }


    /**
     * Runs {@code body} and returns the WARN messages that {@link OAuthTokenRenewal} logged meanwhile.
     */
    private static List<String> renewalWarningsOf(final Executable body) throws Throwable {
        final List<String> warnings = Collections.synchronizedList(new ArrayList<>());
        final AbstractAppender appender = new AbstractAppender("capture", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(final LogEvent event) {
                if (event.getLevel() == Level.WARN) {
                    warnings.add(event.getMessage().getFormattedMessage());
                }
            }
        };
        appender.start();
        final Logger renewalLogger = (Logger) LogManager.getLogger(OAuthTokenRenewal.class);
        renewalLogger.addAppender(appender);
        try {
            body.execute();
        } finally {
            renewalLogger.removeAppender(appender);
            appender.stop();
        }
        return warnings;
    }

}
