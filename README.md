# Checkout.com Java SDK

[![build-status](https://github.com/checkout/checkout-sdk-java/workflows/build-master/badge.svg)](https://github.com/checkout/checkout-sdk-java/actions/workflows/build-master.yml)
![CodeQL](https://github.com/checkout/checkout-sdk-java/workflows/CodeQL/badge.svg)

![build-status](https://github.com/checkout/checkout-sdk-java/workflows/build-release/badge.svg)
[![GitHub release](https://img.shields.io/github/release/checkout/checkout-sdk-java.svg)](https://GitHub.com/checkout/checkout-sdk-java/releases/)
[![Maven Central](https://img.shields.io/maven-central/v/com.checkout/checkout-sdk-java)](https://central.sonatype.com/artifact/com.checkout/checkout-sdk-java)

[![GitHub license](https://img.shields.io/github/license/checkout/checkout-sdk-java.svg)](https://github.com/checkout/checkout-sdk-java/blob/master/LICENSE.md)

## Getting started

> **Version 7.x is here!**
>
> We improved the initialization of SDK making it easier to understand the available options.
> Now `NAS` accounts are the default instance for the SDK and `ABC` structure was moved to a `previous` prefixes.
> If you have been using this SDK before, you may find the following important changes:
> * Marketplace module was moved to Accounts module, same for classes and references.
> * Synchronous variants added for all client methods (e.g. `requestPaymentSync`).
> * Flow client for Payment Sessions (create, submit, complete).
> * In most cases, IDE can help you determine from where to import, but if you’re still having issues don't hesitate to open a [ticket](https://github.com/checkout/checkout-sdk-java/issues/new/choose).

#### Gradle

```groovy
dependencies {
    implementation 'com.checkout:checkout-sdk-java:<version>'
}
```

## Building from source

Once you check out the code from GitHub, the project can be built using Gradle:

```
gradlew build

# skip tests
gradlew build -x test
```

The execution of integration tests require the following environment variables set in your system:

* For default account systems (NAS): `CHECKOUT_DEFAULT_PUBLIC_KEY` & `CHECKOUT_DEFAULT_SECRET_KEY`
* For default account systems (OAuth): `CHECKOUT_DEFAULT_OAUTH_CLIENT_ID` & `CHECKOUT_DEFAULT_OAUTH_CLIENT_SECRET`
* For Previous account systems (ABC): `CHECKOUT_PREVIOUS_PUBLIC_KEY` & `CHECKOUT_PREVIOUS_SECRET_KEY`

#### Maven

```xml
<dependency>
    <groupId>com.checkout</groupId>
    <artifactId>checkout-sdk-java</artifactId>
    <version>version</version>
</dependency>
```

### :rocket: Please check in [GitHub releases](https://github.com/checkout/checkout-sdk-java/releases) for all the versions available.

### :book: Checkout our official documentation.

* [Official Docs (Default)](https://docs.checkout.com/)
* [Official Docs (Previous)](https://docs.checkout.com/previous)

### :books: Check out our official API documentation guide, where you can also find more usage examples.

* [API Reference (Default)](https://api-reference.checkout.com/)
* [API Reference (Previous)](https://api-reference.checkout.com/previous)


## How to use the SDK

This SDK can be used with two different pair of API keys provided by Checkout. However, using different API keys implies using specific API features. </br>
Please find in the table below the types of keys that can be used within this SDK.

| Account System | Public Key (example)                    | Secret Key (example)                    |
|----------------|-----------------------------------------|-----------------------------------------|
| Default        | pk_abcdef123456ghijkl789mnopqr          | sk_123456ghijklm7890abcdefxyz           |
| Previous       | pk_12345678-abcd-efgh-ijkl-mnopqrstuvwx | sk_abcdef12-3456-ghij-klmn-opqrstuvwxyz |

Note: sandbox keys have a `sbox_` or `test_` identifier, for Default and Previous accounts respectively.

If you don't have your own API keys, you can sign up for a test account [here](https://www.checkout.com/get-test-account).

**PLEASE NEVER SHARE OR PUBLISH YOUR CHECKOUT CREDENTIALS.**

### Subdomain value

Requests must be made through your merchant-specific subdomain (MSSD): the first 8 characters of your client ID (excluding `cli_`). For example, if your client ID is `cli_vkuhvk4vjn2edkps7dfsq6emqm`, your subdomain is `vkuhvk4v`. When `environmentSubdomain` is set the SDK sends requests to `https://vkuhvk4v.api.checkout.com`. See [Base URLs](https://api-reference.checkout.com/#section/Base-URLs) and [API endpoints](https://www.checkout.com/docs/developer-resources/api/api-endpoints) for further details, and for where to find your unique client ID. Private Link merchants use their `pl-` prefixed subdomain (for example `pl-vkuhvk4v`), which the SDK also accepts. The `pl-` prefix applies to the API host only: the OAuth token request goes to the subdomain without it (for example `https://vkuhvk4v.access.checkout.com/connect/token`).

### Default

Default keys client instantiation can be done as follows:

```java
import com.checkout.CheckoutApi;

public static void main(String[] args) {
    
    final CheckoutApi checkoutApi = CheckoutSdk.builder()
            .staticKeys()
            .publicKey("public_key")  // optional, only required for operations related with tokens
            .secretKey("secret_key")
            .environment(Environment.PRODUCTION)  // required
            .environmentSubdomain("subdomain") // required, Merchant-specific DNS name, the first 8 characters of your client ID
            .executor() // optional for a custom Executor Service
            .build();
    
    final PaymentsClient client = checkoutApi.paymentsClient();
    
    final CompletableFuture<RefundResponse> refundPayment = client.refundPayment("payment_id");
}
```

### Default OAuth

The SDK supports client credentials OAuth, when initialized as follows:

```java
import com.checkout.CheckoutApi;

public static void main(String[] args) {

final CheckoutApi checkoutApi = CheckoutSdk.builder()
        .oAuth()
        .clientCredentials("client_id", "client_secret")
        .scopes(OAuthScope.GATEWAY, OAuthScope.VAULT, OAuthScope.FX)
        .environment(Environment.PRODUCTION)  // required
        .environmentSubdomain("subdomain") // required, Merchant-specific DNS name, the first 8 characters of your client ID
        .executor() // optional for a custom Executor Service
        .build();

final PaymentsClient client = checkoutApi.paymentsClient();

final CompletableFuture<RefundResponse> refundPayment = client.refundPayment("payment_id");
}
```

### Previous

If your pair of keys matches the Previous type, this is how the SDK should be used:

```java
import com.checkout.previous.CheckoutApi;

public static void main(String[] args) {
    final CheckoutApi checkoutApi = CheckoutSdk.builder()
            .previous()
            .staticKeys()
            .publicKey("public_key")  // optional, only required for operations related with tokens
            .secretKey("secret_key")
            .environment(Environment.PRODUCTION)  // required
            .environmentSubdomain("subdomain") // optional for the Previous platform, Merchant-specific DNS name
            .executor() // optional for a custom Executor Service
            .build();
    
    final PaymentsClient client = checkoutApi.paymentsClient();
    
    final CompletableFuture<RefundResponse> refundPayment = client.refundPayment("payment_id");
        }
```

### Bacs Direct Debit

Send a pre-notification (advance notice) to a payer before collecting funds from their account. The
endpoint accepts the secret key only, so it is not available on an OAuth-only client.

```java
import com.checkout.CheckoutApi;
import com.checkout.apm.bacs.BacsNotificationRequest;
import com.checkout.apm.bacs.BacsNotificationResponse;
import com.checkout.apm.bacs.BacsNotificationType;
import com.checkout.common.Currency;

import java.time.LocalDate;

final BacsNotificationRequest request = BacsNotificationRequest.builder()
        .sourceId("src_wmlfc3zyhqzehihu7giusaaawu")
        .notificationType(BacsNotificationType.ADVANCE_NOTICE)
        .collectionDate(LocalDate.of(2026, 7, 15))
        .amount(4999L)
        .currency(Currency.GBP)
        .reference("INV-12345")                 // optional
        .customerEmail("customer@example.com")
        .billingDescriptor("CHECKOUT")
        .supportEmail("support@test.com")
        .supportPhone("+447700900123")          // optional
        .build();

final CompletableFuture<BacsNotificationResponse> notification =
        checkoutApi.bacsClient().sendNotification(request);
```

A Bacs Direct Debit instrument is stored, updated and retrieved through the instruments client. Note
that the Bacs `payment_type` values are capitalized (`Recurring`, `Regular`), unlike the SEPA ones,
so use `BacsPaymentType` and not `SepaPaymentType`:

```java
import com.checkout.common.CountryCode;
import com.checkout.common.Currency;
import com.checkout.instruments.BacsPaymentType;
import com.checkout.instruments.create.CreateBacsAccountHolder;
import com.checkout.instruments.create.CreateBacsBillingAddress;
import com.checkout.instruments.create.CreateBacsInstrumentAccount;
import com.checkout.instruments.create.CreateBacsInstrumentData;
import com.checkout.instruments.create.CreateInstrumentBacsRequest;
import com.checkout.instruments.create.CreateInstrumentBacsResponse;
import com.checkout.instruments.get.GetBacsInstrumentResponse;

final CreateInstrumentBacsRequest request = CreateInstrumentBacsRequest.builder()
        .account(CreateBacsInstrumentAccount.builder()
                .processingChannelId("pc_q4dbxom5jbgudnjzjpz7j2z6uq")
                .build())
        .instrumentData(CreateBacsInstrumentData.builder()
                .accountNumber("86753246")      // 8 characters
                .bankCode("040004")             // the sort code, 6 characters
                .country(CountryCode.GB)
                .currency(Currency.GBP)
                .paymentType(BacsPaymentType.RECURRING)
                .build())
        .accountHolder(CreateBacsAccountHolder.builder()
                .firstName("John")
                .lastName("Smith")
                .billingAddress(CreateBacsBillingAddress.builder()
                        .country(CountryCode.GB)
                        .build())
                .build())
        .build();

final CreateInstrumentBacsResponse created =
        checkoutApi.instrumentsClient().<CreateInstrumentBacsResponse>create(request).get();

final GetBacsInstrumentResponse stored =
        (GetBacsInstrumentResponse) checkoutApi.instrumentsClient().get(created.getId()).get();
```

To take a payment against a stored Bacs instrument, use `RequestBacsSource`. The payment response
returns a `BacsResponseSource`.

## Logging

The SDK supports SLF4J as logger provider, you need to provide your configuration file through `resources` folder.

## Exception handling

All the API responses that do not fall in the 2** status codes will cause a `CheckoutApiException`. The exception encapsulates
the `responseHeaders`, `httpStatusCode` and a map of `errorDetails`, if available.

## Telemetry
Request telemetry is enabled by default in the Java SDK. Request latency is included in the telemetry data. Recording the request latency allows Checkout.com to continuously monitor and improve the merchant experience.

Request telemetry can be disabled by opting out during CheckoutSdk builder step:
```java
final CheckoutApi checkoutApi = CheckoutSdk.builder()
        .staticKeys()
        .secretKey("secret_key")
        .environment(Environment.PRODUCTION)
        .recordTelemetry(false)
        .build();
```

## Asynchronous and Synchronous Operations

The SDK provides flexibility in how you handle API operations by supporting both asynchronous and synchronous execution modes. You can freely use the async and sync functions of each client, and they will return **CompletableFuture<ResponseObject>** or **ResponseObject** respectively, both functions are existing in all client, maintaining a consistent API interface. For example, the flow client looks like:

```java
        public interface FlowClient {

        CompletableFuture<PaymentSessionResponse> requestPaymentSession(PaymentSessionRequest paymentSessionRequest);

        CompletableFuture<SubmitPaymentSessionResponse> submitPaymentSessions(
                String paymentId,
                SubmitPaymentSessionRequest submitPaymentSessionRequest
        );

        CompletableFuture<PaymentSessionWithPaymentResponse> requestPaymentSessionWithPayment(
                PaymentSessionWithPaymentRequest paymentSessionRequest
        );

        // Synchronous methods
        PaymentSessionResponse requestPaymentSessionSync(PaymentSessionRequest paymentSessionRequest);

        SubmitPaymentSessionResponse submitPaymentSessionsSync(
                String paymentId,
                SubmitPaymentSessionRequest submitPaymentSessionRequest
        );

        PaymentSessionWithPaymentResponse requestPaymentSessionWithPaymentSync(
                PaymentSessionWithPaymentRequest paymentSessionRequest
        );
        }
```

The default operation mode of the SDK is async, so you can use async and sync functions freely, or combine them.

### Async/Sync Operation Mode

The SDK can be configured to operate in two different modes:

#### Asynchronous Mode (Default)
- **Configuration**: `synchronous(false)` or omit the setting (default)
- **Behavior**: HTTP requests are executed asynchronously using the configured executor (except the specific sync methods)
- **Transport**: Uses `Transport.invoke()` and `Transport.submitFile()` methods
- **Resilience**: Resilience4j patterns are **NOT** supported in async mode
- **Performance**: Non-blocking execution
- **Return**: CompletableFuture<ResponseObject>

#### Synchronous Mode
- **Configuration**: `synchronous(true)`
- **Behavior**: HTTP requests are executed synchronously. When this mode is activated, even async operations will be executed synchronously.
- **Transport**: Uses `Transport.invokeSync()` and `Transport.submitFileSync()` methods  
- **Resilience**: Full Resilience4j support (retry, rate limiter, circuit breaker)
- **Performance**: Blocking execution with enhanced reliability patterns
- **Return**: ResponseObject

### How the Transport Layer Works

#### Asynchronous Transport Behavior

In asynchronous mode, the transport layer:

1. **Immediate Return**: Methods return `CompletableFuture` immediately
2. **Async HTTP Execution**: HTTP calls are made asynchronously using Apache HttpClient
3. **Thread Pool**: Uses the configured executor for CompletableFuture operations
4. **Non-blocking**: The calling thread is NOT blocked during HTTP execution

```java
// Asynchronous mode configuration
final CheckoutApi asyncApi = CheckoutSdk.builder()
        .staticKeys()
        .secretKey("secret_key")
        .environment(Environment.PRODUCTION)
        .synchronous(false) // or omit (default)
        .executor(Executors.newFixedThreadPool(20)) // Custom thread pool for async operations
        .build();

// Usage - returns immediately, HTTP call happens asynchronously
CompletableFuture<PaymentResponse> future = asyncApi.paymentsClient().requestPayment(request);

// Process result when available
future.thenAccept(response -> {
    System.out.println("Payment ID: " + response.getId());
});
```

#### Synchronous Transport Behavior

In synchronous mode, the transport layer:

1. **Blocking HTTP Call**: HTTP request is made synchronously with resilience patterns applied
2. **Wrapped in CompletableFuture**: Result are returned directly as response objects when the call completes
3. **Resilience4j Applied**: Retry, rate limiting and circuit breaker are applied during the synchronous HTTP call
4. **Blocking**: The calling thread is blocked during HTTP execution until the call ends

```java
// Synchronous mode configuration with resilience
final CheckoutApi syncApi = CheckoutSdk.builder()
        .staticKeys()
        .secretKey("secret_key")
        .environment(Environment.PRODUCTION)
        .synchronous(true) // Enable synchronous mode
        .resilience4jConfiguration(Resilience4jConfiguration.defaultConfiguration())
        .executor(Executors.newFixedThreadPool(10)) // Thread pool for wrapping sync calls
        .build();

// Usage - HTTP call executes synchronously with resilience patterns
PaymentResponse response = syncApi.paymentsClient().requestPaymentSync(request);
System.out.println("Payment ID: " + response.getId());
```

### Performance Characteristics

#### Asynchronous Mode
- **Pros**:
  - Non-blocking execution
  - Better resource utilization for I/O bound operations
  - Lower memory footprint per request
- **Cons**:
  - No built-in resilience patterns
  - Must implement retry logic manually
  - More complex error handling

#### Synchronous Mode  
- **Pros**:
  - Built-in resilience patterns (retry, rate limiting, circuit breaker)
  - Simplified error handling with automatic retries
  - Easier debugging and testing
  - Transient error handling out-of-the-box
- **Cons**:
  - Blocking HTTP execution (but mitigated by executor wrapping)
  - Higher resource usage due to resilience overhead

### Choosing the Right Mode

#### Use Asynchronous Mode When:
- Implementing custom retry/resilience logic
- Working with reactive programming patterns
- Resource efficiency is critical
- You need fine-grained control over error handling

#### Use Synchronous Mode When:
- You need robust error handling and retries
- Reliability is more important than raw performance
- You want built-in transient error handling
- Implementing payment processing where consistency is critical

### Example Comparison

```java
// Both modes have identical parameters for the interfaces
PaymentRequest request = PaymentRequest.builder()
        .source(cardSource)
        .amount(1000L)
        .currency(Currency.USD)
        .build();

// Asynchronous - fast return, manual error handling
CompletableFuture<PaymentResponse> asyncResult = asyncApi.paymentsClient().requestPayment(request)
        .exceptionally(throwable -> {
            // Manual retry logic if needed
            if (shouldRetry(throwable)) {
                return retryPayment(request);
            }
            throw new CompletionException(throwable);
        });

// Synchronous - built-in resilience, automatic retries
PaymentResponse syncResult = syncApi.paymentsClient().requestPaymentSync(request);
        // Resilience4j automatically handles retries for transient errors

// Both modes share the same request objects and API interface
```

### Thread Pool Considerations

- **Async Mode**: Executor primarily used for CompletableFuture operations, HTTP I/O is non-blocking
- **Sync Mode**: Executor used to wrap synchronous operations, size should account for concurrent blocking calls
- **Recommendation**: Use larger thread pools for sync mode to handle blocking operations

## Custom Environment

In case that you want to use an integrator or mock server, you can specify your own configuration as follows:
```java
final CustomEnvironment environment = CustomEnvironment.builder()
        .checkoutApi(create("https://the.base.uri/")) // the uri for all Checkout operations
        .oAuthAuthorizationApi(create("https://the.oauth.uri/connect/token")) // the uri used for OAUTH authorization, only required for OAuth operations
        .filesApi(create("https://the.files.uri/")) // the uri used for Files operations (Accounts module)
        .transfersApi(create("https://the.transfers.uri/")) // the uri used for Transfers operations
        .balancesApi(create("https://the.balances.uri/")) // the uri used for Balances operations
        .forwardApi(create("https://the.forward.uri/")) // the uri used for Forward operations
        .identityApi(create("https://the.identity.uri/")) // the uri used for Identity operations
        .sandbox(false) // flag to determine if Sanbox or Production configured, default false
        .build();

final CheckoutApi checkoutApi = CheckoutSdk.builder()
        .staticKeys()
        .secretKey("secret_key")
        .environment(environment)  // required
        .executor(customHttpClient) // optional for a custom Executor Service
        .build();
```

The SDK creates a client for every module when it is built, so set `checkoutApi`, `filesApi`, `transfersApi`,
`balancesApi`, `forwardApi` and `identityApi`, also for the modules you do not call; `oAuthAuthorizationApi` is only
needed for OAuth. Each of the six API settings must be an absolute `http` or `https` URI with an ASCII host written
without percent-encoding, an optional port from 1 to 65535 and no user information, and its path must not hold dot
segments, encoded separators or encoded control characters; a query or fragment on it is not sent. Set
`oAuthAuthorizationApi` to the absolute `https` token URI of your environment, with an ASCII host written without
percent-encoding, no user information and an optional port from 1 to 65535; a local mock server can use `http` on
`localhost`, `127.0.0.0/8` or `[::1]` only, and any other `http` URI throws `CheckoutArgumentException` when the SDK is
built. With `environmentSubdomain`, the hosts of `checkoutApi` and `oAuthAuthorizationApi` must be domain names (ASCII
letters, digits, `-` and `_`), not IP addresses. Request paths are resolved against the base directory (the path
up to the last `/`), which is kept: end the URI with `/` when it has a path, otherwise its last segment is replaced. A
missing or invalid URI fails `build()` with a `CheckoutArgumentException` that names the setting.

## Custom HttpClient

The SDK allows you to customize the underlying HTTP client and executor configurations to meet your specific needs, such as custom connection pooling, proxy settings, timeout configurations, or multithreaded operations.

### Default timeouts

When no `HttpClientBuilder` is given, the SDK creates one with these timeouts, used for the API requests and, with
OAuth, for the token requests:

- **Connect timeout**: 10 seconds to open the connection.
- **Connection request timeout**: 60 seconds to get a connection from the pool.
- **Socket timeout**: 60 seconds without data from the server (between two packets, not a limit on the whole request).

A request that times out no longer waits with no limit. A token request fails with a `CheckoutAuthorizationException`.
An API request is reported like any other transport failure, with the default status of the transport configuration:
with the default one it fails with a `CheckoutApiException` with status 400; a `transportConfiguration(...)` with a 2xx
default status returns an empty response instead. A builder passed to `httpClientBuilder(...)` is used as given, without
these defaults, so set the timeouts you need on it. With OAuth, the token requests use your timeouts too; when your
builder does not set a positive connect, connection request and socket timeout with `setDefaultRequestConfig`, a token
request is also aborted after 60 seconds in total (a DNS lookup still running is not interrupted), even when one of the
timeouts you set is longer. Set all three to bound the token requests with your own values (a token request that has
run for 60 seconds is still aborted, and a new one sent, by the next call that needs a token; see below):

```java
final RequestConfig timeouts = RequestConfig.custom()
        .setConnectTimeout(5_000)            // milliseconds
        .setConnectionRequestTimeout(5_000)
        .setSocketTimeout(30_000)
        .build();

final CheckoutApi checkoutApi = CheckoutSdk.builder()
        .staticKeys()
        .secretKey("secret_key")
        .environment(Environment.PRODUCTION)  // required
        .environmentSubdomain("subdomain") // required, Merchant-specific DNS name, the first 8 characters of your client ID
        .httpClientBuilder(HttpClientBuilder.create().setDefaultRequestConfig(timeouts))
        .build();
```

With OAuth, one token request renews an expired token for every call of the same SDK instance: the calls that need a
token while it runs wait for its result, success or failure, until 60 seconds after that request started, and then fail
with a `CheckoutAuthorizationException`. A call whose thread is interrupted, while it waits or before it starts waiting,
fails at once with the same exception and keeps its interrupt status. A valid token is used without waiting. The next
call after a failed token request sends a new token request; the next call after those 60 seconds, while the request
still runs, aborts it and sends a new one. This also applies when the timeouts you set are longer, so while other calls
need a token, a token request has 60 seconds to complete.

### Basic HttpClient Configuration

You can provide your own `HttpClientBuilder` to customize HTTP connection properties:

```java
final HttpClientBuilder customHttpClient = HttpClientBuilder.create()
        .setProxy(HttpHost.create("https://proxy"))
        .setConnectionTimeToLive(3, TimeUnit.SECONDS)
        .setDefaultRequestConfig(RequestConfig.custom()   // a builder you pass gets no default timeouts
                .setConnectTimeout(10_000)
                .setConnectionRequestTimeout(60_000)
                .setSocketTimeout(60_000)
                .build());

final CheckoutApi checkoutApi = CheckoutSdk.builder()
        .staticKeys()
        .secretKey("secret_key")
        .environment(Environment.PRODUCTION)  // required
        .environmentSubdomain("subdomain") // required, Merchant-specific DNS name, the first 8 characters of your client ID
        .httpClientBuilder(customHttpClient) // optional for a custom HttpClient
        .build();
```

### Custom Executor

You can provide a custom `Executor` for handling asynchronous operations. By default, the SDK uses `ForkJoinPool.commonPool()`.

```java
final Executor customExecutor = Executors.newSingleThreadExecutor();

final CheckoutApi checkoutApi = CheckoutSdk.builder()
        .staticKeys()
        .secretKey("secret_key")
        .environment(Environment.PRODUCTION)  // required
        .executor(customExecutor) // optional for a custom Executor Service
        .build();
```

### Multithreaded Configuration for High-Performance Applications

For applications requiring high concurrency and performance, you can configure both a custom executor with a larger thread pool and an HTTP client optimized for connection pooling:

```java
// Configure HttpClient for high concurrency
final HttpClientBuilder multithreadedHttpClient = HttpClientBuilder.create()
        .setMaxConnTotal(200)                             // Maximum total connections
        .setMaxConnPerRoute(100)                          // Maximum connections per route/destination
        .setConnectionTimeToLive(60, TimeUnit.SECONDS)    // Connection time-to-live
        .evictIdleConnections(30, TimeUnit.SECONDS)       // Evict idle connections after 30 seconds
        .setDefaultRequestConfig(RequestConfig.custom()   // a builder you pass gets no default timeouts
                .setConnectTimeout(10_000)
                .setConnectionRequestTimeout(60_000)
                .setSocketTimeout(60_000)
                .build());

// Configure a fixed thread pool executor
final Executor multithreadedExecutor = Executors.newFixedThreadPool(100);

final CheckoutApi checkoutApi = CheckoutSdk.builder()
        .staticKeys()
        .secretKey("secret_key")
        .environment(Environment.PRODUCTION)  // required
        .executor(multithreadedExecutor)      // custom thread pool for async operations
        .httpClientBuilder(multithreadedHttpClient) // custom HTTP client for connection pooling
        .build();
```

**Configuration Options Explained:**

- **`executor(Executor)`**: Configures the executor service for handling asynchronous operations. Default is `ForkJoinPool.commonPool()`.
- **`httpClientBuilder(HttpClientBuilder)`**: Configures the Apache HttpClient settings. Default is `HttpClientBuilder.create()` with the [default timeouts](#default-timeouts); a builder you pass is used without them.

**Common HttpClient Settings:**

- **`setMaxConnTotal(int)`**: Maximum number of total connections across all routes
- **`setMaxConnPerRoute(int)`**: Maximum number of connections per specific route/destination
- **`setConnectionTimeToLive(long, TimeUnit)`**: Connection lifetime before being evicted from the pool
- **`evictIdleConnections(long, TimeUnit)`**: Time after which idle connections are evicted
- **`setProxy(HttpHost)`**: Configure HTTP proxy server
- **`setDefaultConnectionConfig(ConnectionConfig)`**: Set default connection configuration
- **`setDefaultSocketConfig(SocketConfig)`**: Set socket configuration including timeouts
- **`setDefaultRequestConfig(RequestConfig)`**: Set the connect, connection request and socket timeouts of each request

## Advanced Customization for Different Throughput Requirements

This section provides specific configuration patterns for different application requirements, focusing on rate limiting and HTTP connection pool optimization.

### HTTP Connection Pool Optimization by Throughput

Configure your HTTP connection pool based on your application's expected throughput and concurrency requirements.

### Performance Tuning Guidelines

#### Connection Pool Sizing Rules of Thumb

- **MaxConnTotal**: Should be at least 2-3x your expected concurrent requests
- **MaxConnPerRoute**: Usually 50-80% of MaxConnTotal for single-endpoint applications
- **Thread Pool Size**: Should match or slightly exceed MaxConnPerRoute
- **Connection TTL**: Shorter for high-load (10-30s), longer for low-load (60-300s)

#### Monitoring and Observability

When using custom configurations, monitor these metrics:

- **Connection Pool Utilization**: Ensure pools aren't exhausted
- **Request Rate**: Verify rate limiting effectiveness  
- **Response Times**: Monitor impact of connection pooling
- **Error Rates**: Track timeouts and connection failures
- **Memory Usage**: Watch for connection pool memory impact

## Retry Strategy and Resilience Configuration

The SDK includes built-in resilience patterns using the [Resilience4j](https://github.com/resilience4j/resilience4j) library to handle transient errors and improve reliability.

### Supported Resilience Patterns

The SDK supports three main resilience patterns:
- **Retry**: Automatically retries failed requests
- **Rate Limiter**: Controls the rate of requests to prevent overloading
- **Circuit Breaker**: Prevents cascading failures by temporarily stopping requests to failing services

### Libraries Used

- **Resilience4j Retry**: `io.github.resilience4j:resilience4j-retry:1.7.1` 
- **Resilience4j Rate Limiter**: `io.github.resilience4j:resilience4j-ratelimiter:1.7.1`
- **Resilience4j Circuit Breaker**: `io.github.resilience4j:resilience4j-circuitbreaker:1.7.1`

### How It Works

The resilience patterns are applied as decorators around your HTTP requests in the following order:
1. **Rate Limiter** (if configured) - Controls request rate
2. **Retry** (if configured) - Retries failed requests
3. **Circuit Breaker** (if configured) - Wraps everything to prevent cascading failures (by default deactivated)

### Transient Errors Handled

The retry mechanism can handle various types of transient errors, including:
- Network connectivity issues (timeouts, connection refused)
- HTTP 5xx server errors (500, 502, 503, 504)
- Temporary service unavailability
- Rate limiting responses (429)

#### Individual Component Configuration

```java
final Resilience4jConfiguration resilience4jConfig = Resilience4jConfiguration.builder()
        .withDefaultRetry()
        // Deactivated by default
        //.withDefaultRateLimiter()
        // Deactivated by default
        //.withDefaultCircuitBreaker()
        .build();

final CheckoutApi checkoutApi = CheckoutSdk.builder()
        .staticKeys()
        .secretKey("secret_key")
        .environment(Environment.PRODUCTION)
        .synchronous(true)
        .resilience4jConfiguration(resilience4jConfig)
        .build();
```

### Custom Resilience Configuration
Default behavior: Asynchronous mode
Resilience4j: NOT applied by default
Transport: Uses async methods (transport.invoke(), transport.submitFile())
Performance: Faster, non-blocking execution but no automatic retries

To enable synchronous mode with Resilience4j patterns, you need to explicitly set:
```java
    CheckoutSdk.builder()    .synchronous(true)
```
So the SDK is designed to be async-first by default, which makes sense for most modern applications that prefer non-blocking operations.

```java
// SYNC transport (with Resilience4j)
@Override
public Response invokeSync(...) {
    // ... build request ...
    final Supplier<Response> callSupplier = () -> performCall(...);
    return executeWithResilience4j(callSupplier);  // ← Resilience4j applied here
}

// ASYNC transport (no Resilience4j)
@Override
public CompletableFuture<Response> invoke(...) {
    return CompletableFuture.supplyAsync(() -> {
        // ... build request ...
        return performCall(...);  // ← Direct call, no Resilience4j
    }, executor);
}
```

#### Custom Retry Configuration

```java
final RetryConfig retryConfig = RetryConfig.custom()
        .maxAttempts(5)                                    // Maximum retry attempts
        .waitDuration(Duration.ofMillis(1000))             // Wait time between retries
        .retryOnException(throwable -> 
            throwable instanceof CheckoutApiException &&   // Retry on API exceptions
            ((CheckoutApiException) throwable).getHttpStatusCode() >= 500) // Only 5xx errors
        .build();

final Resilience4jConfiguration resilience4jConfig = Resilience4jConfiguration.builder()
        .withRetry(retryConfig)
        .build();
```

#### Custom Rate Limiter Configuration
(deactivated by default)

```java
final RateLimiterConfig rateLimiterConfig = RateLimiterConfig.custom()
        .limitForPeriod(50)                                // 50 requests
        .limitRefreshPeriod(Duration.ofSeconds(1))         // Per second
        .timeoutDuration(Duration.ofSeconds(2))            // Wait up to 2 seconds for permission
        .build();

final Resilience4jConfiguration resilience4jConfig = Resilience4jConfiguration.builder()
        .withRateLimiter(rateLimiterConfig)
        .build();
```

#### Custom Circuit Breaker Configuration 
(deactivated by default)

```java
final CircuitBreakerConfig circuitBreakerConfig = CircuitBreakerConfig.custom()
        .failureRateThreshold(60)                          // Open circuit at 60% failure rate
        .waitDurationInOpenState(Duration.ofSeconds(60))   // Wait 60 seconds before trying again
        .slidingWindowSize(20)                             // Consider last 20 requests
        .minimumNumberOfCalls(10)                          // Minimum calls before evaluation
        .permittedNumberOfCallsInHalfOpenState(5)          // Calls allowed in half-open state
        .build();

final Resilience4jConfiguration resilience4jConfig = Resilience4jConfiguration.builder()
        .withCircuitBreaker(circuitBreakerConfig)
        .build();
```

#### Complete Custom Configuration

```java
final Resilience4jConfiguration resilience4jConfig = Resilience4jConfiguration.builder()
        .withRetry(RetryConfig.custom()
                .maxAttempts(3)
                .waitDuration(Duration.ofMillis(500))
                .retryOnException(throwable -> 
                    throwable instanceof CheckoutApiException &&
                    ((CheckoutApiException) throwable).getHttpStatusCode() >= 500)
                .build())
        // Deactivated by default
        //.withRateLimiter(RateLimiterConfig.custom()           
        //        .limitForPeriod(100)
        //        .limitRefreshPeriod(Duration.ofSeconds(1))
        //        .timeoutDuration(Duration.ofSeconds(5))
        //        .build())
        // Deactivated by default
        //.withCircuitBreaker(CircuitBreakerConfig.custom()
        //        .failureRateThreshold(50)
        //        .waitDurationInOpenState(Duration.ofSeconds(30))
        //        .slidingWindowSize(10)
        //        .build())
        .build();

final CheckoutApi checkoutApi = CheckoutSdk.builder()
        .staticKeys()
        .secretKey("secret_key")
        .environment(Environment.PRODUCTION)
        .synchronous(true)
        .resilience4jConfiguration(resilience4jConfig)
        .build();
```

**Important Notes:**
- Resilience4j configuration only works with **synchronous** mode (`synchronous(true)`)
- For asynchronous operations, implement your own retry logic using CompletableFuture patterns
- All resilience patterns are optional - configure only what you need
- Rate limiter helps respect API rate limits and prevent overwhelming the service

## Legacy domain (emergency use only)

> :warning: **Only use if merchant specific sub domains are causing issues.** Connecting through your merchant-specific subdomain (see [Subdomain value](#subdomain-value)) is the supported way of using the Checkout.com API, and non-subdomain usage will be deprecated.

If, in exceptional circumstances, you cannot use your merchant-specific subdomain, you can explicitly opt out by calling `useLegacyDomain()` instead of `environmentSubdomain(...)`:

```java
final CheckoutApi checkoutApi = CheckoutSdk.builder()
        .staticKeys()
        .secretKey("secret_key")
        .environment(Environment.SANDBOX)
        .useLegacyDomain() // deprecated, emergency fallback only
        .build();
```

This routes requests to `api.checkout.com` (or `api.sandbox.checkout.com`) and `access.checkout.com` (or `access.sandbox.checkout.com`). The method is annotated `@Deprecated` and produces a compile-time warning. Exactly one of `environmentSubdomain(...)` or `useLegacyDomain()` must be set: the SDK throws a `CheckoutArgumentException` if both, or neither, are set. The Previous (ABC) platform predates merchant-specific subdomains and is exempt from this requirement.

## Code of Conduct

Please refer to [Code of Conduct](CODE_OF_CONDUCT.md)

## Licensing

[MIT](LICENSE.md)
